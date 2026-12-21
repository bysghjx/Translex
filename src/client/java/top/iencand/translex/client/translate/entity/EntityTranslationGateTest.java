package top.iencand.translex.client.translate.entity;

import net.minecraft.network.chat.Component;

import java.util.UUID;

/**
 * 纯 JVM 实体名称翻译去重与异步旧结果保护测试。
 */
public final class EntityTranslationGateTest {

    private EntityTranslationGateTest() {
    }

    public static void main(String[] args) {
        EntityTranslationGate gate = new EntityTranslationGate();
        UUID id = UUID.randomUUID();

        assertEquals(EntityTranslationGate.Claim.SUBMIT,
                gate.claim(id, "Village Guard", "cache-a", "shape-a"),
                "first name submits");
        assertEquals(EntityTranslationGate.Claim.IN_FLIGHT,
                gate.claim(id, "Village Guard", "cache-a", "shape-a"),
                "same name is in flight");

        Component translated = Component.literal("村庄卫兵");
        assertTrue(gate.complete(
                        id, "Village Guard", "cache-a", "shape-a",
                        "registry-a", "[[0||Village Guard]]", translated),
                "matching request completes");
        assertSame(translated,
                gate.completed(id, "Village Guard", "cache-a", "shape-a", "registry-a"),
                "completed result is available");
        assertEquals(EntityTranslationGate.Claim.SKIP,
                gate.claim(id, "Village Guard", "cache-a", "shape-a"),
                "completed name is skipped");

        UUID dynamicId = UUID.randomUUID();
        String dynamicText = "[Lvl {0}] Megalodon";
        assertEquals(EntityTranslationGate.Claim.SUBMIT,
                gate.claim(dynamicId, dynamicText, "cache-dynamic", "render-99"),
                "first dynamic label submits");
        assertEquals(EntityTranslationGate.Claim.IN_FLIGHT,
                gate.claim(dynamicId, dynamicText, "cache-dynamic", "render-100"),
                "changed number reuses the in-flight template request");
        Component level99 = Component.literal("[等级 99] 巨齿鲨");
        assertTrue(gate.complete(
                        dynamicId, dynamicText, "cache-dynamic", "render-99",
                        "registry-dynamic", "[等级 {0}] 巨齿鲨", level99),
                "dynamic template request completes even after the number changes");
        assertNull(gate.completed(
                        dynamicId, dynamicText, "cache-dynamic", "render-100",
                        "registry-dynamic"),
                "old rendered component is not reused for a new number");
        assertEquals("[等级 {0}] 巨齿鲨",
                gate.completedTemplate(
                        dynamicId, dynamicText, "cache-dynamic", "render-100"),
                "translated template remains reusable for a new number");
        Component level100 = Component.literal("[等级 100] 巨齿鲨");
        assertTrue(gate.updateRendered(
                        dynamicId, dynamicText, "cache-dynamic", "render-100",
                        "registry-dynamic", level100),
                "dynamic label rerenders from the current number");
        assertSame(level100,
                gate.completed(
                        dynamicId, dynamicText, "cache-dynamic", "render-100",
                        "registry-dynamic"),
                "rerendered component is cached for the current number");

        assertEquals(EntityTranslationGate.Claim.SUBMIT,
                gate.claim(id, "Village Chief", "cache-b", "shape-b"),
                "changed name submits");
        assertFalse(gate.complete(
                        id, "Village Guard", "cache-a", "shape-a",
                        "registry-a", "[[0||Village Guard]]", translated),
                "old callback cannot overwrite new name");
        assertTrue(gate.fail(id, "Village Chief", "cache-b", "shape-b"),
                "current name can fail");
        assertEquals(EntityTranslationGate.Claim.SKIP,
                gate.claim(id, "Village Chief", "cache-b", "shape-b"),
                "failed name is not retried every frame");

        gate.storeCompleted(
                id, "Village Chief", "cache-c", "shape-c",
                "registry-c", "[[0||Village Chief]]", translated);
        assertSame(translated,
                gate.completed(id, "Village Chief", "cache-c", "shape-c", "registry-c"),
                "cache-seeded result is available");
        assertEquals("[[0||Village Chief]]",
                gate.completedTemplate(id, "Village Chief", "cache-c", "shape-c"),
                "translated template is retained");

        assertTrue(gate.updateRendered(
                        id, "Village Chief", "cache-c", "shape-c",
                        "registry-d", Component.literal("村长")),
                "same-shape result can be rerendered");
        assertEquals(EntityTranslationGate.Claim.SKIP,
                gate.claim(id, "Village Chief", "cache-c", "shape-c"),
                "rerendered name remains deduplicated");

        gate.clear();
        assertEquals(0, gate.size(), "clear removes tracked entities");
        System.out.println("EntityTranslationGateTest passed");
    }

    private static void assertTrue(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }

    private static void assertFalse(boolean value, String message) {
        if (value) throw new AssertionError(message);
    }

    private static void assertSame(Object expected, Object actual, String message) {
        if (expected != actual) {
            throw new AssertionError(message + ": expected same instance");
        }
    }

    private static void assertNull(Object actual, String message) {
        if (actual != null) {
            throw new AssertionError(message + ": expected null, actual=" + actual);
        }
    }

    private static void assertEquals(Object expected, Object actual, String message) {
        if (!expected.equals(actual)) {
            throw new AssertionError(message + ": expected=" + expected + ", actual=" + actual);
        }
    }
}
