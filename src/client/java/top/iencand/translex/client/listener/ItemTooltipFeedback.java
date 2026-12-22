package top.iencand.translex.client.listener;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import org.slf4j.LoggerFactory;
import top.iencand.translex.client.translate.ItemTranslationOutcome;

/** Manual item requests only. A late completion must never affect a newly opened inventory. */
public final class ItemTooltipFeedback {
    public enum Status {
        NONE, HINT, BUSY, FAILED, MISSING_KEY, PARTIAL, TIMEOUT, INVALID_KEY, RATE_LIMITED, QUEUE_FULL;

        static Status from(ItemTranslationOutcome result) {
            return switch (result) {
                case SUCCESS -> NONE;
                case FAILED -> FAILED;
                case MISSING_KEY -> MISSING_KEY;
                case PARTIAL -> PARTIAL;
                case TIMEOUT -> TIMEOUT;
                case INVALID_KEY -> INVALID_KEY;
                case RATE_LIMITED -> RATE_LIMITED;
                case QUEUE_FULL -> QUEUE_FULL;
            };
        }
    }
    public static final ItemTooltipFeedback INSTANCE = new ItemTooltipFeedback(() -> System.nanoTime() / 1_000_000);
    private static final int INTRO_USES = 3;
    private static final long HOVER_MS = 500;
    private static final long ERROR_MS = 2500;
    private static final long UNREAD_MS = 30_000;
    private final java.util.Set<String> introItems = new java.util.HashSet<>();
    private final LongSupplier clock;
    private final Map<String, Request> requests = new HashMap<>();
    private String hovered;
    private int slot = -1;
    private long since;
    private int uses;
    private int savedUses;

    private static final class Request {
        Status status = Status.BUSY;
        boolean forced;
        long finishedAt;
        long visibleSince;
        long remaining = ERROR_MS;
        boolean visible;

        void pause(long now) {
            if (visible) remaining -= now - visibleSince;
            visible = false;
        }
    }

    ItemTooltipFeedback(LongSupplier clock) { this.clock = clock; }

    public synchronized void load(Path path) {
        if (!Files.isRegularFile(path)) return;
        try {
            savedUses = uses = Math.clamp(Integer.parseInt(Files.readString(path).trim()), 0, INTRO_USES);
        } catch (IOException | NumberFormatException ignored) {
            // A missing or unreadable onboarding counter simply enables the short introduction again.
        }
    }

    public synchronized void save(Path path) {
        if (savedUses == uses) return;
        try {
            Files.writeString(path, Integer.toString(uses));
            savedUses = uses;
        } catch (IOException e) {
            LoggerFactory.getLogger("Translex").warn("Could not save item hint count", e);
        }
    }

    /** Returns null when this item already has a request in flight. */
    public synchronized Consumer<ItemTranslationOutcome> begin(String key, boolean forced) {
        long now = clock.getAsLong();
        requests.values().removeIf(r -> r.status != Status.BUSY && now - r.finishedAt >= UNREAD_MS);
        Request current = requests.get(key);
        if (current != null && current.status == Status.BUSY) return null;
        Request request = new Request();
        request.forced = forced;
        requests.put(key, request);
        return outcome -> finish(key, request, Status.from(outcome));
    }

    public synchronized boolean forced(String key) {
        Request request = requests.get(key);
        return request != null && request.forced;
    }

    private synchronized void finish(String key, Request request, Status status) {
        if (requests.get(key) != request || request.status != Status.BUSY) return;
        request.status = status;
        request.finishedAt = clock.getAsLong();
        if (status == Status.NONE && uses < INTRO_USES && introItems.add(key)) uses++;
        if (status == Status.NONE && !key.equals(hovered)) requests.remove(key);
    }

    public synchronized Status status(int slotId, String key, boolean translated, boolean original,
                                      String hintMode) {
        long now = clock.getAsLong();
        if (slot != slotId || !key.equals(hovered)) {
            leave();
            hovered = key;
            slot = slotId;
            since = now;
        }
        Request current = requests.get(key);
        if (original) {
            if (current != null) current.pause(now);
            return Status.NONE;
        }
        if (current != null) {
            if (current.status == Status.BUSY || current.status == Status.NONE) return current.status;
            if (!current.visible) {
                current.visible = true;
                current.visibleSince = now;
            }
            if (now - current.finishedAt < UNREAD_MS && now - current.visibleSince < current.remaining) {
                return current.status;
            }
            requests.remove(key);
        }
        return !translated && hintsEnabled(hintMode) && now - since >= HOVER_MS ? Status.HINT : Status.NONE;
    }

    public synchronized boolean needsFeedback(boolean translated, String mode) {
        if (!requests.isEmpty()) {
            long now = clock.getAsLong();
            requests.values().removeIf(r -> r.status != Status.BUSY && now - r.finishedAt >= UNREAD_MS);
        }
        return !requests.isEmpty() || (!translated && hintsEnabled(mode));
    }

    private boolean hintsEnabled(String mode) {
        return "always".equals(mode) || ("auto".equals(mode) && uses < INTRO_USES);
    }

    public synchronized void leave() {
        Request current = requests.get(hovered);
        if (current != null) current.pause(clock.getAsLong());
        if (current != null && current.status == Status.NONE) requests.remove(hovered);
        hovered = null;
        slot = -1;
    }

    public synchronized void clear() {
        requests.clear();
        leave();
    }

    public static boolean fits(int lines, int lineHeight, int height) {
        return (lines + 1) * (lineHeight + 1) + 16 <= height;
    }
}
