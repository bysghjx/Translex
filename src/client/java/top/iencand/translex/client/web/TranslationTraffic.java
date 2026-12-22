package top.iencand.translex.client.web;

import com.google.gson.JsonObject;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.concurrent.TimeUnit;
import top.iencand.translex.client.translate.RequestUsage;
import top.iencand.translex.client.translate.RequestUsage.Source;

/** Session totals, plus a bounded rolling sample of wait times at admission. */
final class TranslationTraffic {
    private final EnumMap<Source, Counters> counts = new EnumMap<>(Source.class);

    TranslationTraffic() {
        for (Source source : Source.values()) counts.put(source, new Counters());
    }

    private static final class Counters {
        private final long[] waits = new long[128];
        private long first, retries, supplements, templates, filtered, paused;
        private long estimatedInput, reported, reportedRequests;

        synchronized void sent(RequestUsage usage, int retry, long waitNanos, long estimated) {
            waits[(int)((first + retries + supplements) % waits.length)] = Math.max(0, waitNanos);
            if (retry > 0) retries++;
            else if (usage.supplement()) supplements++;
            else first++;
            templates += usage.rows();
            estimatedInput += estimated;
        }

        synchronized void reported(long tokens) {
            reported += tokens;
            reportedRequests++;
        }

        synchronized void skipped(int count, boolean budget) {
            if (budget) paused += count;
            else filtered += count;
        }

        synchronized JsonObject snapshot() {
            long total = first + retries + supplements;
            if (total == 0 && filtered == 0 && paused == 0) return null;
            var result = new JsonObject();
            result.addProperty("first", first);
            result.addProperty("retries", retries);
            result.addProperty("supplements", supplements);
            result.addProperty("templates", templates);
            result.addProperty("filtered", filtered);
            result.addProperty("paused", paused);
            result.addProperty("estimatedInput", estimatedInput);
            result.addProperty("reportedRequests", reportedRequests);
            if (reportedRequests > 0) result.addProperty("reported", reported);
            if (total > 0) {
                int size = (int)Math.min(total, waits.length);
                long[] recent = Arrays.copyOf(waits, size);
                Arrays.sort(recent);
                result.addProperty("queueP95ms", TimeUnit.NANOSECONDS.toMillis(recent[(int)Math.ceil(size * 0.95) - 1]));
            }
            return result;
        }
    }

    void sent(RequestUsage usage, int retry, long waitNanos, long estimate) {
        counts.get(usage.source()).sent(usage, retry, waitNanos, estimate);
    }

    void reported(Source source, long count) { counts.get(source).reported(count); }

    void skipped(Source source, int count, boolean budget) { counts.get(source).skipped(count, budget); }

    JsonObject snapshot() {
        var data = new JsonObject();
        counts.forEach((key, value) -> {
            JsonObject row = value.snapshot();
            if (row != null) data.add(key.name(), row);
        });
        return data;
    }
}
