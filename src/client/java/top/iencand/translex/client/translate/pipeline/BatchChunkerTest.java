package top.iencand.translex.client.translate.pipeline;

import java.util.ArrayList;
import java.util.List;

/** Regression coverage for the large-batch retry storm seen in WebUI logs. */
public final class BatchChunkerTest {
    private BatchChunkerTest() {
    }

    public static void main(String[] args) {
        List<String> entries = new ArrayList<>();
        for (int i = 0; i < 1950; i++) entries.add("ITEM_" + i);
        List<List<String>> initial = BatchChunker.split(entries, String::length, 50, 6500);
        assertEquals(1950, initial.stream().mapToInt(List::size).sum(), "no entry is lost");
        assertTrue(initial.size() > 1, "large submission is split");
        assertTrue(initial.stream().allMatch(chunk -> chunk.size() <= 50),
                "no initial request contains more than 50 entries");

        List<String> tooltip = new ArrayList<>();
        for (int i = 0; i < 35; i++) tooltip.add("x".repeat(90));
        assertEquals(1, BatchChunker.split(tooltip, String::length, 50, 6500).size(),
                "a 35-line item tooltip fits one initial request");
        List<String> fiftyOne = new ArrayList<>();
        for (int i = 0; i < 51; i++) fiftyOne.add("x".repeat(90));
        assertEquals(List.of(50, 1), BatchChunker.split(fiftyOne, String::length, 50, 6500)
                        .stream().map(List::size).toList(),
                "entry limit splits after 50 lines");
        List<String> longLines = new ArrayList<>();
        for (int i = 0; i < 35; i++) longLines.add("x".repeat(200));
        assertEquals(2, BatchChunker.split(longLines, String::length, 50, 6500).size(),
                "long tooltips still obey the payload limit");

        List<List<String>> retry = BatchChunker.split(entries.subList(0, 24),
                String::length, 8, 1400);
        assertEquals(3, retry.size(), "missing entries are regrouped into small batches");
        assertEquals(59, BatchChunker.split(entries.subList(0, 470),
                        String::length, 8, 1400).size(),
                "470 missing entries become 59 requests, not 470 single requests");
        assertEquals(List.of("ITEM_0", "ITEM_1"), retry.get(0).subList(0, 2),
                "entry order is retained");

        List<List<String>> bySize = BatchChunker.split(
                List.of("a".repeat(90), "b".repeat(90), "c"),
                String::length, 50, 130);
        assertEquals(3, bySize.size(), "payload size also splits requests");
        assertEquals(List.of(), BatchChunker.split(List.<String>of(), String::length, 50, 6500),
                "empty input makes no request");
        System.out.println("BatchChunkerTest passed");
    }

    private static void assertEquals(Object expected, Object actual, String message) {
        if (!expected.equals(actual)) throw new AssertionError(message + ": expected " + expected + ", got " + actual);
    }

    private static void assertTrue(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }
}
