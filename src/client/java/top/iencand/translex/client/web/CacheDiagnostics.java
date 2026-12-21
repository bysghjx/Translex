package top.iencand.translex.client.web;

import com.google.gson.JsonObject;
import top.iencand.translex.client.translate.RequestUsage;
import java.util.EnumMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import top.iencand.translex.client.translate.cache.StructuredTranslationCache;
import top.iencand.translex.client.translate.cache.TranslationSource;

/** Session-only diagnostics for physical cache lookups and validated cache results. */
public final class CacheDiagnostics {
    private static final CacheDiagnostics INSTANCE = new CacheDiagnostics();

    private final AtomicLong l1ReadHits = new AtomicLong();
    private final AtomicLong l2ReadHits = new AtomicLong();
    private final AtomicLong physicalReadMisses = new AtomicLong();
    private final AtomicLong shardWriteSuccesses = new AtomicLong();
    private final AtomicLong shardWriteFailures = new AtomicLong();
    private final TranslationTraffic traffic = new TranslationTraffic();
    private final AtomicLong translationHttpSends = new AtomicLong();
    private final Map<TranslationSource, LabelSends> labelSends = Map.of(
            TranslationSource.BOSSBAR_TITLE, new LabelSends(),
            TranslationSource.ENTITY_NAME, new LabelSends());

    private static final class LabelSends {
        private long requests;
        private long templates;
        private long retries;

        synchronized void add(int count, boolean retry) {
            requests++;
            templates += count;
            if (retry) retries++;
        }

        synchronized JsonObject snapshot() {
            JsonObject result = new JsonObject();
            result.addProperty("requests", requests);
            result.addProperty("templates", templates);
            result.addProperty("retries", retries);
            return result;
        }
    }
    private final Map<TranslationSource, Map<StructuredTranslationCache.Status, AtomicLong>> lookups =
            new EnumMap<>(TranslationSource.class);

    private CacheDiagnostics() {
        for (TranslationSource source : TranslationSource.values()) {
            Map<StructuredTranslationCache.Status, AtomicLong> statuses =
                    new EnumMap<>(StructuredTranslationCache.Status.class);
            for (StructuredTranslationCache.Status status : StructuredTranslationCache.Status.values()) {
                statuses.put(status, new AtomicLong());
            }
            lookups.put(source, statuses);
        }
    }

    public static CacheDiagnostics get() {
        return INSTANCE;
    }

    public void recordL1ReadHit() { l1ReadHits.incrementAndGet(); }
    public void recordL2ReadHit() { l2ReadHits.incrementAndGet(); }
    public void recordPhysicalReadMiss() { physicalReadMisses.incrementAndGet(); }
    public void recordShardWrite(boolean success) {
        (success ? shardWriteSuccesses : shardWriteFailures).incrementAndGet();
    }
    public void recordTranslationHttpSend(RequestUsage usage, int retry, long waitNanos, long estimate) {
        translationHttpSends.incrementAndGet();
        traffic.sent(usage, retry, waitNanos, estimate);
    }

    public void recordActualUsage(RequestUsage.Source source, long tokens) { traffic.reported(source, tokens); }

    public void recordSkipped(RequestUsage.Source source, int rows, boolean budget) {
        traffic.skipped(source, rows, budget);
    }

    public void recordLabelSend(TranslationSource source, int templates, boolean retry) {
        LabelSends counters = labelSends.get(source);
        if (counters != null && templates > 0) counters.add(templates, retry);
    }

    public void recordLookup(TranslationSource source, StructuredTranslationCache.Status status) {
        lookups.get(source).get(status).incrementAndGet();
    }

    public JsonObject snapshot() {
        JsonObject json = new JsonObject();
        json.addProperty("l1ReadHits", l1ReadHits.get());
        json.addProperty("l2ReadHits", l2ReadHits.get());
        json.addProperty("physicalReadMisses", physicalReadMisses.get());
        json.addProperty("shardWriteSuccesses", shardWriteSuccesses.get());
        json.addProperty("shardWriteFailures", shardWriteFailures.get());
        json.addProperty("translationHttpSends", translationHttpSends.get());
        JsonObject sends = new JsonObject();
        labelSends.forEach((source, count) -> sends.add(source.namespace(), count.snapshot()));
        json.add("labelSends", sends);
        json.add("traffic", traffic.snapshot());
        JsonObject bySource = new JsonObject();
        for (TranslationSource source : TranslationSource.values()) {
            Map<StructuredTranslationCache.Status, AtomicLong> statuses = lookups.get(source);
            JsonObject values = new JsonObject();
            for (StructuredTranslationCache.Status status : StructuredTranslationCache.Status.values()) {
                values.addProperty(statusField(status), statuses.get(status).get());
            }
            bySource.add(source.namespace(), values);
        }
        json.add("lookups", bySource);
        return json;
    }

    private static String statusField(StructuredTranslationCache.Status status) {
        return switch (status) {
            case VALID_HIT -> "validHit";
            case LEGACY_MIGRATED -> "legacyMigrated";
            case REJECTED -> "rejected";
            case MISS -> "miss";
        };
    }
}
