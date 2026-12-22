package top.iencand.translex.client.translate.entity;

import top.iencand.translex.client.translate.TranslatableTextPolicy;

/**
 * Pure JVM regression test for player-name protection.
 */
public final class EntityNameTranslationPolicyTest {

    private EntityNameTranslationPolicyTest() {
    }

    public static void main(String[] args) {
        assertFalse(
                EntityNameTranslationPolicy.shouldTranslate(true),
                "player usernames must not enter the translation pipeline");
        assertTrue(
                EntityNameTranslationPolicy.shouldTranslate(false),
                "ordinary entity names remain translatable");
        assertTrue(
                EntityNameTranslationPolicy.isMeaningfulText("Zombie"),
                "ordinary entity name is meaningful");
        assertTrue(
                EntityNameTranslationPolicy.isMeaningfulText("Summoned Zombie"),
                "compound entity name is meaningful");
        assertFalse(
                EntityNameTranslationPolicy.isMeaningfulText("11d 05h 59m 58s"),
                "countdown text must be filtered");
        assertFalse(
                EntityNameTranslationPolicy.isMeaningfulText("100%"),
                "numeric percentage must be filtered");
        assertFalse(
                EntityNameTranslationPolicy.isMeaningfulText("★ +30"),
                "standalone symbols and values must be filtered");
        assertFalse(
                EntityNameTranslationPolicy.isMeaningfulText("{0}"),
                "placeholder must be filtered");
        assertTrue(TranslatableTextPolicy.hasTranslatableEnglish("✦ 6-Year Hypixel Veteran"),
                "English title with a brand remains translatable");
        assertTrue(TranslatableTextPolicy.hasTranslatableEnglish("2024 Summer Event Level: 100"),
                "event level still needs translation");
        assertFalse(TranslatableTextPolicy.hasTranslatableEnglish("Hypixel"),
                "standalone brand is not a translation request");
        assertFalse(TranslatableTextPolicy.hasTranslatableEnglish("正在连接 Microsoft 账户"),
                "Chinese label with a brand is already translated");
        System.out.println("EntityNameTranslationPolicyTest passed");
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
