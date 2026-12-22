package top.iencand.translex.client.translate.cache;

import net.minecraft.network.chat.Component;

import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

/**
 * A rendered component belongs to one UUID. A pending request or cooldown belongs
 * to its source-specific template, even if the server rotates several names on one UUID.
 */
public class DynamicLabelGate {

    public enum Claim {
        SUBMIT,
        IN_FLIGHT,
        SKIP
    }

    public enum Probe { READ_CACHE, SUBMIT, WAIT }

    private enum State {
        IN_FLIGHT,
        COMPLETE,
        FAILED
    }

    private static final long MIN_VISIBLE = TimeUnit.MILLISECONDS.toNanos(260);
    private static final long FRAME_GRACE = TimeUnit.MILLISECONDS.toNanos(160);
    private static final long MAX_FRAME_GAP = TimeUnit.MILLISECONDS.toNanos(400);
    private static final long OBSERVATION_EXPIRY = TimeUnit.MILLISECONDS.toNanos(650);
    private static final int MAX_FAILURES = 5;
    private enum Phase { OBSERVING, UNCONFIGURED, IN_FLIGHT, FAILED }
    // One timestamp pair per template, not per UUID or frame. Access under the gate lock.
    private static final class Visibility {
        long first, last;
        long grace = FRAME_GRACE;
        boolean confirmed;

        Visibility(long now) { first = last = now; }

        void touch(long now, boolean rendered, long frameNanos) {
            if (!rendered) confirmed = true;
            // Allow a slow client time to draw its next frame; a loading pause still breaks continuity.
            long frame = Math.clamp(frameNanos, 0L, MAX_FRAME_GAP);
            grace = Math.clamp(frame + frame / 2, FRAME_GRACE, MAX_FRAME_GAP);
            if (now - last > grace) first = now;
            last = now;
        }

        boolean eligible(long now) {
            return confirmed || (last - first >= MIN_VISIBLE && now - last <= grace);
        }
    }
    private record Attempt(Phase phase, Entry token, long retryAt, int failures, Visibility visibility) {}
    private final Map<UUID, Entry> entries;
    private final LongSupplier clock;

    private final Map<String, Attempt> attempts;
    private final Map<String, String> translatedTemplates;
    private final int capacity;

    protected DynamicLabelGate(int capacity, LongSupplier clock) {
        entries = new BoundedLruMap<>(capacity);
        attempts = new BoundedLruMap<>(capacity);
        translatedTemplates = new BoundedLruMap<>(capacity);
        this.capacity = capacity;
        this.clock = clock;
    }

    public int capacity() { return capacity; }

    /** Cached results are immediately eligible. Only cold requests are subject to visibility checks. */
    public Probe probe(String key, boolean configured, boolean rendered) {
        return probe(key, configured, rendered, 0L);
    }

    public synchronized Probe probe(String key, boolean configured, boolean rendered, long frameNanos) {
        Attempt pending = attempts.get(key);
        if (pending == null) return Probe.READ_CACHE;
        return switch (pending.phase()) {
            case IN_FLIGHT -> {
                if (pending.visibility() != null) pending.visibility().touch(clock.getAsLong(), rendered, frameNanos);
                yield Probe.WAIT;
            }
            case UNCONFIGURED -> configured ? Probe.READ_CACHE : Probe.WAIT;
            case FAILED -> clock.getAsLong() - pending.retryAt() < 0 ? Probe.WAIT : Probe.READ_CACHE;
            case OBSERVING -> {
                long now = clock.getAsLong();
                Visibility view = pending.visibility();
                if (now - view.last > OBSERVATION_EXPIRY) yield Probe.READ_CACHE;
                view.touch(now, rendered, frameNanos);
                yield view.eligible(now) ? Probe.SUBMIT : Probe.WAIT;
            }
        };
    }

    private int failures(String key) {
        Attempt pending = attempts.get(key);
        return pending == null ? 0 : pending.failures();
    }

    public synchronized void observeMiss(String key) {
        attempts.put(key, new Attempt(Phase.OBSERVING, null, 0, failures(key), new Visibility(clock.getAsLong())));
    }

    public synchronized String translatedTemplate(String key) {
        return translatedTemplates.get(key);
    }

    public synchronized void unavailable(String key) {
        attempts.put(key, new Attempt(Phase.UNCONFIGURED, null, 0, 0, null));
    }

    private boolean owns(Object token, String key) {
        Attempt pending = attempts.get(key);
        return pending != null && token != null && pending.token() == token;
    }

    public synchronized boolean needed(Object token, String key) {
        Attempt attempt = attempts.get(key);
        return attempt != null && token != null && attempt.token() == token
                && (attempt.visibility() == null || attempt.visibility().eligible(clock.getAsLong()));
    }

    public synchronized void discard(Object token, UUID id, String key) {
        if (owns(token, key)) attempts.remove(key);
        if (entries.get(id) == token) entries.remove(id);
    }

    /**
     * A different title can occupy the UUID before this response arrives. A validated response
     * is still useful for its own template. A reset or a newer attempt invalidates this token.
     */
    public synchronized boolean finishTemplate(Object token, String key, String template) {
        if (!owns(token, key)) return false;
        attempts.remove(key);
        translatedTemplates.put(key, template);
        return true;
    }

    /** Opaque identity of this particular request; eviction/clear/reclaim invalidates it. */
    public synchronized Object requestToken(UUID id) { return entries.get(id); }

    public synchronized boolean complete(Object token, UUID id, String text, String cacheKey,
                                         String renderKey, String registryHash, String template, Component translated) {
        return token != null && entries.get(id) == token
                && complete(id, text, cacheKey, renderKey, registryHash, template, translated);
    }

    public synchronized boolean fail(Object token, UUID id, String text, String cacheKey, String renderKey) {
        if (!owns(token, cacheKey)) return false;
        boolean current = entries.get(id) == token;
        markFailed(id, text, cacheKey, renderKey, current);
        return current;
    }

    public synchronized Claim claim(UUID id, String originalText, String cacheKey) {
        return claim(id, originalText, cacheKey, null);
    }

    public synchronized Claim claim(
            UUID id,
            String originalText,
            String cacheKey,
            String renderKey) {
        if (id == null || originalText == null || originalText.isBlank()
                || cacheKey == null || cacheKey.isBlank()) {
            return Claim.SKIP;
        }
        Entry current = entries.get(id);
        if (current != null && current.originalText().equals(originalText)
                && current.cacheKey().equals(cacheKey)) {
            if (current.state() == State.IN_FLIGHT && owns(current, cacheKey)) return Claim.IN_FLIGHT;
            if (current.state() == State.COMPLETE
                    || (current.state() == State.FAILED && clock.getAsLong() - current.retryAtNanos() < 0)) {
                return Claim.SKIP;
            }
        }
        Entry pending = new Entry(originalText, cacheKey, renderKey, State.IN_FLIGHT, null, null, null, 0);
        entries.put(id, pending);
        Attempt before = attempts.get(cacheKey);
        Visibility view = before != null && before.phase() == Phase.OBSERVING ? before.visibility() : null;
        attempts.put(cacheKey, new Attempt(Phase.IN_FLIGHT, pending, 0, failures(cacheKey), view));
        return Claim.SUBMIT;
    }

    public synchronized boolean complete(UUID id, String originalText, String cacheKey) {
        return complete(id, originalText, cacheKey, null, null, null, null);
    }

    public synchronized boolean complete(
            UUID id,
            String originalText,
            String cacheKey,
            Component translated) {
        return complete(id, originalText, cacheKey, null, null, null, translated);
    }

    public synchronized boolean complete(
            UUID id,
            String originalText,
            String cacheKey,
            String renderKey,
            String registryHash,
            String translatedTemplate,
            Component translated) {
        Entry current = entries.get(id);
        if (current == null || !current.originalText().equals(originalText)
                || !current.cacheKey().equals(cacheKey)
                || current.state() != State.IN_FLIGHT) {
            return false;
        }
        if (owns(current, cacheKey)) attempts.remove(cacheKey);
        entries.put(id, new Entry(
                originalText, cacheKey, renderKey, State.COMPLETE,
                registryHash, translatedTemplate, translated, 0));
        return true;
    }

    public synchronized boolean fail(UUID id, String originalText, String cacheKey) {
        return fail(id, originalText, cacheKey, null);
    }

    public synchronized boolean fail(
            UUID id,
            String originalText,
            String cacheKey,
            String renderKey) {
        Entry current = entries.get(id);
        if (current == null || current.state() != State.IN_FLIGHT
                || !current.originalText().equals(originalText) || !current.cacheKey().equals(cacheKey)) {
            return false;
        }
        markFailed(id, originalText, cacheKey, renderKey, true);
        return true;
    }

    private void markFailed(UUID id, String originalText, String cacheKey, String renderKey, boolean current) {
        int failures = Math.min(MAX_FAILURES, failures(cacheKey) + 1);
        long seconds = Math.min(120, 10L << (failures - 1));
        long retryAt = clock.getAsLong() + TimeUnit.SECONDS.toNanos(seconds);
        attempts.put(cacheKey, new Attempt(Phase.FAILED, null, retryAt, failures, null));
        if (current) entries.put(id, new Entry(originalText, cacheKey, renderKey, State.FAILED,
                null, null, null, retryAt));
    }

    /**
     * Seeds the gate from a persistent cache hit.
     *
     * <p>A cache hit can arrive after the same UUID has already moved to a new
     * title, so it is allowed to replace the previous entry. Older async
     * callbacks still cannot overwrite it because they must use
     * {@link #complete(UUID, String, String, Component)} and match the current
     * title and cache key.</p>
     */
    public synchronized void storeCompleted(
            UUID id,
            String originalText,
            String cacheKey,
            Component translated) {
        storeCompleted(id, originalText, cacheKey, null, null, null, translated);
    }

    public synchronized void storeCompleted(
            UUID id,
            String originalText,
            String cacheKey,
            String renderKey,
            String registryHash,
            String translatedTemplate,
            Component translated) {
        if (id == null || originalText == null || originalText.isBlank()
                || cacheKey == null || cacheKey.isBlank() || translated == null) {
            return;
        }
        if (translatedTemplate != null) translatedTemplates.put(cacheKey, translatedTemplate);
        attempts.remove(cacheKey);
        Entry current = entries.get(id);
        if (current != null && current.state() == State.COMPLETE
                && current.originalText().equals(originalText)
                && current.cacheKey().equals(cacheKey)
                && Objects.equals(current.renderKey(), renderKey)
                && Objects.equals(current.registryHash(), registryHash)
                && current.translated() == translated) {
            return;
        }
        entries.put(id, new Entry(
                originalText, cacheKey, renderKey, State.COMPLETE,
                registryHash, translatedTemplate, translated, 0));
    }

    /**
     * Returns the completed in-memory result for the exact current title.
     *
     * <p>{@code null} means either that the request is still in flight, that it
     * failed, or that the UUID/title/cache key no longer matches.</p>
     */
    public synchronized Component completed(UUID id, String originalText, String cacheKey) {
        return completed(id, originalText, cacheKey, null, null);
    }

    public synchronized Component completed(
            UUID id,
            String originalText,
            String cacheKey,
            String renderKey,
            String registryHash) {
        Entry current = entries.get(id);
        if (current == null || current.state() != State.COMPLETE
                || !current.originalText().equals(originalText)
                || !current.cacheKey().equals(cacheKey)
                || !Objects.equals(current.renderKey(), renderKey)
                || !Objects.equals(current.registryHash(), registryHash)) {
            return null;
        }
        return current.translated();
    }

    /** Returns the translated template for a same-shape result. */
    public synchronized String completedTemplate(
            UUID id,
            String originalText,
            String cacheKey,
            String renderKey) {
        Entry current = entries.get(id);
        if (current == null || current.state() != State.COMPLETE
                || !current.originalText().equals(originalText)
                || !current.cacheKey().equals(cacheKey)) {
            return null;
        }
        return current.translatedTemplate();
    }

    /** Re-renders a completed template with the current BossBar color registry. */
    public synchronized boolean updateRendered(
            UUID id,
            String originalText,
            String cacheKey,
            String renderKey,
            String registryHash,
            Component translated) {
        Entry current = entries.get(id);
        if (current == null || current.state() != State.COMPLETE
                || !current.originalText().equals(originalText)
                || !current.cacheKey().equals(cacheKey)
                || current.translatedTemplate() == null
                || translated == null) {
            return false;
        }
        entries.put(id, new Entry(
                current.originalText(), current.cacheKey(), renderKey,
                State.COMPLETE, registryHash, current.translatedTemplate(),
                translated, 0));
        return true;
    }

    public synchronized void clear() {
        entries.clear();
        attempts.clear();
        translatedTemplates.clear();
    }

    public synchronized void clearFailures() {
        entries.values().removeIf(e -> e.state() == State.FAILED);
        attempts.values().removeIf(e -> e.phase() != Phase.IN_FLIGHT);
    }

    public synchronized int size() {
        return entries.size();
    }

    private record Entry(
            String originalText,
            String cacheKey,
            String renderKey,
            State state,
            String registryHash,
            String translatedTemplate,
            Component translated,
            long retryAtNanos) {
    }
}
