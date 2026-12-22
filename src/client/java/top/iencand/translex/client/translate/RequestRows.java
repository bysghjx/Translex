package top.iencand.translex.client.translate;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import java.util.function.IntConsumer;
import java.util.function.IntPredicate;
import java.util.stream.IntStream;

/**
 * Subscriber-local mapping from dense wire indices to the original queued rows.
 * Shared HTTP payloads never own the subscriber's colors, gates or completion handlers.
 */
public final class RequestRows {
    private static final Gson JSON = new GsonBuilder().disableHtmlEscaping().create();
    private final IntPredicate needed;
    private final IntConsumer expire;
    private volatile List<Integer> indices;

    public RequestRows(int count, IntPredicate needed, IntConsumer expire) {
        this.needed = needed;
        this.expire = expire;
        this.indices = IntStream.range(0, count).boxed().toList();
    }

    public int size() { return indices.size(); }

    public <T> List<T> select(List<T> original) {
        List<Integer> current = indices;
        return original.size() == current.size() ? original : current.stream().map(original::get).toList();
    }

    BitSet active(boolean enabled) {
        var result = new BitSet();
        var current = indices;
        if (enabled) {
            for (int i = 0; i < current.size(); i++) {
                if (needed.test(current.get(i))) result.set(i);
            }
        }
        return result;
    }

    /** Only indices are updated while the service lock is held. Invoke callbacks after unlocking. */
    void retain(BitSet union, BitSet active, List<Runnable> expired) {
        var current = indices;
        var next = new ArrayList<Integer>(union.cardinality());
        for (int i = 0; i < current.size(); i++) {
            int original = current.get(i);
            if (!active.get(i)) expired.add(() -> expire.accept(original));
            if (union.get(i)) next.add(original);
        }
        indices = List.copyOf(next);
    }

    static String subset(String payload, BitSet retained) {
        JsonObject original = JsonParser.parseString(payload).getAsJsonObject();
        JsonObject next = new JsonObject();
        for (int i = retained.nextSetBit(0); i >= 0; i = retained.nextSetBit(i + 1)) {
            next.add(Integer.toString(next.size()), original.get(Integer.toString(i)));
        }
        return JSON.toJson(next);
    }
}
