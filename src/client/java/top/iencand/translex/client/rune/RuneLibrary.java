package top.iencand.translex.client.rune;

import net.fabricmc.loader.api.FabricLoader;
import top.iencand.translex.client.TranslexClient;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.regex.Pattern;

/** Disk names are derived from validated IDs, never from user-supplied paths. */
final class RuneLibrary {
    private static final int MAX_BYTES = 8 * 1024 * 1024;
    private static final Pattern NAME = Pattern.compile("[\\p{L}\\p{N}_-]{1,32}");
    private static final Pattern RECORDING = Pattern.compile("runes-[0-9]{8}-[0-9]{6}-[0-9]{3}[.]json");
    private static volatile Map<String, Entry> entries = Map.of();
    private static final Map<String, CompletableFuture<RunePlayback>> loaded = new LinkedHashMap<>(32, .75f, true);
    // Only small compiled designs, never raw recordings. Keep a bounded fallback across a rescan
    // until the replacement has parsed, including when a file is temporarily incomplete on disk.
    private static final LinkedHashMap<String, RuneDesign> lastGood = new LinkedHashMap<>(32, .75f, true);
    private static Path root;

    record Entry(String id, RunePart part, String name, Path file, boolean design) {}

    private RuneLibrary() {}

    static boolean validName(String value) { return value != null && NAME.matcher(value).matches(); }
    static String id(RunePart part, String name) {
        if (!validName(name)) throw new IllegalArgumentException("Invalid effect name");
        // Locale.ROOT expands U+0130 to i + combining dot, which is not a legal filename ID.
        return "saved." + part.options.key() + "." + name.replace('\u0130', 'I').toLowerCase(Locale.ROOT);
    }
    static boolean validId(RunePart part, String value) {
        String prefix = "saved." + part.options.key() + ".";
        return value.startsWith(prefix) && validName(value.substring(prefix.length()));
    }
    static boolean has(RunePart part, String value) { return validId(part, value) && entries.containsKey(value); }

    static List<Entry> entries() {
        return entries.values().stream().sorted(Comparator.comparing(Entry::id)).toList();
    }

    static List<RunePart.Choice> choices(RunePart part) {
        return entries().stream().filter(entry -> entry.part == part)
                .map(RuneLibrary::choice).toList();
    }

    private static RunePart.Choice choice(Entry entry) {
        if (entry.design()) return new RunePart.Choice(entry.id, "Design · " + entry.name, "设计 · " + entry.name);
        return new RunePart.Choice(entry.id, "Saved · " + entry.name, "收藏 · " + entry.name);
    }

    static RunePart.Choice choice(RunePart part, String value) {
        Entry entry = entries.get(value);
        return entry != null && entry.part == part ? choice(entry) : null;
    }

    static void refresh() {
        try {
            scan(FabricLoader.getInstance().getConfigDir().resolve("translex"));
        } catch (IOException e) {
            TranslexClient.LOGGER.warn("Could not read local rune library. Keeping current entries.", e);
        }
    }

    static synchronized void scan(Path directory) throws IOException {
        var found = new LinkedHashMap<String, Entry>();
        var folder = directory.resolve("rune-library");
        if (Files.isDirectory(folder, LinkOption.NOFOLLOW_LINKS)) {
            try (var files = Files.list(folder)) {
                for (Path file : files.filter(f -> Files.isRegularFile(f, LinkOption.NOFOLLOW_LINKS)).toList()) {
                    String name = file.getFileName().toString();
                    if (!name.endsWith(".json")) continue;
                    String stem = name.substring(0, name.length() - 5);
                    for (RunePart part : RunePart.values()) {
                        // An existing recording can itself be named "effect".
                        boolean design = !validId(part, stem) && name.endsWith(RuneDesigns.SUFFIX);
                        String key = design ? name.substring(0, name.length() - RuneDesigns.SUFFIX.length()) : stem;
                        if (!validId(part, key)) continue;
                        String label = key.substring(key.lastIndexOf('.') + 1);
                        String id = id(part, label);
                        // A manually dropped design must never shadow a recording's existing binding.
                        if (!design || !found.containsKey(id)) found.put(id, new Entry(id, part, label, file, design));
                        break;
                    }
                }
            }
        }
        lastGood.keySet().removeIf(id -> !java.util.Objects.equals(entries.get(id), found.get(id)));
        root = directory;
        entries = Map.copyOf(found);
        loaded.clear();
    }

    static List<String> recordings() {
        Path folder = root.resolve("rune-recordings");
        if (!Files.isDirectory(folder, LinkOption.NOFOLLOW_LINKS)) return List.of();
        try (var stream = Files.list(folder)) {
            return stream.filter(p -> Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS))
                    .map(p -> p.getFileName().toString()).filter(n -> RECORDING.matcher(n).matches())
                    .sorted(Comparator.reverseOrder()).limit(12).toList();
        } catch (IOException ignored) {
            return List.of();
        }
    }

    static RuneClip readRecording(String file) throws IOException {
        if (!RECORDING.matcher(file).matches()) throw new IllegalArgumentException("Invalid recording name");
        return read(root.resolve("rune-recordings").resolve(file));
    }

    static RuneClip read(Path file) throws IOException {
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || Files.size(file) > MAX_BYTES)
            throw new IOException("Invalid rune file size or type");
        try (var stream = Files.newInputStream(file, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS)) {
            byte[] bytes = stream.readNBytes(MAX_BYTES + 1);
            if (bytes.length > MAX_BYTES) throw new IOException("Oversized rune file");
            return RuneClip.decode(new String(bytes, StandardCharsets.UTF_8));
        }
    }

    static Entry save(RunePart part, String name, RuneClip clip) throws IOException {
        byte[] data = clip.json().getBytes(StandardCharsets.UTF_8);
        if (data.length > MAX_BYTES) throw new IOException("Oversized recording");
        // A saved effect must be playable after a restart, not just from the transient packet objects.
        RunePattern style = new RunePattern(part, RuneClip.decode(new String(data, StandardCharsets.UTF_8)));
        return store(part, name, data, style);
    }

    static Entry saveDesign(String json) throws IOException {
        var design = RuneDesign.parse(json);
        return store(design.part(), design.name(), json.getBytes(StandardCharsets.UTF_8), design);
    }

    private static Entry store(RunePart part, String name, byte[] data, RunePlayback style) throws IOException {
        String id = id(part, name);
        var folder = root.resolve("rune-library");
        Files.createDirectories(folder);
        if (!Files.isDirectory(folder, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Invalid library directory");
        if (entries.containsKey(id)) throw new java.nio.file.FileAlreadyExistsException(id);
        String stem = "saved." + part.options.key() + "." + name;
        var file = folder.resolve(stem + (style instanceof RuneDesign ? RuneDesigns.SUFFIX : ".json"));
        Path temp = Files.createTempFile(folder, "recording-", ".tmp");
        try {
            Files.write(temp, data);
            synchronized (RuneLibrary.class) {
                if (entries.containsKey(id) || Files.exists(folder.resolve(stem + ".json"), LinkOption.NOFOLLOW_LINKS)
                        || Files.exists(folder.resolve(stem + RuneDesigns.SUFFIX), LinkOption.NOFOLLOW_LINKS))
                    throw new java.nio.file.FileAlreadyExistsException(id);
                Files.move(temp, file);
                Entry saved = new Entry(id, part, name, file, style instanceof RuneDesign);
                var updated = new LinkedHashMap<>(entries);
                updated.put(id, saved);
                entries = Map.copyOf(updated);
                cache(id, CompletableFuture.completedFuture(style));
                return saved;
            }
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    private static void cache(String id, CompletableFuture<RunePlayback> pattern) {
        loaded.put(id, pattern);
        if (pattern.getNow(null) instanceof RuneDesign design) remember(id, design);
        if (loaded.size() > 32) loaded.remove(loaded.keySet().iterator().next());
    }

    private static void remember(String id, RuneDesign design) {
        lastGood.put(id, design);
        if (lastGood.size() > 32) lastGood.pollFirstEntry();
    }

    static String designSource(String id) throws IOException {
        var entry = entries.get(id);
        if (entry == null || !entry.design()) throw new IllegalArgumentException("Unknown design");
        return RuneDesigns.read(entry.file);
    }

    /** Only an explicit edit of a known design can replace it. Detect intervening disk edits. */
    static Entry updateDesign(String id, String expectedJson, String json) throws IOException {
        var entry = entries.get(id);
        var design = RuneDesign.parse(json);
        if (entry == null || !entry.design() || !id.equals(id(design.part(), design.name())))
            throw new IllegalArgumentException("Mismatched design");
        var folder = entry.file.getParent();
        if (!Files.isDirectory(folder, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Invalid library directory");
        Path temp = Files.createTempFile(folder, "design-", ".tmp");
        try {
            Files.writeString(temp, json, StandardCharsets.UTF_8);
            synchronized (RuneLibrary.class) {
                if (entries.get(id) != entry || !expectedJson.equals(RuneDesigns.read(entry.file)))
                    throw new IOException("Design changed on disk");
                Files.move(temp, entry.file, java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                cache(id, CompletableFuture.completedFuture(design));
            }
            return entry;
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    private static RuneDesign parseDesign(Entry entry, String source) {
        var design = RuneDesign.parse(source);
        if (!entry.id.equals(id(design.part(), design.name())))
            throw new IllegalArgumentException("slot / name do not match the file name");
        return design;
    }

    /** Parse off-thread before swapping the cached design. A broken edit leaves the running effect intact. */
    static RuneDesign reloadDesign(String id) throws IOException {
        var entry = entries.get(id);
        if (entry == null || !entry.design()) throw new IllegalArgumentException("Unknown design");
        String source = RuneDesigns.read(entry.file);
        var replacement = parseDesign(entry, source);
        synchronized (RuneLibrary.class) {
            if (entries.get(id) != entry || !source.equals(RuneDesigns.read(entry.file)))
                throw new IOException("Library changed during reload");
            cache(id, CompletableFuture.completedFuture(replacement));
        }
        return replacement;
    }

    static synchronized CompletableFuture<RunePlayback> load(String id) {
        var entry = entries.get(id);
        if (entry == null) return CompletableFuture.completedFuture(null);
        var cached = loaded.get(id);
        if (cached != null) return cached;
        var future = new CompletableFuture<RunePlayback>();
        cache(id, future);
        Thread.startVirtualThread(() -> {
            try {
                RunePlayback value = entry.design() ? parseDesign(entry, RuneDesigns.read(entry.file))
                        : new RunePattern(entry.part, read(entry.file));
                synchronized (RuneLibrary.class) {
                    if (entries.get(id) == entry && loaded.get(id) == future && value instanceof RuneDesign design)
                        remember(id, design);
                }
                future.complete(value);
            } catch (IOException | RuntimeException failure) {
                TranslexClient.LOGGER.warn("Skipping an unreadable saved rune effect: {}", id, failure);
                RuneDesign fallback;
                synchronized (RuneLibrary.class) {
                    fallback = entries.get(id) == entry && entry.design() ? lastGood.get(id) : null;
                }
                future.complete(fallback);
            }
        });
        return future;
    }

    static synchronized RunePlayback ready(String id) {
        if (!entries.containsKey(id)) return null;
        var future = load(id);
        return future.isDone() ? future.getNow(null) : lastGood.get(id);
    }
}
