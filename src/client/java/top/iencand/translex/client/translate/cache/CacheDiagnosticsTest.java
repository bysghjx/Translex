package top.iencand.translex.client.translate.cache;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import tsp.TspEncoder;
import top.iencand.translex.client.translate.TranslationRequestContext;
import top.iencand.translex.client.translate.TranslationRequester;
import top.iencand.translex.client.translate.model.StyledText;
import top.iencand.translex.client.translate.model.TranslationCacheEntry;
import top.iencand.translex.client.translate.model.TranslationFormatRegistry;
import top.iencand.translex.client.translate.model.TspFormat;
import top.iencand.translex.client.web.CacheDiagnostics;
import top.iencand.translex.client.web.MetricsCollector;

/** Offline regression coverage for cache-layer and structured lookup diagnostics. */
public final class CacheDiagnosticsTest {
    private static final Gson GSON = new Gson();

    private CacheDiagnosticsTest() { }

    public static void main(String[] args) throws Exception {
        verifyPhysicalCacheReads();
        verifyStructuredLookupStatuses();
        verifyShardWriteAttempts();
        verifyDebugRequestDoesNotCountAsHttpSend();
        verifySnapshotJson();
        System.out.println("CacheDiagnosticsTest passed");
    }

    private static void verifyPhysicalCacheReads() throws Exception {
        Path directory = Files.createTempDirectory("translex-cache-diagnostics-read-");
        Map<String, String> shard = new LinkedHashMap<>();
        for (int i = 0; i < 150; i++) shard.put("key-" + i, "value-" + i);
        Files.writeString(directory.resolve("shard_0.json"), GSON.toJson(shard));

        TranslationCache cache = new TranslationCache();
        cache.setMaxSize(100);
        cache.load(directory.toFile());
        try {
            List<String> l1Keys = cache.snapshot().keySet().stream().toList();
            String l1Key = l1Keys.get(0);
            String l2Key = shard.keySet().stream().filter(key -> !cache.snapshot().containsKey(key))
                    .findFirst().orElseThrow(() -> new AssertionError("Expected a cold indexed entry"));
            long l1Before = count("l1ReadHits");
            long l2Before = count("l2ReadHits");
            long missBefore = count("physicalReadMisses");

            equal(shard.get(l1Key), cache.getByNormKey(l1Key), "L1 value is returned");
            equal(shard.get(l2Key), cache.getByNormKey(l2Key), "L2 indexed value is returned");
            equal(null, cache.getByNormKey("never-present"), "missing disk index entry returns null");

            equal(l1Before + 1, count("l1ReadHits"), "L1 read success is counted");
            equal(l2Before + 1, count("l2ReadHits"), "L2 read success is counted");
            equal(missBefore + 1, count("physicalReadMisses"), "physical miss is counted separately");

            cache.removeByNormKey(l1Key);
            equal(null, cache.getByNormKey(l1Key), "pending deletion returns null");
            equal(missBefore + 2, count("physicalReadMisses"), "pending tombstone counts as a miss");
        } finally {
            cache.close();
            deleteTree(directory);
        }
        TranslationCache uninitialized = new TranslationCache();
        long beforeUninitializedRead = count("physicalReadMisses");
        equal(null, uninitialized.getByNormKey("not-loaded"), "uninitialized cache returns null");
        equal(beforeUninitializedRead + 1, count("physicalReadMisses"),
                "lookup without an available disk index counts as a miss");
    }

    private static void verifyStructuredLookupStatuses() throws Exception {
        Path directory = Files.createTempDirectory("translex-cache-diagnostics-lookup-");
        TranslationCache cache = new TranslationCache();
        cache.load(directory.toFile());
        TranslationCacheManager manager = new TranslationCacheManager(
                cache, Executors.newSingleThreadScheduledExecutor());
        StructuredTranslationCache structured = new StructuredTranslationCache(manager, manager::buildCacheKey);
        TranslationRequestContext context = context();
        try {
            StyledText original = StyledText.of(Component.literal("Hello"));
            TranslationCacheKey validKey = TranslationCacheKey.fromRequest(
                    TranslationSource.ITEM_LINE, original.snTemplate(), "SN", context);
            long validBefore = lookupCount(TranslationSource.ITEM_LINE, "validHit");
            structured.put(validKey, new TranslationCacheEntry("SN", "你好", null));
            StructuredTranslationCache.Lookup valid = structured.find(
                    validKey, context, original, null, (entry, source, paragraph, stats) ->
                            Component.literal(entry.template()));
            equal(StructuredTranslationCache.Status.VALID_HIT, valid.status(), "structured record is valid");
            equal(validBefore + 1, lookupCount(TranslationSource.ITEM_LINE, "validHit"),
                    "valid lookup is counted once");

            StyledText rejectedOriginal = StyledText.of(Component.literal("Reject me"));
            TranslationCacheKey rejectedKey = TranslationCacheKey.fromRequest(
                    TranslationSource.SCREEN_TEXT, rejectedOriginal.snTemplate(), "SN", context);
            long rejectedBefore = lookupCount(TranslationSource.SCREEN_TEXT, "rejected");
            long hitBefore = lookupCount(TranslationSource.SCREEN_TEXT, "validHit");
            manager.putByCacheKey(rejectedKey.storageKey(), "{broken structured record");
            StructuredTranslationCache.Lookup rejected = structured.find(
                    rejectedKey, context, rejectedOriginal, null, (entry, source, paragraph, stats) ->
                            Component.literal(entry.template()));
            equal(StructuredTranslationCache.Status.REJECTED, rejected.status(), "invalid structured record is rejected");
            equal(rejectedBefore + 1, lookupCount(TranslationSource.SCREEN_TEXT, "rejected"),
                    "rejected lookup is counted once");
            equal(hitBefore, lookupCount(TranslationSource.SCREEN_TEXT, "validHit"),
                    "rejected record is not counted as a valid hit");

            verifyStrictTspRejection(structured);

            StyledText legacyOriginal = StyledText.of(Component.literal("Legacy page"));
            TranslationCacheKey legacyKey = TranslationCacheKey.fromRequest(
                    TranslationSource.BOOK_PAGE, legacyOriginal.snTemplate(), "SN", context);
            List<String> oldKeys = LegacyTranslationCacheKeys.forRequest(legacyKey,
                    TranslationFormatRegistry.forId("SN", false), context, manager::buildCacheKey);
            manager.putByCacheKey(legacyKey.storageKey(), "{broken structured record");
            manager.putByCacheKey(oldKeys.get(0), new TranslationCacheEntry("SN", "旧页", null).toJson());
            long migratedBefore = lookupCount(TranslationSource.BOOK_PAGE, "legacyMigrated");
            long rejectedBeforeMigration = lookupCount(TranslationSource.BOOK_PAGE, "rejected");
            long missBeforeMigration = lookupCount(TranslationSource.BOOK_PAGE, "miss");
            long hitBeforeMigration = lookupCount(TranslationSource.BOOK_PAGE, "validHit");
            StructuredTranslationCache.Lookup migrated = structured.find(
                    legacyKey, context, legacyOriginal, null, (entry, source, paragraph, stats) ->
                            Component.literal(entry.template()));
            equal(StructuredTranslationCache.Status.LEGACY_MIGRATED, migrated.status(),
                    "legacy value migrates to structured storage");
            equal(migratedBefore + 1, lookupCount(TranslationSource.BOOK_PAGE, "legacyMigrated"),
                    "legacy lookup is counted once after migration");
            equal(rejectedBeforeMigration, lookupCount(TranslationSource.BOOK_PAGE, "rejected"),
                    "rejected current key is subsumed by successful legacy migration");
            equal(missBeforeMigration, lookupCount(TranslationSource.BOOK_PAGE, "miss"),
                    "successful migration is not also counted as a miss");
            equal(hitBeforeMigration, lookupCount(TranslationSource.BOOK_PAGE, "validHit"),
                    "successful migration is not also counted as a structured hit");

            StyledText missingOriginal = StyledText.of(Component.literal("No entry"));
            TranslationCacheKey missingKey = TranslationCacheKey.fromRequest(
                    TranslationSource.RAVENGARD_DIALOGUE, missingOriginal.snTemplate(), "SN", context);
            long missBefore = lookupCount(TranslationSource.RAVENGARD_DIALOGUE, "miss");
            StructuredTranslationCache.Lookup missing = structured.find(
                    missingKey, context, missingOriginal, null, (entry, source, paragraph, stats) ->
                            Component.literal(entry.template()));
            equal(StructuredTranslationCache.Status.MISS, missing.status(), "absent structured and legacy values miss");
            equal(missBefore + 1, lookupCount(TranslationSource.RAVENGARD_DIALOGUE, "miss"),
                    "logical miss is counted once despite legacy candidates");
        } finally {
            manager.shutdown();
            deleteTree(directory);
        }
    }

    private static void verifyStrictTspRejection(StructuredTranslationCache structured) {
        TspFormat format = new TspFormat(TspEncoder.Policy.FULL, true);
        StyledText original = StyledText.of(Component.literal("Checksum").setStyle(
                Style.EMPTY.withColor(0xFF5555)));
        TspFormat.Encoded encoded = format.encode(original);
        String corruptChecksum = encoded.template().replaceFirst(
                ":[0-9a-fA-F]{4}(?=\\|\\|)", ":zzzz");
        check(!corruptChecksum.equals(encoded.template()), "encoded TSP source contains a checksum");
        TranslationRequestContext tspContext = new TranslationRequestContext("key", "https://unused.invalid",
                "model", "openai", 128, "2023-06-01", 0.7, false, false, "TSP", true,
                "", "zh_cn", "system", null);
        TranslationCacheKey key = TranslationCacheKey.fromRequest(
                TranslationSource.ITEM_LINE, encoded.template(), "TSP", tspContext);
        structured.put(key, new TranslationCacheEntry("TSP", corruptChecksum, encoded.registryHash(), true));

        long validBefore = lookupCount(TranslationSource.ITEM_LINE, "validHit");
        long rejectedBefore = lookupCount(TranslationSource.ITEM_LINE, "rejected");
        long oldLocalHits = MetricsCollector.get().getLocalHits();
        StructuredTranslationCache.Lookup lookup = structured.find(key, tspContext, original, null,
                (entry, source, paragraph, stats) -> format.decodeStrict(
                        entry.template(), source, paragraph, entry.registryHash(), stats));
        equal(StructuredTranslationCache.Status.REJECTED, lookup.status(),
                "checksum-invalid but structurally valid TSP record is rejected by strict decoding");
        equal(validBefore, lookupCount(TranslationSource.ITEM_LINE, "validHit"),
                "strictly rejected TSP record does not count as a valid hit");
        equal(rejectedBefore + 1, lookupCount(TranslationSource.ITEM_LINE, "rejected"),
                "strict TSP rejection is counted once");
        equal(oldLocalHits, MetricsCollector.get().getLocalHits(),
                "strictly rejected TSP record does not increase legacy local-hit metric");
    }

    private static void verifyShardWriteAttempts() throws Exception {
        Path directory = Files.createTempDirectory("translex-cache-diagnostics-save-");
        TranslationCache cache = new FailingOnceCache();
        cache.load(directory.toFile());
        try {
            long successBefore = count("shardWriteSuccesses");
            long failureBefore = count("shardWriteFailures");
            cache.putByNormKey("write-key", "write-value");
            check(!cache.savePendingChanges(), "first shard write fails");
            equal(failureBefore + 1, count("shardWriteFailures"), "failed shard attempt is counted once");
            check(cache.savePendingChanges(), "dirty shard retries successfully");
            equal(successBefore + 1, count("shardWriteSuccesses"), "successful retry is counted once");
            check(cache.savePendingChanges(), "clean cache save is a no-op success");
            equal(successBefore + 1, count("shardWriteSuccesses"), "clean save does not count a shard write");
            equal(failureBefore + 1, count("shardWriteFailures"), "clean save does not count a failed write");
        } finally {
            cache.close();
            deleteTree(directory);
        }
    }

    private static void verifyDebugRequestDoesNotCountAsHttpSend() {
        TranslationRequester requester = new TranslationRequester(Runnable::run);
        long before = count("translationHttpSends");
        try {
            requester.requestTranslation("", "", "", "openai", 64, "2023-06-01",
                    "", null, "{\"0\":\"offline\"}", "debug", "debug",
                    0.7, false, true, (key, value, display, raw) -> { });
            equal(before, count("translationHttpSends"), "debug mock does not count as HTTP send");
        } finally {
            requester.shutdown();
        }
    }

    private static void verifySnapshotJson() {
        JsonObject snapshot = CacheDiagnostics.get().snapshot();
        JsonObject roundTrip = JsonParser.parseString(snapshot.toString()).getAsJsonObject();
        check(roundTrip.has("l1ReadHits") && roundTrip.has("l2ReadHits")
                        && roundTrip.has("physicalReadMisses")
                        && roundTrip.has("shardWriteSuccesses")
                        && roundTrip.has("shardWriteFailures")
                        && roundTrip.has("translationHttpSends"),
                "snapshot JSON contains session diagnostics");
        JsonObject lookups = roundTrip.getAsJsonObject("lookups");
        equal(TranslationSource.values().length, lookups.size(), "source table is bounded to fixed enum values");
        for (TranslationSource source : TranslationSource.values()) {
            JsonObject statuses = lookups.getAsJsonObject(source.namespace());
            check(statuses.has("validHit") && statuses.has("legacyMigrated")
                            && statuses.has("rejected") && statuses.has("miss"),
                    "snapshot includes every status for " + source.namespace());
        }
    }

    private static TranslationRequestContext context() {
        return new TranslationRequestContext("key", "https://unused.invalid", "model", "openai",
                128, "2023-06-01", 0.7, false, false, "SN", false,
                "", "zh_cn", "system", null);
    }

    private static long count(String field) {
        return CacheDiagnostics.get().snapshot().get(field).getAsLong();
    }

    private static long lookupCount(TranslationSource source, String field) {
        return CacheDiagnostics.get().snapshot().getAsJsonObject("lookups")
                .getAsJsonObject(source.namespace()).get(field).getAsLong();
    }

    private static final class FailingOnceCache extends TranslationCache {
        private final AtomicInteger replacements = new AtomicInteger();

        @Override
        protected void replaceShard(Path temporary, Path target) throws IOException {
            if (replacements.getAndIncrement() == 0) throw new IOException("injected write failure");
            super.replaceShard(temporary, target);
        }
    }

    private static void deleteTree(Path root) throws IOException {
        if (Files.notExists(root)) return;
        try (var paths = Files.walk(root)) {
            for (Path path : paths.sorted(java.util.Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
        }
    }

    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }

    private static void equal(Object expected, Object actual, String message) {
        if (!java.util.Objects.equals(expected, actual)) {
            throw new AssertionError(message + ": expected " + expected + ", got " + actual);
        }
    }
}
