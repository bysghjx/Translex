package top.iencand.translex.client.cloud;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.nio.file.LinkOption;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Set;
import java.util.regex.Pattern;

/** Small disk cache kept separate from the user's item_cache.json. Worker-thread only. */
final class CloudPresetDiskCache {
    private static final Gson GSON = new GsonBuilder().create();
    private static final long MAX_CACHE_BYTES = 66L << 20;
    private static final Pattern METADATA = Pattern.compile("([a-z0-9_-]{1,64})\\.([0-9a-f]{64})\\.meta\\.json");
    private final Path directory;
    private volatile Set<String> manifest = Set.of();

    void protectManifest(Collection<CloudModels.PresetEntry> entries) {
        manifest = entries.stream().map(e -> e.id() + "." + e.sha256())
                .collect(java.util.stream.Collectors.toUnmodifiableSet());
    }

    CloudPresetDiskCache(Path directory) {
        this.directory = directory;
    }

    synchronized Cached read(CloudModels.PresetEntry entry) {
        try {
            Path bodyPath = bodyPath(entry);
            Path metaPath = metaPath(entry);
            if (!Files.isRegularFile(bodyPath) || !Files.isRegularFile(metaPath)) return null;
            if (Files.size(bodyPath) > CloudProtocol.MAX_PRESET_BYTES || Files.size(metaPath) > 4096) return null;
            Metadata metadata = GSON.fromJson(Files.readString(metaPath), Metadata.class);
            if (metadata == null || metadata.schemaVersion != 1
                    || !entry.version().equals(metadata.version)
                    || !entry.url().equals(metadata.url)
                    || entry.size() != metadata.size
                    || !entry.sha256().equals(metadata.sha256)
                    || metadata.etag == null || metadata.etag.isBlank()
                    || metadata.checkedAtEpochSecond < 0 || metadata.maxAgeSeconds < 0) return null;
            byte[] body = Files.readAllBytes(bodyPath);
            CloudModels.PresetData data = CloudProtocol.parsePreset(body, entry, CloudProtocol.sha256(body));
            return new Cached(data, metadata.etag,
                    Instant.ofEpochSecond(metadata.checkedAtEpochSecond), metadata.maxAgeSeconds);
        } catch (IOException | RuntimeException exception) {
            return null;
        }
    }

    synchronized void write(CloudModels.PresetEntry entry, byte[] body, String etag, int maxAgeSeconds)
            throws IOException {
        CloudProtocol.parsePreset(body, entry, CloudProtocol.sha256(body));
        Files.createDirectories(directory);
        Path bodyTmp = Files.createTempFile(directory, "preset-" + entry.id(), ".body.tmp");
        Path metaTmp = Files.createTempFile(directory, "preset-" + entry.id(), ".meta.tmp");
        try {
            Files.write(bodyTmp, body);
            Metadata metadata = metadata(entry, etag, maxAgeSeconds);
            Files.writeString(metaTmp, GSON.toJson(metadata));
            move(bodyTmp, bodyPath(entry));
            move(metaTmp, metaPath(entry));
            prune(entry);
        } finally {
            Files.deleteIfExists(bodyTmp);
            Files.deleteIfExists(metaTmp);
        }
    }

    synchronized void revalidated(CloudModels.PresetEntry entry, String etag, int maxAgeSeconds)
            throws IOException {
        Files.createDirectories(directory);
        Path tmp = Files.createTempFile(directory, "preset-" + entry.id(), ".meta.tmp");
        try {
            Metadata metadata = metadata(entry, etag, maxAgeSeconds);
            Files.writeString(tmp, GSON.toJson(metadata));
            move(tmp, metaPath(entry));
            prune(entry);
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    private record Version(String id, String base, Path meta, Path body, FileTime written, long bytes) { }

    /** Only prune complete, recognisable cache pairs after a successful replacement. */
    private void prune(CloudModels.PresetEntry committed) {
        String installed = committed.id() + "." + committed.sha256();
        var protectedVersions = manifest;
        try (var files = Files.newDirectoryStream(directory, "*.meta.json")) {
            var versions = new ArrayList<Version>();
            for (Path meta : files) {
                var match = METADATA.matcher(meta.getFileName().toString());
                if (!match.matches() || !Files.isRegularFile(meta, LinkOption.NOFOLLOW_LINKS)
                        || Files.size(meta) > 4096) continue;
                String base = match.group(1) + "." + match.group(2);
                Path body = directory.resolve(base + ".json");
                if (!Files.isRegularFile(body, LinkOption.NOFOLLOW_LINKS)) continue;
                Metadata saved;
                try {
                    saved = GSON.fromJson(Files.readString(meta), Metadata.class);
                } catch (RuntimeException malformed) {
                    continue;
                }
                if (saved == null || saved.schemaVersion != 1 || !match.group(2).equals(saved.sha256)
                        || !("/api/v1/presets/" + match.group(1)).equals(saved.url)
                        || saved.size != Files.size(body)) continue;
                versions.add(new Version(match.group(1), base, meta, body,
                        Files.getLastModifiedTime(meta), saved.size + Files.size(meta)));
            }
            versions.sort(Comparator.<Version, Boolean>comparing(v ->
                            installed.equals(v.base) || protectedVersions.contains(v.base))
                    .thenComparing(Version::written).reversed());
            var retained = new HashMap<String, Integer>();
            long used = 0;
            for (Version v : versions) {
                boolean pinned = installed.equals(v.base) || protectedVersions.contains(v.base);
                if (pinned || (retained.getOrDefault(v.id, 0) < 2 && used + v.bytes <= MAX_CACHE_BYTES)) {
                    retained.merge(v.id, 1, Integer::sum);
                    used += v.bytes;
                } else if (!manifest.contains(v.base)) {
                    Files.deleteIfExists(v.meta);
                    Files.deleteIfExists(v.body);
                }
            }
        } catch (IOException | SecurityException cleanupFailed) {
            // A cleanup failure must not suppress publication of a validated new version.
            System.getLogger(CloudPresetDiskCache.class.getName()).log(System.Logger.Level.WARNING,
                    "Could not prune obsolete cloud presets", cleanupFailed);
        }
    }

    private Path bodyPath(CloudModels.PresetEntry entry) {
        return directory.resolve(entry.id() + "." + entry.sha256() + ".json");
    }
    private Path metaPath(CloudModels.PresetEntry entry) {
        return directory.resolve(entry.id() + "." + entry.sha256() + ".meta.json");
    }

    private static Metadata metadata(CloudModels.PresetEntry entry, String etag, int maxAgeSeconds) {
        return new Metadata(1, entry.version(), entry.url(), entry.size(), entry.sha256(),
                etag, Instant.now().getEpochSecond(), Math.max(0, maxAgeSeconds));
    }

    private static void move(Path source, Path target) throws IOException {
        Files.move(source, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }

    record Cached(CloudModels.PresetData data, String etag, Instant checkedAt, int maxAgeSeconds) {
        boolean freshAt(Instant now) {
            return checkedAt.plusSeconds(maxAgeSeconds).isAfter(now);
        }
    }

    private record Metadata(int schemaVersion, String version, String url, long size,
                            String sha256, String etag, long checkedAtEpochSecond, int maxAgeSeconds) { }
}
