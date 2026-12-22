package top.iencand.translex.client.translate.pipeline;

import top.iencand.translex.client.translate.cache.TranslationSource;
import top.iencand.translex.client.web.CacheDiagnostics;

import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

/** Coalesce labels that appear together without imposing a full repeat interval on the first label. */
final class LabelBatchWindow {
    private static final long INITIAL = TimeUnit.MILLISECONDS.toNanos(225);
    private static final long QUIET = TimeUnit.MILLISECONDS.toNanos(220);
    private static final long MAX_COLLECTION = TimeUnit.MILLISECONDS.toNanos(600);
    private final long repeatInterval;
    private final BooleanSupplier enabled;
    private final TranslationSource source;
    private long first;
    private long last;
    private long sent;
    private boolean collecting;
    private boolean hasSent;

    LabelBatchWindow(long repeatMillis, TranslationSource source, BooleanSupplier enabled) {
        this.enabled = enabled;
        this.source = source;
        repeatInterval = TimeUnit.MILLISECONDS.toNanos(repeatMillis);
    }

    TranslationSource source() { return source; }

    boolean enabled() { return enabled.getAsBoolean(); }

    void recordSend(int size, boolean retry) {
        CacheDiagnostics.get().recordLabelSend(source, size, retry);
    }

    void enqueue(long now) {
        if (!collecting) {
            collecting = true;
            first = now;
        }
        last = now;
    }

    long remaining(long now) {
        if (!collecting) return 0;
        long delay = Math.max(INITIAL - (now - first), QUIET - (now - last));
        delay = Math.min(delay, MAX_COLLECTION - (now - first));
        if (hasSent) delay = Math.max(delay, repeatInterval - (now - sent));
        return Math.max(0, delay);
    }

    void dispatched(long now) {
        sent = now;
        hasSent = true;
        collecting = false;
    }

    void reset() {
        collecting = false;
        hasSent = false;
    }
}
