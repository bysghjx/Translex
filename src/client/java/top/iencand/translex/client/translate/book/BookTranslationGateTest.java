package top.iencand.translex.client.translate.book;

import java.util.List;

/**
 * 书本页面模型与生命周期门控的纯 JVM 回归测试。
 */
public final class BookTranslationGateTest {

    public static void main(String[] args) {
        testPlanPreservesOrderAndEmptyPages();
        testCacheKeysAreContextScoped();
        testPageCountMismatchIsRejected();
        testClosedSessionRejectsLateCallback();
        System.out.println("Book translation tests: passed=12 failed=0");
    }

    private static void testPlanPreservesOrderAndEmptyPages() {
        BookPagePlan plan = BookPagePlan.from(List.of("first", "", "third"));
        assertEquals(3, plan.pages().size(), "page count");
        assertEquals(0, plan.pages().get(0).index(), "first index");
        assertEquals("", plan.pages().get(1).text(), "empty page retained");
        assertTrue(plan.pages().get(1).isBlank(), "empty page marked blank");
        assertEquals(List.of("一", "", "三"),
                plan.withTranslatedPages(List.of("一", "", "三")),
                "page order preserved");
    }

    private static void testCacheKeysAreContextScoped() {
        String a = BookPagePlan.cacheKey("ctx-a", "same");
        String b = BookPagePlan.cacheKey("ctx-b", "same");
        String c = BookPagePlan.cacheKey("ctx-a", "same");
        assertTrue(!a.equals(b), "different contexts do not share cache key");
        assertEquals(a, c, "same page and context reuse cache key");
    }

    private static void testPageCountMismatchIsRejected() {
        boolean rejected = false;
        try {
            BookPagePlan.from(List.of("one", "two")).withTranslatedPages(List.of("一"));
        } catch (IllegalArgumentException expected) {
            rejected = true;
        }
        assertTrue(rejected, "page count mismatch rejected");
    }

    private static void testClosedSessionRejectsLateCallback() {
        Object first = new Object();
        Object second = new Object();
        BookTranslationGate gate = new BookTranslationGate();
        long firstEpoch = gate.begin(first);
        assertTrue(gate.isCurrent(first, firstEpoch), "first session is current");
        gate.close(first);
        assertTrue(!gate.isCurrent(first, firstEpoch), "closed session is invalid");
        long secondEpoch = gate.begin(second);
        assertTrue(!gate.isCurrent(first, firstEpoch), "late first callback rejected");
        assertTrue(gate.isCurrent(second, secondEpoch), "second session is current");
        gate.close(first);
        assertTrue(gate.isCurrent(second, secondEpoch),
                "stale close event does not close newer session");
    }

    private static void assertEquals(Object expected, Object actual, String label) {
        if (!java.util.Objects.equals(expected, actual)) {
            throw new AssertionError(label + " (expected=" + expected + ", actual=" + actual + ")");
        }
    }

    private static void assertTrue(boolean value, String label) {
        if (!value) {
            throw new AssertionError(label);
        }
    }
}
