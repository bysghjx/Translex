package top.iencand.translex.client.translate.ravengard;

import top.iencand.translex.client.translate.cache.BoundedLruMap;
import java.util.Map;

/**
 * Pure JVM in-flight and completed-result gate for Ravengard requests.
 *
 * <p>It is deliberately independent of the translation pipeline. An adapter
 * can use the normalized dialogue/tooltip key as the identity and submit only
 * when {@link #claim(String)} returns {@link Claim#SUBMIT}.</p>
 */
public final class RavengardTranslationGate {

    public enum Claim {
        SUBMIT,
        IN_FLIGHT,
        SKIP
    }

    private enum State {
        IN_FLIGHT,
        COMPLETE, FAILED
    }

    private record Entry(State state, long retryAt) { }
    private final Map<String, Entry> states;
    private final java.util.function.LongSupplier clock;

    public RavengardTranslationGate() { this(2048); }
    public RavengardTranslationGate(int capacity) { this(capacity, System::nanoTime); }
    public RavengardTranslationGate(int capacity, java.util.function.LongSupplier clock) {
        states = new BoundedLruMap<>(capacity);
        this.clock = clock;
    }
    public synchronized Object requestToken(String key) { return states.get(key); }
    public synchronized boolean complete(Object token, String key) {
        return token != null && states.get(key) == token && complete(key);
    }
    public synchronized boolean fail(Object token, String key) {
        return token != null && states.get(key) == token && fail(key);
    }

    public synchronized void discard(Object token, String key) {
        if (token != null && states.get(key) == token) states.remove(key);
    }

    public synchronized Claim claim(String key) {
        if (key == null || key.isBlank()) {
            return Claim.SKIP;
        }
        Entry current = states.get(key);
        if (current == null || (current.state() == State.FAILED && clock.getAsLong() - current.retryAt() >= 0)) {
            states.put(key, new Entry(State.IN_FLIGHT, 0));
            return Claim.SUBMIT;
        }
        return current.state() == State.IN_FLIGHT ? Claim.IN_FLIGHT : Claim.SKIP;
    }

    /** A completion alone cannot supply a result after both cache levels missed. */
    public synchronized Claim refresh(String key) {
        if (isInFlight(key)) return Claim.IN_FLIGHT;
        states.remove(key);
        return claim(key);
    }

    public synchronized Claim claimMissing(String key) {
        if (key != null && hasState(key, State.COMPLETE)) states.remove(key);
        return claim(key);
    }

    public synchronized boolean complete(String key) {
        if (key == null || key.isBlank()
                || !hasState(key, State.IN_FLIGHT)) {
            return false;
        }
        states.put(key, new Entry(State.COMPLETE, 0));
        return true;
    }

    /**
     * Throttle a failed request independently of the render and inventory scan rates.
     */
    public synchronized boolean fail(String key) {
        if (key == null || key.isBlank()
                || !hasState(key, State.IN_FLIGHT)) {
            return false;
        }
        states.put(key, new Entry(State.FAILED, clock.getAsLong() + java.util.concurrent.TimeUnit.SECONDS.toNanos(10)));
        return true;
    }

    public synchronized void clearFailures() {
        states.values().removeIf(e -> e.state() == State.FAILED);
    }

    public synchronized boolean waiting(String key) {
        Entry current = states.get(key);
        return current != null && (current.state() == State.IN_FLIGHT
                || current.state() == State.FAILED && clock.getAsLong() - current.retryAt() < 0);
    }

    public synchronized boolean isInFlight(String key) {
        return key != null && hasState(key, State.IN_FLIGHT);
    }

    public synchronized boolean isCompleted(String key) {
        return key != null && hasState(key, State.COMPLETE);
    }

    private boolean hasState(String key, State state) {
        Entry entry = states.get(key);
        return entry != null && entry.state() == state;
    }

    public synchronized void clear() {
        states.clear();
    }

    public synchronized int size() {
        return states.size();
    }
}
