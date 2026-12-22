package top.iencand.translex.client.translate;

import java.util.EnumSet;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;
import top.iencand.translex.client.translate.RequestUsage.Source;

/** Optional cap for estimated input of automatic labels and inventory warming only. */
final class BackgroundTokenBudget {
    private static final long WINDOW = TimeUnit.MINUTES.toNanos(1);
    private final LongSupplier clock;
    private final EnumSet<Source> paused = EnumSet.noneOf(Source.class);
    private int limit;
    private long since, spent, generation;

    BackgroundTokenBudget(LongSupplier clock) { this.clock = clock; }

    synchronized void configure(int amount) {
        if (limit == amount) return;
        limit = Math.max(0, amount);
        reset(clock.getAsLong());
    }

    private void reset(long now) {
        generation++;
        since = now;
        spent = 0;
        paused.clear();
    }

    private void roll() {
        long now = clock.getAsLong();
        if (now - since >= WINDOW) reset(now);
    }

    synchronized boolean paused(Source source) {
        if (limit == 0) return false;
        roll();
        return paused.contains(source);
    }

    /** A reservation is released only if this attempt never enters the HTTP queue. */
    synchronized Reservation reserve(Source source, RequestPriority priority, long tokens) {
        if (limit == 0 || priority.manual || !source.budgeted()) return Reservation.FREE;
        roll();
        if (paused.contains(source) || tokens > limit - spent) {
            paused.add(source);
            return null;
        }
        spent += tokens;
        return new Reservation(generation, tokens);
    }

    synchronized void refund(Reservation reservation) {
        if (reservation == Reservation.FREE || generation != reservation.generation()) return;
        spent -= reservation.amount();
        paused.clear();
    }

    record Reservation(long generation, long amount) {
        static final Reservation FREE = new Reservation(-1, 0);
    }
}
