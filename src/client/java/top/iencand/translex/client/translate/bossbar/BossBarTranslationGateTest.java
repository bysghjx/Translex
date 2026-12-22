package top.iencand.translex.client.translate.bossbar;

import net.minecraft.network.chat.Component;

import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 纯 JVM BossBar 去重与标题变更回归测试。
 */
public final class BossBarTranslationGateTest {

    private BossBarTranslationGateTest() {
    }

    public static void main(String[] args) {
        UUID id = UUID.randomUUID();
        AtomicLong now = new AtomicLong();
        BossBarTranslationGate gate = new BossBarTranslationGate(256, now::get);

        assertEquals(BossBarTranslationGate.Claim.SUBMIT,
                gate.claim(id, "The Watcher", "cache-a"),
                "first title submits");
        assertEquals(BossBarTranslationGate.Claim.IN_FLIGHT,
                gate.claim(id, "The Watcher", "cache-a"),
                "same title is in flight");
        Component translated = Component.literal("观察者");
        assertTrue(gate.complete(id, "The Watcher", "cache-a", translated),
                "matching request completes");
        assertSame(translated,
                gate.completed(id, "The Watcher", "cache-a"),
                "completed result is available from memory");
        assertEquals(BossBarTranslationGate.Claim.SKIP,
                gate.claim(id, "The Watcher", "cache-a"),
                "completed title is skipped");

        assertEquals(BossBarTranslationGate.Claim.SUBMIT,
                gate.claim(id, "The Watcher [Enraged]", "cache-b"),
                "changed title submits");
        assertFalse(gate.complete(id, "The Watcher", "cache-a"),
                "old callback cannot complete changed title");
        assertTrue(gate.fail(id, "The Watcher [Enraged]", "cache-b"),
                "current request can fail");
        assertNull(gate.completed(id, "The Watcher [Enraged]", "cache-b"),
                "failed title has no rendered result");
        assertEquals(BossBarTranslationGate.Claim.SKIP,
                gate.claim(id, "The Watcher [Enraged]", "cache-b"),
                "failed title is not retried every frame");
        assertEquals(BossBarTranslationGate.Claim.SUBMIT,
                gate.claim(id, "Health {0}", "cache-health", "health-500"),
                "a different title can submit during the old title's cooldown");
        Object failed = gate.requestToken(id);
        assertTrue(gate.fail(failed, id, "Health {0}", "cache-health", "health-500"),
                "numeric title can enter cooldown");
        now.set(TimeUnit.SECONDS.toNanos(10) - 1);
        assertEquals(BossBarTranslationGate.Claim.SKIP,
                gate.claim(id, "Health {0}", "cache-health", "health-499"),
                "numeric change alone does not bypass cooldown");
        now.incrementAndGet();
        assertEquals(BossBarTranslationGate.Claim.SUBMIT,
                gate.claim(id, "Health {0}", "cache-health", "health-498"),
                "same normalized title can retry once cooldown elapses");
        assertEquals(BossBarTranslationGate.Claim.IN_FLIGHT,
                gate.claim(id, "Health {0}", "cache-health", "health-497"),
                "further numeric changes share the pending retry");
        assertFalse(gate.complete(failed, id, "Health {0}", "cache-health", "health-500",
                        null, "Health {0}", translated),
                "old callback cannot finish the retry");
        assertTrue(gate.complete(gate.requestToken(id), id, "Health {0}", "cache-health", "health-498",
                        null, "生命值 {0}", translated),
                "retry can publish its result");

        gate.storeCompleted(id, "The Watcher [Enraged]", "cache-c", translated);
        assertSame(translated,
                gate.completed(id, "The Watcher [Enraged]", "cache-c"),
                "cache-seeded result is available from memory");
        gate.clear();
        assertEquals(0, gate.size(), "clear removes all entries");
        assertNull(gate.completed(id, "The Watcher [Enraged]", "cache-c"),
                "clear removes completed results");

        UUID colorId = UUID.randomUUID();
        assertEquals(BossBarTranslationGate.Claim.SUBMIT,
                gate.claim(colorId, "The Watcher", "cache-color", "shape-a"),
                "same text and shape submits once");
        Component red = Component.literal("观察者").withStyle(net.minecraft.ChatFormatting.RED);
        assertTrue(gate.complete(
                        colorId, "The Watcher", "cache-color", "shape-a",
                        "color-a", "[[0||The Watcher]]", red),
                "colored result completes");
        assertSame(red,
                gate.completed(colorId, "The Watcher", "cache-color", "shape-a", "color-a"),
                "same color returns completed result");
        assertNull(gate.completed(
                        colorId, "The Watcher", "cache-color", "shape-a", "color-b"),
                "color change requires rerender, not a new request");
        assertEquals("[[0||The Watcher]]",
                gate.completedTemplate(colorId, "The Watcher", "cache-color", "shape-a"),
                "same shape reuses translated template");
        assertEquals(BossBarTranslationGate.Claim.SKIP,
                gate.claim(colorId, "The Watcher", "cache-color", "shape-a"),
                "color change does not submit another request");
        Component blue = Component.literal("观察者").withStyle(net.minecraft.ChatFormatting.BLUE);
        assertTrue(gate.updateRendered(
                        colorId, "The Watcher", "cache-color", "shape-a", "color-b", blue),
                "same-shape result can be rerendered");
        assertSame(blue,
                gate.completed(colorId, "The Watcher", "cache-color", "shape-a", "color-b"),
                "rerendered result uses the new color");
        assertEquals(BossBarTranslationGate.Claim.SKIP,
                gate.claim(colorId, "The Watcher", "cache-color", "shape-b"),
                "render-only changes do not submit another request");
        assertEquals(BossBarTranslationGate.Claim.SUBMIT,
                gate.claim(colorId, "The Watcher", "cache-new-shape", "shape-b"),
                "a changed encoded template/cache key submits a new request");

        UUID countdownId = UUID.randomUUID();
        assertEquals(BossBarTranslationGate.Claim.SUBMIT,
                gate.claim(countdownId, "Sale - {0} {1}", "cache-countdown", "shape-countdown"),
                "countdown template submits once");
        Component countdown = Component.literal("促销 - 11d 05h");
        assertTrue(gate.complete(
                        countdownId, "Sale - {0} {1}", "cache-countdown", "shape-countdown",
                        "countdown-color", "[[0||Sale - {0} {1}]]", countdown),
                "countdown template completes");
        assertEquals(BossBarTranslationGate.Claim.SKIP,
                gate.claim(countdownId, "Sale - {0} {1}", "cache-countdown", "shape-countdown-10d"),
                "updated countdown values reuse the normalized request identity");
        assertNull(gate.completed(countdownId, "Sale - {0} {1}", "cache-countdown",
                        "shape-countdown-10d", "countdown-color"),
                "old rendered countdown must not be reused for the new numeric value");
        assertEquals("[[0||Sale - {0} {1}]]",
                gate.completedTemplate(countdownId, "Sale - {0} {1}", "cache-countdown",
                        "shape-countdown-10d"),
                "completed template remains available for rerendering current time");
        Component refreshed = Component.literal("促销 - 10d 05h");
        assertTrue(gate.updateRendered(countdownId, "Sale - {0} {1}", "cache-countdown",
                        "shape-countdown-10d", "countdown-color", refreshed),
                "current countdown value can replace the old rendered Component");
        assertSame(refreshed, gate.completed(countdownId, "Sale - {0} {1}",
                        "cache-countdown", "shape-countdown-10d", "countdown-color"),
                "the refreshed countdown is displayed");
        System.out.println("BossBarTranslationGateTest passed");
    }

    private static void assertTrue(boolean value, String message) {
        if (!value) {
            throw new AssertionError(message);
        }
    }

    private static void assertFalse(boolean value, String message) {
        if (value) {
            throw new AssertionError(message);
        }
    }

    private static void assertNull(Object value, String message) {
        if (value != null) {
            throw new AssertionError(message + ": expected null, actual=" + value);
        }
    }

    private static void assertSame(Object expected, Object actual, String message) {
        if (expected != actual) {
            throw new AssertionError(message + ": expected same instance");
        }
    }

    private static void assertEquals(Object expected, Object actual, String message) {
        if (!expected.equals(actual)) {
            throw new AssertionError(message + ": expected=" + expected + ", actual=" + actual);
        }
    }
}
