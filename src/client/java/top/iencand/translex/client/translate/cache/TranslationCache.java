package top.iencand.translex.client.translate.cache;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import top.iencand.translex.client.web.ConsoleBroadcaster;
import top.iencand.translex.client.web.CacheDiagnostics;

import java.io.File;
import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Bounded memory L1 backed by the existing JSON disk shards.
 *
 * <p>At startup, values are indexed into a disposable local file. A cold lookup
 * reads only the requested value, never a whole JSON shard on the render thread.
 * L1 eviction does not delete disk entries or unsaved changes. Shard parsing and
 * replacement happen during load/save, outside the memory lock.</p>
 */
public class TranslationCache implements AutoCloseable {
    private static final Gson GSON = new Gson();
    public static final int DEFAULT_MAX_SIZE = 20000;

    private final Object lock = new Object();
    private final Object saveLock = new Object();
    private int maxSize = DEFAULT_MAX_SIZE;
    private long changeVersion;
    private File baseDir;
    private Path indexPath;
    private CacheValueIndex diskIndex;
    private boolean loading;
    private Map<String, CacheValueIndex.Location> diskValues = new HashMap<>();
    /** Null values are explicit deletions, including entries evicted from L1. */
    private final Map<Integer, Map<String, Change>> pendingChanges = new HashMap<>();
    private final LinkedHashMap<String, String> storage = new LinkedHashMap<>(256, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, String> eldest) {
            return size() > maxSize;
        }
    };

    public void setMaxSize(int maxSize) {
        synchronized (lock) {
            this.maxSize = Math.max(1, maxSize);
            while (storage.size() > this.maxSize) {
                storage.remove(storage.keySet().iterator().next());
            }
        }
    }

    // Some old installations have a single JSON file at the path now used for shards.
    // Never replace it or guess the identity of its translations.
    private static File shardDirectory(File configured) {
        if (!"translation_cache.json".equals(configured.getName()) || configured.isDirectory()) {
            return configured;
        }
        File alternative = new File(configured.getParentFile(), "translation_cache.shards");
        if (!configured.isFile() && !alternative.isDirectory()) return configured;
        ConsoleBroadcaster.broadcast("WARN", "Preserving legacy cache path. Using " + alternative + " for shards.");
        return alternative;
    }

    /** Reads legacy shard maps without changing their files or keys. */
    public void load(File directory) {
        synchronized (saveLock) {
            int warmLimit;
            synchronized (lock) {
                if (baseDir != null) throw new IllegalStateException("Cache is already initialized");
                // Enabling persistence during play can overlap a deletion or a batch completion.
                // Keep those changes visible even if the new entries fall out of L1 before publication.
                loading = true;
                warmLimit = maxSize;
                storage.forEach(this::recordChangeLocked);
            }
            Path newIndexPath = null;
            CacheValueIndex newIndex = null;
            try {
                directory = shardDirectory(directory);
                Files.createDirectories(directory.toPath());
                newIndexPath = Files.createTempFile("translex-cache-index-", ".bin");
                newIndexPath.toFile().deleteOnExit();
                Map<String, CacheValueIndex.Location> loadedValues = new HashMap<>();
                LinkedHashMap<String, String> warmValues = new LinkedHashMap<>();
                File[] files = directory.listFiles((dir, name) ->
                        name.startsWith("shard_") && name.endsWith(".json"));
                if (files == null) throw new IOException("Cannot list cache directory");
                try (var builder = new CacheValueIndex.Builder(newIndexPath)) {
                    for (File file : files) {
                        Map<String, String> shard;
                        try {
                            shard = readShard(file.toPath());
                        } catch (IOException e) {
                            ConsoleBroadcaster.broadcast("WARN", "Preserving unreadable cache shard "
                                    + file.getName() + ": " + e.getMessage());
                            continue;
                        }
                        for (var entry : shard.entrySet()) {
                            if (entry.getKey() == null || entry.getValue() == null) continue;
                            loadedValues.put(entry.getKey(), builder.append(entry.getKey(), entry.getValue()));
                            warmValues.put(entry.getKey(), entry.getValue());
                            if (warmValues.size() > warmLimit) {
                                warmValues.remove(warmValues.keySet().iterator().next());
                            }
                        }
                    }
                }
                newIndex = new CacheValueIndex(newIndexPath, true);
                synchronized (lock) {
                    baseDir = directory;
                    indexPath = newIndexPath;
                    diskIndex = newIndex;
                    diskValues = loadedValues;
                    var live = new LinkedHashMap<>(storage);
                    storage.clear();
                    storage.putAll(warmValues);
                    for (var changes : pendingChanges.values()) changes.keySet().forEach(storage::remove);
                    storage.putAll(live);
                }
                ConsoleBroadcaster.broadcast("DEBUG", "Cache ready: " + size()
                        + " memory entries, " + loadedValues.size() + " disk entries");
            } catch (IOException e) {
                if (newIndex != null) {
                    try { newIndex.close(); } catch (IOException ignored) { }
                }
                if (newIndexPath != null) {
                    try { Files.deleteIfExists(newIndexPath); } catch (IOException ignored) { }
                }
                ConsoleBroadcaster.broadcast("ERROR", "Failed to initialize disk cache: " + e.getMessage());
            } finally {
                synchronized (lock) {
                    loading = false;
                    if (baseDir == null) pendingChanges.clear();
                }
            }
        }
    }

    public String get(String original) {
        return original == null ? null : getByNormKey(normalize(original));
    }

    public void put(String original, String translated) {
        if (original != null) putByNormKey(normalize(original), translated);
    }

    public String getByNormKey(String normKey) {
        if (normKey == null) return null;
        synchronized (lock) {
            String memory = storage.get(normKey);
            if (memory != null) {
                CacheDiagnostics.get().recordL1ReadHit();
                return memory;
            }
            Map<String, Change> shardChanges = pendingChanges.get(getShardId(normKey));
            Change pending = shardChanges == null ? null : shardChanges.get(normKey);
            if (pending != null) {
                if (pending.value() != null) {
                    CacheDiagnostics.get().recordL1ReadHit();
                    storage.put(normKey, pending.value());
                } else {
                    CacheDiagnostics.get().recordPhysicalReadMiss();
                }
                return pending.value();
            }
            CacheValueIndex.Location location = diskValues.get(normKey);
            if (diskIndex == null || location == null) {
                CacheDiagnostics.get().recordPhysicalReadMiss();
                return null;
            }
            try {
                String value = diskIndex.read(normKey, location);
                storage.put(normKey, value);
                CacheDiagnostics.get().recordL2ReadHit();
                return value;
            } catch (IOException e) {
                CacheDiagnostics.get().recordPhysicalReadMiss();
                ConsoleBroadcaster.broadcast("WARN", "Failed to read indexed cache value: " + e.getMessage());
                return null;
            }
        }
    }

    public void putByNormKey(String normKey, String translated) {
        if (normKey == null || translated == null) return;
        synchronized (lock) {
            // Do not force a full shard rewrite for a clean, unchanged L1 hit.
            // Dirty writes still keep distinct versions across a concurrent save.
            if (translated.equals(storage.get(normKey)) && !pendingChanges.containsKey(getShardId(normKey))) return;
            putLocked(normKey, translated);
        }
    }

    private void putLocked(String key, String value) {
        storage.put(key, value);
        recordChangeLocked(key, value);
    }

    public void removeByNormKey(String normKey) {
        if (normKey == null) return;
        synchronized (lock) {
            storage.remove(normKey);
            recordChangeLocked(normKey, null);
        }
    }

    /** Validation runs outside the lock. Never discard a later repair or reload an evicted entry. */
    void removeIfUnchanged(String key, String observed) {
        synchronized (lock) {
            if (observed != null && observed.equals(storage.get(key))) {
                storage.remove(key);
                recordChangeLocked(key, null);
            }
        }
    }

    private void recordChangeLocked(String key, String value) {
        if (baseDir != null || loading) {
            pendingChanges.computeIfAbsent(getShardId(key), ignored -> new HashMap<>())
                    .put(key, new Change(++changeVersion, value));
        }
    }

    public String normalize(String input) {
        return input == null ? "" : input.replaceAll("§[0-9a-fk-or]", "").trim();
    }

    public int getShardId(String key) {
        // Preserve the existing shard mapping, including negative hash codes.
        return Math.abs(key.hashCode() % 16);
    }

    public boolean hasPendingChanges() {
        synchronized (lock) {
            return !pendingChanges.isEmpty();
        }
    }

    public boolean isInitialized() {
        synchronized (lock) { return baseDir != null && diskIndex != null; }
    }

    /** Merges mutations into complete disk shards; L1 is never a disk snapshot. */
    public boolean savePendingChanges() {
        synchronized (saveLock) {
            File directory;
            Map<Integer, Map<String, Change>> snapshot = new HashMap<>();
            synchronized (lock) {
                directory = baseDir;
                if (directory != null && diskIndex == null) return pendingChanges.isEmpty();
                pendingChanges.forEach((id, changes) -> snapshot.put(id, new HashMap<>(changes)));
            }
            if (directory == null || snapshot.isEmpty()) return true;
            boolean allSaved = writeSnapshot(directory, snapshot);
            // Mapping and unmapping can block. Only swap the view under the reader lock.
            var replacement = diskIndex.prepareGrowth();
            if (replacement != null) {
                CacheValueIndex.Mapping old;
                synchronized (lock) { old = diskIndex.publish(replacement); }
                if (old != null) old.close();
            }
            return allSaved;
        }
    }

    private boolean writeSnapshot(File directory, Map<Integer, Map<String, Change>> snapshot) {
        Map<Integer, StagedShard> writes = new LinkedHashMap<>();
        boolean allSaved = true;
        try {
            // Read and serialize one shard at a time. Unchanged tombstones/values require no disk write.
            for (var it = snapshot.entrySet().iterator(); it.hasNext();) {
                var shard = it.next();
                int id = shard.getKey();
                try {
                    Path target = directory.toPath().resolve("shard_" + id + ".json");
                    Map<String, String> data = readShard(target);
                    if (merge(data, shard.getValue())) writes.put(id, new StagedShard(target, data, GSON));
                } catch (IOException | RuntimeException error) {
                    it.remove(); // Keep the live pending overlay for retry.
                    writeFailed(id, error);
                    allSaved = false;
                }
            }
            StagedShard.flushAll(writes.values());
            try (var encoder = new CacheValueIndex.Encoder()) {
                for (var shard : snapshot.entrySet()) {
                    int id = shard.getKey();
                    var file = writes.get(id);
                    if (file != null) {
                        try {
                            file.publish(this);
                            CacheDiagnostics.get().recordShardWrite(true);
                        } catch (IOException | RuntimeException failure) {
                            writeFailed(id, failure);
                            allSaved = false;
                            continue;
                        }
                    }
                    try {
                        publishChanges(id, shard.getValue(), encoder);
                    } catch (IOException error) {
                        allSaved = false;
                        ConsoleBroadcaster.broadcast("ERROR", "Cache index refresh failed for " + id
                                + ", changes retained for retry: " + error.getMessage());
                    }
                }
            }
            return allSaved;
        } finally {
            writes.values().forEach(StagedShard::close);
        }
    }

    private static boolean merge(Map<String, String> data, Map<String, Change> changes) {
        boolean dirty = false;
        for (var entry : changes.entrySet()) {
            String key = entry.getKey(), value = entry.getValue().value();
            if (value == null) {
                dirty |= data.containsKey(key);
                data.remove(key);
            } else {
                dirty |= !value.equals(data.put(key, value));
            }
        }
        return dirty;
    }

    private void publishChanges(int id, Map<String, Change> changes, CacheValueIndex.Encoder encoder) throws IOException {
        for (var entry : changes.entrySet()) {
            String key = entry.getKey();
            String value = entry.getValue().value();
            var encoded = value == null ? null : encoder.encode(key, value);
            synchronized (lock) {
                if (encoded == null) diskValues.remove(key);
                else diskValues.put(key, diskIndex.write(encoded, diskValues.get(key)));
            }
        }
        synchronized (lock) {
            Map<String, Change> current = pendingChanges.get(id);
            // Mutations during this snapshot retain their own version, including identical text.
            changes.forEach((key, saved) -> current.remove(key, saved));
            if (current.isEmpty()) pendingChanges.remove(id);
        }
    }

    private static void writeFailed(int id, Exception failure) {
        CacheDiagnostics.get().recordShardWrite(false);
        ConsoleBroadcaster.broadcast("ERROR", "Cache shard " + id
                + " was not saved, changes retained for retry: " + failure.getMessage());
    }

    /** Atomically replaces a complete legacy-compatible shard, including {}. */
    public boolean saveShard(File directory, int shardId, Map<String, String> data) {
        if (data == null) return false;
        var path = directory.toPath().resolve("shard_" + shardId + ".json");
        try (var file = new StagedShard(path, data, GSON)) {
            file.flush();
            file.publish(this);
            return true;
        } catch (IOException | RuntimeException error) {
            ConsoleBroadcaster.broadcast("ERROR", "Failed to save shard " + shardId + ": " + error.getMessage());
            return false;
        }
    }

    /** Kept overridable for deterministic write-failure/concurrency regressions. */
    protected void replaceShard(Path temporary, Path target) throws IOException {
        Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
    }

    Map<String, String> readShard(Path path) throws IOException {
        if (Files.notExists(path)) return new HashMap<>();
        try (Reader reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
            Map<String, String> data = GSON.fromJson(reader, new TypeToken<Map<String, String>>() { }.getType());
            if (data == null) throw new IOException("Shard does not contain a JSON map");
            return data;
        } catch (RuntimeException e) {
            throw new IOException("Invalid shard JSON", e);
        }
    }

    public record Counts(int memory, int indexed, int pending) {}

    public Counts counts() {
        synchronized (lock) {
            return new Counts(storage.size(), diskValues.size(),
                    pendingChanges.values().stream().mapToInt(Map::size).sum());
        }
    }

    public int size() {
        synchronized (lock) {
            return storage.size();
        }
    }

    /** Snapshot of L1 only; it must not be used to replace disk shards. */
    public Map<String, String> snapshot() {
        synchronized (lock) {
            return new HashMap<>(storage);
        }
    }

    @Override
    public void close() {
        synchronized (saveLock) {
            synchronized (lock) {
                if (diskIndex != null) {
                    try { diskIndex.close(); } catch (IOException ignored) { }
                    diskIndex = null;
                }
                if (indexPath != null) {
                    try { Files.deleteIfExists(indexPath); } catch (IOException ignored) { }
                    indexPath = null;
                }
            }
        }
    }

    private record Change(long version, String value) { }
}
