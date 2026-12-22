package top.iencand.translex.client.config;

/**
 * 延迟配置重载的翻译活动计数回归测试。
 *
 * <p>不触发真实文件重载，只验证嵌套活动的开始/结束不会提前归零。
 * 真实 reload 是否延迟由 ModConfig 的同一把锁保护。</p>
 */
public final class TranslationActivityTest {

    private TranslationActivityTest() {
    }

    public static void main(String[] args) {
        assertFalse(ModConfig.hasActiveTranslationActivities(), "starts idle");

        ModConfig.beginTranslationActivity();
        assertTrue(ModConfig.hasActiveTranslationActivities(), "first activity is visible");

        ModConfig.beginTranslationActivity();
        assertTrue(ModConfig.hasActiveTranslationActivities(), "nested activity stays busy");

        ModConfig.endTranslationActivity();
        assertTrue(ModConfig.hasActiveTranslationActivities(), "one activity remains");

        ModConfig.endTranslationActivity();
        assertFalse(ModConfig.hasActiveTranslationActivities(), "all activities finish");

        // 防御性检查：多余 end 不会把状态弄成负数或重新标记忙碌。
        ModConfig.endTranslationActivity();
        assertFalse(ModConfig.hasActiveTranslationActivities(), "extra end is harmless");

        System.out.println("TranslationActivity tests: passed=5 failed=0");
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
}
