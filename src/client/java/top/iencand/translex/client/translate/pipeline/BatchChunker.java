package top.iencand.translex.client.translate.pipeline;

import java.util.ArrayList;
import java.util.List;
import java.util.function.ToIntFunction;

/** Bounds both dictionary entry count and approximate encoded payload size. */
public final class BatchChunker {
    private BatchChunker() {
    }

    public static <T> List<List<T>> split(
            List<T> entries, ToIntFunction<T> textLength, int maxEntries, int maxChars) {
        if (maxEntries < 1 || maxChars < 1) throw new IllegalArgumentException("positive limits required");
        List<List<T>> chunks = new ArrayList<>();
        List<T> current = new ArrayList<>();
        int currentChars = 0;
        for (T entry : entries) {
            // Account for the JSON key, quotes, comma and escaping overhead.
            int chars = Math.max(0, textLength.applyAsInt(entry)) + 24;
            if (!current.isEmpty()
                    && (current.size() >= maxEntries || currentChars + chars > maxChars)) {
                chunks.add(List.copyOf(current));
                current.clear();
                currentChars = 0;
            }
            current.add(entry);
            currentChars += chars;
        }
        if (!current.isEmpty()) chunks.add(List.copyOf(current));
        return chunks;
    }
}
