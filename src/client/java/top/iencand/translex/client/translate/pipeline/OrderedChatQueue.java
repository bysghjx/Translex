package top.iencand.translex.client.translate.pipeline;

import java.util.LinkedHashMap;
import java.util.function.Consumer;

/** One completion per in-flight message, delivered in chat order on the client thread. */
final class OrderedChatQueue<T> {
    private final LinkedHashMap<String, Reply<T>> pending = new LinkedHashMap<>();

    private static final class Reply<T> {
        final Consumer<T> publish;
        boolean ready;
        T value;

        Reply(Consumer<T> publish) { this.publish = publish; }
    }

    /** A null callback indicates a duplicate. Completing with null releases a failed message. */
    synchronized Consumer<T> reserve(String key, Consumer<T> publish) {
        if (pending.containsKey(key)) return null;
        Reply<T> reply = new Reply<>(publish);
        pending.put(key, reply);
        return value -> complete(key, reply, value);
    }

    private synchronized void complete(String key, Reply<T> reply, T value) {
        if (pending.get(key) != reply || reply.ready) return;
        reply.value = value;
        reply.ready = true;
        while (!pending.isEmpty() && pending.firstEntry().getValue().ready) {
            Reply<T> next = pending.pollFirstEntry().getValue();
            if (next.value != null) next.publish.accept(next.value);
        }
    }

    synchronized void clear() { pending.clear(); }
}
