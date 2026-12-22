package top.iencand.translex.client.web;

/** Server-side prompt cache totals are distinct from Mod-local cache hits. */
public final class MetricsCollectorTest {
    private MetricsCollectorTest() {
    }

    public static void main(String[] args) {
        MetricsCollector metrics = MetricsCollector.get();
        metrics.recordActualTokenUsage(100, 25, 40, true);
        metrics.recordActualTokenUsage(50, 10, 80, true);
        metrics.recordActualTokenUsage(30, 5, 0, false);
        assertEquals(180, metrics.getTotalActualPromptTokens(), "prompt total");
        assertEquals(40, metrics.getTotalActualCompletionTokens(), "completion total");
        assertEquals(90, metrics.getTotalActualCachedPromptTokens(),
                "cached prompt total, capped by prompt usage");
        assertEquals(150, metrics.getTotalCacheObservedPromptTokens(),
                "cache ratio denominator excludes providers that omit cache usage");
        assertEquals(0, metrics.getLocalHits(), "provider cache is not Mod-local cache");
        System.out.println("MetricsCollectorTest passed");
    }

    private static void assertEquals(long expected, long actual, String message) {
        if (expected != actual) {
            throw new AssertionError(message + ": expected " + expected + ", got " + actual);
        }
    }
}
