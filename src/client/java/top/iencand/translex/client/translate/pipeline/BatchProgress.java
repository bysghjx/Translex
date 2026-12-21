package top.iencand.translex.client.translate.pipeline;

import java.util.Objects;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.IntSupplier;
import top.iencand.translex.client.translate.render.TranslationProgressTracker;
import top.iencand.translex.client.util.I18nHelper;

/** Coalesced, client-thread chat progress. Automatic and in-place sources stay silent. */
final class BatchProgress {
    static final Consumer<Runnable> QUIET = ignored -> {};
    private final String display;
    private final ScheduledExecutorService timer;
    private final Consumer<Runnable> client;
    private final IntSupplier outstanding;
    private final IntSupplier queued;
    private final TranslationProgressTracker tracker = new TranslationProgressTracker();
    private final AtomicBoolean scheduled = new AtomicBoolean();

    BatchProgress(String display, ScheduledExecutorService timer, Consumer<Runnable> client,
                  IntSupplier outstanding, IntSupplier queued) {
        this.display = display;
        this.timer = timer;
        this.client = Objects.requireNonNull(client);
        this.outstanding = outstanding;
        this.queued = queued;
    }

    void changed() {
        post(() -> {
            int count = outstanding.getAsInt();
            if (count == 0) tracker.removeLoading(display);
            else tracker.updateLoading(display, I18nHelper.translate("translex.info.translating_batch", count));
        });
    }

    void preparing() {
        if (client == QUIET || !scheduled.compareAndSet(false, true)) return;
        try {
            timer.schedule(() -> {
                scheduled.set(false);
                post(() -> {
                    int count = queued.getAsInt();
                    if (count > 0) tracker.updateLoading(display, I18nHelper.translate("translex.info.preparing", count));
                });
            }, 50, TimeUnit.MILLISECONDS);
        } catch (RejectedExecutionException closed) {
            scheduled.set(false);
        }
    }

    void clear() { post(() -> tracker.removeLoading(display)); }

    private void post(Runnable action) {
        if (client == QUIET) return;
        try {
            client.accept(action);
        } catch (RejectedExecutionException closed) {
            // A closed game client cannot show further progress.
        }
    }
}
