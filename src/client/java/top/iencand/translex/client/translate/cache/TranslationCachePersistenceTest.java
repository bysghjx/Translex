package top.iencand.translex.client.translate.cache;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import top.iencand.translex.client.config.ModConfig;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/** Real disk/restart tests for bounded L1 and legacy JSON persistence. */
public final class TranslationCachePersistenceTest {
    private static final Gson GSON = new Gson();

    public static void main(String[] args) throws Exception {
        Path root = Files.createTempDirectory("translex-cache-persistence-");
        try {
            testEvictionAndLegacyReload(root.resolve("eviction"));
            testUnsavedEvictionAndMemoryLimit(root.resolve("pending"));
            testLastEntryDeletion(root.resolve("deletion"));
            testFailedWriteRetry(root.resolve("failed"));
            testConcurrentMutation(root.resolve("concurrent"));
            testCorruptShardPreserved(root.resolve("corrupt"));
            testPartialFailure(root.resolve("partial"));
            testManagerPersistence(root.resolve("manager"));
            testMemoryOnlyCache();
            testValueIndex(root.resolve("mapped.bin"), true);
            testValueIndex(root.resolve("fallback.bin"), false);
            testConcurrentRepair(root.resolve("repair"));
            testConcurrentLoad(root.resolve("loading"));
            testUnchangedShard(root.resolve("unchanged"));
            testStaging(root.resolve("staging"));
            System.out.println("TranslationCachePersistenceTest passed (15 scenarios)");
        } finally {
            try (var paths = Files.walk(root)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
            }
        }
    }

    private static void testEvictionAndLegacyReload(Path dir) throws Exception {
        List<String> keys = keysInShard(3, 260);
        Map<String, String> legacy = new LinkedHashMap<>();
        for (int i = 0; i < keys.size(); i++) legacy.put(keys.get(i), "旧译文 " + i + " ✦\n第二行");
        writeLegacy(dir, 3, legacy);
        byte[] untouched = Files.readAllBytes(dir.resolve("shard_3.json"));
        TranslationCache cache = open(dir);
        try {
            check(cache.size() <= 100, "legacy load respects L1 limit");
            check(java.util.Arrays.equals(untouched, Files.readAllBytes(dir.resolve("shard_3.json"))),
                    "loading does not rewrite legacy files");
            String coldKey = keys.stream().filter(k -> !cache.snapshot().containsKey(k)).findFirst().orElseThrow();
            equal(legacy.get(coldKey), cache.getByNormKey(coldKey), "evicted legacy value is available through L2");
            cache.putByNormKey(keys.get(0), "更新译文");
            cache.removeByNormKey(keys.get(1));
            check(cache.savePendingChanges(), "legacy merge saves");
            check(!cache.hasPendingChanges(), "successful changes are cleared");
        } finally { cache.close(); }
        TranslationCache reopened = open(dir);
        try {
            for (int i = 0; i < keys.size(); i++) {
                equal(i == 0 ? "更新译文" : i == 1 ? null : legacy.get(keys.get(i)),
                        reopened.getByNormKey(keys.get(i)), "restart preserves all unaffected entries");
            }
            check(reopened.size() <= 100, "disk promotions keep L1 bounded");
        } finally { reopened.close(); }
    }

    private static void testUnsavedEvictionAndMemoryLimit(Path dir) throws Exception {
        TranslationCache cache = open(dir);
        List<String> keys = keysInShard(4, 260);
        try {
            cache.setMaxSize(200);
            for (String key : keys) cache.putByNormKey(key, "待保存 " + key);
            cache.setMaxSize(100);
            check(cache.size() == 100, "lowering L1 limit immediately evicts excess entries");
            equal("待保存 " + keys.get(0), cache.getByNormKey(keys.get(0)), "unsaved evicted entry remains available");
            check(cache.savePendingChanges(), "all unsaved mutations save, including evicted values");
        } finally { cache.close(); }
        TranslationCache reopened = open(dir);
        try {
            for (String key : keys) equal("待保存 " + key, reopened.getByNormKey(key), "all new values survive restart");
        } finally { reopened.close(); }
    }

    private static void testLastEntryDeletion(Path dir) throws Exception {
        String key = keysInShard(5, 1).get(0);
        writeLegacy(dir, 5, Map.of(key, "最后一项"));
        TranslationCache cache = open(dir);
        try {
            cache.removeByNormKey(key);
            equal(null, cache.getByNormKey(key), "deletion immediately hides disk value");
            check(cache.hasPendingChanges(), "deletion marks shard dirty");
            check(cache.savePendingChanges(), "last deletion saves");
            equal(Map.of(), readLegacy(dir, 5), "empty shard is persisted as an empty map");
        } finally { cache.close(); }
        TranslationCache reopened = open(dir);
        try { equal(null, reopened.getByNormKey(key), "deleted last entry cannot resurrect"); }
        finally { reopened.close(); }
    }

    private static void testFailedWriteRetry(Path dir) throws Exception {
        List<String> keys = keysInShard(6, 2);
        writeLegacy(dir, 6, Map.of(keys.get(0), "original"));
        byte[] originalFile = Files.readAllBytes(dir.resolve("shard_6.json"));
        ControlledCache cache = new ControlledCache();
        cache.load(dir.toFile());
        try {
            cache.putByNormKey(keys.get(1), "new");
            cache.removeByNormKey(keys.get(0));
            cache.failedShard = 6;
            check(!cache.savePendingChanges(), "failed replacement is reported");
            check(cache.hasPendingChanges(), "failure retains changes for retry");
            check(java.util.Arrays.equals(originalFile, Files.readAllBytes(dir.resolve("shard_6.json"))),
                    "failed replacement leaves original bytes intact");
            equal(null, cache.getByNormKey(keys.get(0)), "failed deletion remains hidden in the session");
            try (var files = Files.list(dir)) {
                check(files.noneMatch(p -> p.toString().endsWith(".tmp")), "failed write cleans only temporary file");
            }
            cache.failedShard = -1;
            check(cache.savePendingChanges(), "retry succeeds without another put/remove");
            equal(Map.of(keys.get(1), "new"), readLegacy(dir, 6), "retry writes full retained mutation set");
        } finally { cache.close(); }
    }

    private static void testConcurrentMutation(Path dir) throws Exception {
        List<String> keys = keysInShard(7, 3);
        ControlledCache cache = new ControlledCache();
        cache.load(dir.toFile());
        cache.putByNormKey(keys.get(0), "first");
        cache.putByNormKey(keys.get(1), "to delete");
        cache.blockWrite = true;
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Thread saving = new Thread(() -> {
            try { check(cache.savePendingChanges(), "initial concurrent save succeeds"); }
            catch (Throwable e) { failure.set(e); }
        });
        saving.start();
        try {
            check(cache.writeStarted.await(5, TimeUnit.SECONDS), "save reaches replacement barrier");
            cache.putByNormKey(keys.get(0), "second");
            cache.removeByNormKey(keys.get(1));
            cache.putByNormKey(keys.get(2), "added during write");
            equal("second", cache.getByNormKey(keys.get(0)), "newer value stays visible during disk I/O");
            cache.continueWrite.countDown();
            saving.join(5000);
            check(!saving.isAlive(), "save does not deadlock mutation/read paths");
            if (failure.get() != null) throw new AssertionError("Concurrent save failed", failure.get());
            check(cache.hasPendingChanges(), "concurrent mutations remain dirty");
            check(cache.savePendingChanges(), "second save flushes concurrent changes");
            equal(Map.of(keys.get(0), "second", keys.get(2), "added during write"), readLegacy(dir, 7),
                    "next save persists update, delete and insertion made during previous save");
        } finally {
            cache.continueWrite.countDown();
            saving.join(5000);
            cache.close();
        }
    }

    private static void testCorruptShardPreserved(Path dir) throws Exception {
        Files.createDirectories(dir);
        Path corrupt = dir.resolve("shard_8.json");
        String damaged = "{\"old-key\": \"unfinished";
        Files.writeString(corrupt, damaged, StandardCharsets.UTF_8);
        TranslationCache cache = open(dir);
        try {
            String key = keysInShard(8, 1).get(0);
            cache.putByNormKey(key, "new");
            check(!cache.savePendingChanges(), "corrupt shard blocks destructive merge");
            equal(damaged, Files.readString(corrupt), "corrupt shard is preserved byte for byte");
            check(cache.hasPendingChanges(), "unmerged changes remain pending");
            writeLegacy(dir, 8, Map.of("recoverable", "old"));
            check(cache.savePendingChanges(), "repair permits pending changes to be retried");
            equal("old", readLegacy(dir, 8).get("recoverable"), "repair data is merged rather than replaced by L1");
        } finally { cache.close(); }
    }

    private static void testPartialFailure(Path dir) throws Exception {
        ControlledCache cache = new ControlledCache();
        cache.load(dir.toFile());
        String failedKey = keysInShard(9, 1).get(0);
        String goodKey = keysInShard(10, 1).get(0);
        try {
            cache.putByNormKey(failedKey, "retry");
            cache.putByNormKey(goodKey, "saved");
            cache.failedShard = 9;
            check(!cache.savePendingChanges(), "one failed shard does not count as overall success");
            equal("saved", readLegacy(dir, 10).get(goodKey), "unaffected shard saves despite failure elsewhere");
            cache.failedShard = -1;
            cache.replacedShards.clear();
            check(cache.savePendingChanges(), "failed shard retries");
            equal(List.of(9), cache.replacedShards, "successful shard is not needlessly rewritten on retry");
        } finally { cache.close(); }
    }

    private static void testManagerPersistence(Path dir) throws Exception {
        // Pure JVM tests must not ask FabricLoader for the user's config path.
        var constructor = ModConfig.class.getDeclaredConstructor();
        constructor.setAccessible(true);
        var instance = ModConfig.class.getDeclaredField("instance");
        instance.setAccessible(true);
        Object previousConfig = instance.get(null);
        ModConfig testConfig = constructor.newInstance();
        testConfig.cacheMaxEntries = 100;
        instance.set(null, testConfig);
        TranslationCacheManager manager = new TranslationCacheManager();
        List<String> keys = keysInShard(11, 150);
        Path preset = dir.getParent().resolve("item_cache.json");
        Files.writeString(preset, "user preset stays intact");
        try {
            manager.init(dir.toFile());
            for (String key : keys) manager.putByCacheKey(key, "value");
            manager.putByCacheKey("Legacy key", "legacy");
            manager.forceSave();
            manager.removeByCacheKey(keys.get(0));
            manager.forceSave();
            manager.putByCacheKey("shutdown-only", "saved on exit");
        } finally {
            manager.shutdown();
            instance.set(null, previousConfig);
        }
        TranslationCache reopened = open(dir);
        try {
            equal(null, reopened.getByNormKey(keys.get(0)), "manager deletion survives restart");
            for (int i = 1; i < keys.size(); i++) equal("value", reopened.getByNormKey(keys.get(i)), "manager keeps evicted values");
            equal("legacy", reopened.get(" §aLegacy key "), "legacy normalized keys survive restart");
            equal("saved on exit", reopened.getByNormKey("shutdown-only"), "shutdown performs final save");
            equal("user preset stays intact", Files.readString(preset), "permanent item presets remain separate");
        } finally { reopened.close(); }
    }

    private static void testValueIndex(Path file, boolean mapping) throws Exception {
        String key = "translex:v1:物品:" + "✦".repeat(200);
        String longValue = (key + "译文").repeat(4);
        CacheValueIndex.Location a, b, empty;
        try (var writer = new CacheValueIndex.Builder(file)) {
            a = writer.append(key, longValue);
            b = writer.append("next", "邻居");
            empty = writer.append("empty", "");
        }
        check(a.length() < a.rawLength(), "test fixture is compressed");
        long original = Files.size(file);
        try (var index = new CacheValueIndex(file, mapping); var encoder = new CacheValueIndex.Encoder()) {
            equal(longValue, index.read(key, a), "initial cold read");
            equal("", index.read("empty", empty), "zero length at end of mapping");
            a = index.write(encoder.encode(key, "短"), a);
            equal("短", index.read(key, a), "compressed to raw");
            a = index.write(encoder.encode(key, longValue), a);
            equal(longValue, index.read(key, a), "raw to compressed");
            equal(original, Files.size(file), "same slot reused");
            String large = "🌱".repeat(32768);
            b = index.write(encoder.encode("next", large), b);
            equal(large, index.read("next", b), "growing record moves outside mapping");
            equal(longValue, index.read(key, a), "neighbour intact");
            equal("", index.read("empty", empty), "old empty slot intact");
            var next = index.prepareGrowth();
            if (next != null) {
                check(mapping, "disabled mapping stays off during growth");
                var old = index.publish(next);
                if (old != null) old.close();
                equal(large, index.read("next", b), "freshly mapped growth");
                equal(longValue, index.read(key, a), "initial rows remain available");
            }
            check(index.prepareGrowth() == null, "unmodified index is never remapped");
        }
        Files.delete(file);
    }

    private static void testConcurrentRepair(Path dir) {
        try (var cache = open(dir)) {
            cache.put("old", "broken");
            String observed = cache.get("old");
            cache.put("old", "fixed");
            cache.removeIfUnchanged("old", observed);
            equal("fixed", cache.get("old"), "validation cannot delete a concurrent replacement");
            check(cache.savePendingChanges(), "repair committed");
            cache.put("old", "fixed");
            check(!cache.hasPendingChanges(), "unchanged clean hit does not rewrite a shard");
            cache.removeIfUnchanged("old", "fixed");
            equal(null, cache.get("old"), "matching invalid value removed");
            check(cache.savePendingChanges(), "conditional removal persisted");
        }
        try (var cache = open(dir)) {
            equal(null, cache.get("old"), "rejected value stays gone");
        }
    }

    private static void testConcurrentLoad(Path dir) throws Exception {
        var keys = keysInShard(8, 6);
        writeLegacy(dir, 8, Map.of(keys.get(0), "old", keys.get(1), "remove", keys.get(2), "unchanged"));
        var read = new CountDownLatch(1);
        var resume = new CountDownLatch(1);
        try (var cache = new TranslationCache() {
            @Override Map<String, String> readShard(Path path) throws IOException {
                var values = super.readShard(path);
                read.countDown();
                try {
                    if (!resume.await(5, TimeUnit.SECONDS)) throw new IOException("load timed out");
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new IOException(interrupted);
                }
                return values;
            }
        }) {
            cache.setMaxSize(1);
            cache.putByNormKey(keys.get(3), "from memory");
            Thread loader = Thread.startVirtualThread(() -> cache.load(dir.toFile()));
            try {
                check(read.await(5, TimeUnit.SECONDS), "disk load reaches read barrier");
                cache.putByNormKey(keys.get(0), "updated");
                cache.removeByNormKey(keys.get(1));
                cache.putByNormKey(keys.get(4), "during load");
                equal("updated", cache.getByNormKey(keys.get(0)), "pending update survives L1 eviction during load");
            } finally {
                resume.countDown();
                loader.join(5000);
            }
            check(!loader.isAlive() && cache.isInitialized(), "cache published");
            equal(null, cache.getByNormKey(keys.get(1)), "disk load cannot undo concurrent removal");
            check(cache.savePendingChanges(), "load overlay saved");
            equal(Map.of(keys.get(0), "updated", keys.get(2), "unchanged", keys.get(3), "from memory",
                    keys.get(4), "during load"), readLegacy(dir, 8), "all concurrent changes persisted");
        }
    }

    private static void testUnchangedShard(Path dir) throws Exception {
        var keys = keysInShard(5, 3);
        writeLegacy(dir, 5, Map.of(keys.get(0), "kept", keys.get(1), "other"));
        try (var cache = new ControlledCache()) {
            cache.setMaxSize(1);
            cache.load(dir.toFile());
            cache.getByNormKey(keys.get(1));
            cache.putByNormKey(keys.get(0), "kept"); // cold duplicate
            cache.removeByNormKey(keys.get(2)); // never existed
            check(cache.savePendingChanges() && !cache.hasPendingChanges(), "identical merge clears dirty markers");
            check(cache.replacedShards.isEmpty(), "unchanged shard never replaced or flushed");
            cache.putByNormKey(keys.get(0), "different");
            cache.putByNormKey(keys.get(0), "kept");
            check(cache.savePendingChanges() && cache.replacedShards.isEmpty(), "net-zero update needs no write");
        }
    }

    private static void testStaging(Path dir) throws Exception {
        Files.createDirectories(dir);
        var target = dir.resolve("shard_1.json");
        Files.writeString(target, "{}");
        try (var cache = new TranslationCache(); var staged = new StagedShard(target, Map.of("key", "value"), GSON)) {
            try {
                staged.publish(cache);
                throw new AssertionError("unflushed shard published");
            } catch (IOException expected) {
                equal("{}", Files.readString(target), "old shard intact before force");
            }
        }
        try (var files = Files.list(dir)) {
            equal(List.of(target), files.toList(), "abandoned temporary file cleaned");
        }
    }

    private static void testMemoryOnlyCache() {
        TranslationCache cache = new TranslationCache();
        cache.setMaxSize(100);
        for (int i = 0; i < 150; i++) cache.putByNormKey("memory:" + i, "value");
        check(cache.size() == 100, "memory-only cache retains bounded LRU behavior");
        check(!cache.hasPendingChanges(), "disabled disk storage does not build an unbounded mutation queue");
        check(cache.savePendingChanges(), "uninitialized persistence is a no-op");
        cache.close();
    }

    private static TranslationCache open(Path dir) {
        TranslationCache cache = new TranslationCache();
        cache.setMaxSize(100);
        cache.load(dir.toFile());
        return cache;
    }

    private static List<String> keysInShard(int shard, int count) {
        TranslationCache mapping = new TranslationCache();
        List<String> keys = new ArrayList<>();
        for (int i = 0; keys.size() < count; i++) {
            String key = "legacy:entry-" + i;
            if (mapping.getShardId(key) == shard) keys.add(key);
        }
        return keys;
    }

    private static void writeLegacy(Path dir, int shard, Map<String, String> data) throws IOException {
        Files.createDirectories(dir);
        Files.writeString(dir.resolve("shard_" + shard + ".json"), GSON.toJson(data), StandardCharsets.UTF_8);
    }

    private static Map<String, String> readLegacy(Path dir, int shard) throws IOException {
        return GSON.fromJson(Files.readString(dir.resolve("shard_" + shard + ".json")),
                new TypeToken<Map<String, String>>() { }.getType());
    }

    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }

    private static void equal(Object expected, Object actual, String message) {
        if (!java.util.Objects.equals(expected, actual)) {
            throw new AssertionError(message + ": expected=" + expected + ", actual=" + actual);
        }
    }

    private static final class ControlledCache extends TranslationCache {
        int failedShard = -1;
        boolean blockWrite;
        final CountDownLatch writeStarted = new CountDownLatch(1);
        final CountDownLatch continueWrite = new CountDownLatch(1);
        final List<Integer> replacedShards = java.util.Collections.synchronizedList(new ArrayList<>());

        @Override
        protected void replaceShard(Path temporary, Path target) throws IOException {
            int shard = Integer.parseInt(target.getFileName().toString().replace("shard_", "").replace(".json", ""));
            if (shard == failedShard) throw new IOException("simulated replacement failure");
            if (blockWrite) {
                blockWrite = false;
                writeStarted.countDown();
                try {
                    if (!continueWrite.await(5, TimeUnit.SECONDS)) throw new IOException("concurrency test timed out");
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IOException(e);
                }
            }
            super.replaceShard(temporary, target);
            replacedShards.add(shard);
        }
    }
}
