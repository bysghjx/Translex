package top.iencand.translex.client.translate;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * Shared by the client's translation sources. Counts physical attempts, not logical subscribers.
 * No caller waits for a permit. Network calls and completion handlers always run outside our lock.
 */
final class TranslationScheduler {
    static final int LIMIT = 4;
    static final int AUTOMATIC_LIMIT = LIMIT - 1;
    static final int CAPACITY = 128;
    static final int AUTOMATIC_QUEUE = CAPACITY - 16;
    private static final int FAIR_AFTER = 8;
    private final ScheduledExecutorService timer;
    private final LongSupplier clock;
    private final List<Ticket> queue = new ArrayList<>();
    private final LinkedHashMap<Endpoint, Pause> paused = new LinkedHashMap<>();
    private int active;
    private int automatic;
    private int consecutive;
    private boolean closed;
    private boolean draining;
    private int pauses;
    private ScheduledFuture<?> wake;
    private long wakeAt;

    /** Use the same rate limit across models on a service. Never log the endpoint or secret. */
    record Endpoint(String provider, String url, String credential) {
        @Override public String toString() { return "[translation connection]"; }
    }

    private static final class Pause {
        long until;
        Ticket probe;
    }

    TranslationScheduler(ScheduledExecutorService timer, LongSupplier clock) {
        this.timer = timer;
        this.clock = clock;
    }

    final class Ticket {
        final Endpoint endpoint;
        final Supplier<RequestPriority> priority;
        final BooleanSupplier needed;
        final Runnable start;
        final Runnable discard;
        final Runnable reject;
        final long queuedAt = clock.getAsLong();
        boolean running;
        boolean background;
        boolean done;

        Ticket(Endpoint endpoint, Supplier<RequestPriority> priority, BooleanSupplier needed,
               Runnable start, Runnable discard, Runnable reject) {
            this.endpoint = endpoint;
            this.priority = priority;
            this.needed = needed;
            this.start = start;
            this.discard = discard;
            this.reject = reject;
        }

        void submit() {
            boolean manual = priority.get().manual;
            if (waiting() >= AUTOMATIC_QUEUE) prune();
            Runnable denied = null;
            synchronized (TranslationScheduler.this) {
                if (done) return;
                if (closed) denied = discard;
                else if (queue.size() >= (manual ? CAPACITY : AUTOMATIC_QUEUE)) denied = manual ? reject : discard;
                else queue.add(this);
                if (denied != null) done = true;
            }
            if (denied != null) denied.run();
            else pump();
        }

        void release() { release(-1); }

        /** A non-negative delay is the cooldown for a 429 response, not a retry instruction. */
        void release(long cooldownMillis) {
            synchronized (TranslationScheduler.this) {
                if (done) return;
                done = true;
                if (!running) {
                    queue.remove(this);
                } else {
                    active--;
                    if (background) automatic--;
                    Pause previous = paused.get(endpoint);
                    if (!closed && cooldownMillis >= 0) {
                        long delay = TimeUnit.MILLISECONDS.toNanos(Math.min(cooldownMillis, 86_400_000L));
                        long now = clock.getAsLong();
                        var pause = new Pause();
                        pause.until = now + Math.max(delay, previous == null ? 0L : previous.until - now);
                        paused.put(endpoint, pause);
                        if (paused.size() > CAPACITY) paused.remove(paused.keySet().iterator().next());
                    } else if (previous != null && previous.probe == this) paused.remove(endpoint);
                }
            }
            pump();
        }
    }

    private void prune() {
        List<Ticket> pending;
        synchronized (this) { pending = List.copyOf(queue); }
        for (var ticket : pending) {
            if (ticket.needed.getAsBoolean()) continue;
            synchronized (this) {
                if (!queue.remove(ticket)) continue;
                ticket.done = true;
            }
            ticket.discard.run();
        }
    }

    /** Releasing one source must not start another source from a session being torn down. */
    void whilePaused(Runnable action) {
        synchronized (this) { pauses++; }
        try {
            action.run();
        } finally {
            synchronized (this) { pauses--; }
            pump();
        }
    }

    /** Also called after a manual subscriber joins a queued warm-up. */
    void pump() {
        synchronized (this) {
            if (closed || pauses != 0 || draining) return;
            draining = true;
        }
        for (;;) {
            Ticket ticket;
            synchronized (this) {
                ticket = next();
                if (ticket == null) {
                    draining = false;
                    return;
                }
            }
            try {
                ticket.start.run();
            } catch (RuntimeException failure) {
                ticket.release();
                ticket.reject.run();
            }
        }
    }

    private Ticket next() {
        if (closed || pauses != 0 || active == LIMIT || queue.isEmpty()) return null;
        long now = clock.getAsLong();
        Ticket selected = null;
        RequestPriority best = null;
        long delay = Long.MAX_VALUE;
        boolean oldest = consecutive >= FAIR_AFTER && automatic < AUTOMATIC_LIMIT;
        for (Ticket ticket : queue) {
            RequestPriority p = ticket.priority.get();
            if (!p.manual && automatic >= AUTOMATIC_LIMIT) continue;
            Pause pause = paused.get(ticket.endpoint);
            if (pause != null) {
                if (pause.probe != null) continue;
                if (pause.until - now > 0) {
                    delay = Math.min(delay, pause.until - now);
                    continue;
                }
            }
            if (best == null || p.rank < best.rank) {
                selected = ticket;
                best = p;
                if (oldest) break;
            }
        }
        if (selected == null) {
            if (delay != Long.MAX_VALUE) wakeAfter(now, delay);
            return null;
        }
        queue.remove(selected);
        if (oldest) consecutive = 0;
        else if (automatic < AUTOMATIC_LIMIT) consecutive++;
        active++;
        selected.running = true;
        selected.background = !best.manual;
        if (selected.background) automatic++;
        Pause pause = paused.get(selected.endpoint);
        if (pause != null) pause.probe = selected;
        return selected;
    }

    private void wakeAfter(long now, long delay) {
        if (wake != null && !wake.isDone() && wakeAt - now <= delay && wakeAt - now > 0) return;
        if (wake != null) wake.cancel(false);
        wakeAt = now + delay;
        try {
            wake = timer.schedule(() -> {
                synchronized (this) { wake = null; }
                pump();
            }, delay, TimeUnit.NANOSECONDS);
        } catch (RejectedExecutionException ignored) {
            // Shutdown cancels each registered operation, including every delayed attempt.
        }
    }

    synchronized int waiting() { return queue.size(); }
    synchronized int active() { return active; }
    synchronized int automatic() { return automatic; }

    synchronized void close() {
        closed = true;
        if (wake != null) wake.cancel(false);
        paused.clear();
    }
}
