package top.iencand.translex.client.translate.screen;

import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.TextColor;
import top.iencand.translex.client.translate.TranslationService;
import top.iencand.translex.client.translate.model.StyledText;
import top.iencand.translex.client.translate.model.TranslationCacheEntry;
import top.iencand.translex.client.translate.model.TspFormat;

/**
 * Screen 文本翻译门控的纯 JVM 回归测试。
 */
public final class ScreenTextGateTest {

    private ScreenTextGateTest() {
    }

    public static void main(String[] args) {
        testEnglishDetection();
        testDedupAndCompletion();
        testEpochInvalidatesOldCallbacks();
        testExcludedScreens();
        testFeatureSwitchEligibility();
        testHudExtractionScope();
        testItemContentExtractionScope();
        testEditableTextExtractionScope();
        testSensitiveAndNonLabelText();
        testStyledGuiTextRoundTrip();
        System.out.println("ScreenTextGateTest passed");
    }

    private static void testStyledGuiTextRoundTrip() {
        TspFormat format = new TspFormat(tsp.TspEncoder.Policy.HYBRID, true);
        Component first = Component.empty()
                .append(Component.literal("✦ ").setStyle(Style.EMPTY.withColor(TextColor.fromRgb(0xFFFF55))))
                .append(Component.literal("6-Year Checkpoint")
                        .setStyle(Style.EMPTY.withColor(TextColor.fromRgb(0x55FF55))));
        Component second = Component.empty()
                .append(Component.literal("✦ ").setStyle(Style.EMPTY.withColor(TextColor.fromRgb(0xFFFF55))))
                .append(Component.literal("1-Year Checkpoint")
                        .setStyle(Style.EMPTY.withColor(TextColor.fromRgb(0x55FFFF))));
        StyledText firstText = StyledText.ofDynamicTooltip(first);
        StyledText secondText = StyledText.ofDynamicTooltip(second);
        var encoded = format.encode(firstText);
        assertTrue(encoded.template().contains("[["), "styled GUI label uses protected TSP tokens");
        assertEquals(encoded.template(), format.encode(secondText).template(),
                "changing GUI number or color keeps the request template stable");
        String translated = encoded.template().replace("-Year Checkpoint", "年检查点");
        Component restored = TranslationService.restoreCachedStrict(
                new TranslationCacheEntry("HYBRID", translated, null, true),
                secondText, false, true);
        assertTrue(restored != null, "cached TSP GUI text decodes for current styles");
        assertEquals("✦ 1年检查点", restored.getString(),
                "GUI translation restores its current number and text");
    }

    private static void testEnglishDetection() {
        assertTrue(ScreenTextGate.containsEnglish("Settings"), "English text should be translated");
        assertTrue(ScreenTextGate.containsEnglish("价格 Price"), "mixed text should be translated");
        assertFalse(ScreenTextGate.containsEnglish("设置 123"), "Chinese-only text should be skipped");
        assertFalse(ScreenTextGate.containsEnglish("123 %"), "symbol-only text should be skipped");
        assertFalse(ScreenTextGate.containsEnglish("Minecraft服务器"),
                "Chinese label with a brand name should be skipped");
        assertFalse(ScreenTextGate.containsEnglish("© Mojang AB 请勿二次分发！"),
                "already translated copyright line should be skipped");
        assertFalse(ScreenTextGate.containsEnglish(
                        "警告：在线游戏由第三方服务器提供，不由Mojang Studios或Microsoft拥有、运营和监督。"),
                "localized server warning should be skipped");
        assertFalse(ScreenTextGate.containsEnglish("Studios或Microsoft拥有、运营和监督。"),
                "split localized warning fragment should be skipped");
        assertFalse(ScreenTextGate.containsEnglish("Minecraft 26.1.2 （207个模组）"),
                "version line should be skipped");
        assertFalse(ScreenTextGate.containsEnglish("Minecraft Realms"),
                "product name alone should be skipped");
        assertFalse(ScreenTextGate.containsEnglish("o O o"),
                "loading animation should be skipped");
        assertFalse(ScreenTextGate.containsEnglish("gui.loadingMinecraft"),
                "unresolved translation key should be skipped");
        assertTrue(ScreenTextGate.containsEnglish("Mojang Account Settings"),
                "English words around a brand still need translation");
    }

    private static void testDedupAndCompletion() {
        ScreenTextGate gate = new ScreenTextGate();
        long epoch = gate.beginScreen();

        assertEquals(ScreenTextGate.Claim.SUBMIT,
                gate.claim(epoch, "widget-1", "Settings"),
                "first claim should submit");
        assertEquals(ScreenTextGate.Claim.IN_FLIGHT,
                gate.claim(epoch, "widget-1", "Settings"),
                "duplicate pending claim should be in flight");
        assertTrue(gate.complete(epoch, "widget-1", "Settings"),
                "current request should complete");
        assertEquals(ScreenTextGate.Claim.SKIP,
                gate.claim(epoch, "widget-1", "Settings"),
                "completed request should not submit again");

        assertEquals(ScreenTextGate.Claim.SUBMIT,
                gate.claim(epoch, "widget-1", "New Settings"),
                "changed widget text should submit");
        assertTrue(gate.fail(epoch, "widget-1", "New Settings"),
                "failed request should be recorded");
        assertEquals(ScreenTextGate.Claim.SKIP,
                gate.claim(epoch, "widget-1", "New Settings"),
                "failed request should not retry every scan");
    }

    private static void testEpochInvalidatesOldCallbacks() {
        ScreenTextGate gate = new ScreenTextGate();
        long oldEpoch = gate.beginScreen();
        assertEquals(ScreenTextGate.Claim.SUBMIT,
                gate.claim(oldEpoch, "widget-1", "Play"),
                "old request should submit");

        long newEpoch = gate.beginScreen();
        assertFalse(gate.isCurrent(oldEpoch), "old epoch should be stale");
        assertFalse(gate.complete(oldEpoch, "widget-1", "Play"),
                "old callback must be discarded");
        assertEquals(ScreenTextGate.Claim.SUBMIT,
                gate.claim(newEpoch, "widget-1", "Play"),
                "new screen may submit the same visible text");

        gate.closeScreen(newEpoch);
        assertFalse(gate.isCurrent(newEpoch), "closed screen should be stale");
        assertFalse(gate.complete(newEpoch, "widget-1", "Play"),
                "closed screen callback must be discarded");
    }

    private static void testExcludedScreens() {
        assertTrue(ScreenTextGate.isExcludedScreenClass(
                "top.iencand.translex.client.screen.ConfigScreen"),
                "Translex config screen should be excluded");
        assertTrue(ScreenTextGate.isExcludedScreenClass(
                "top.iencand.translex.client.screen.ConfigScreenController$View"),
                "Translex screen package should be excluded");
        assertFalse(ScreenTextGate.isExcludedScreenClass(
                "net.minecraft.client.gui.screens.OptionsScreen"),
                "Minecraft options screen should be eligible");
        assertTrue(ScreenTextGate.isExcludedScreenClass(
                "net.minecraft.client.gui.screens.ChatScreen"),
                "chat input screen must not enter the Screen translation pipeline");
        assertTrue(ScreenTextGate.isExcludedScreenClass(
                "net.minecraft.client.gui.screens.InBedChatScreen"),
                "in-bed chat screen must not enter the Screen translation pipeline");
        assertTrue(ScreenTextGate.isExcludedScreenClass(
                "de.hysky.skyblocker.skyblock.searchoverlay.OverlayScreen"),
                "Skyblocker search input, suggestions and history must keep original query text");
        assertFalse(ScreenTextGate.isExcludedScreenClass(
                "de.hysky.skyblocker.config.HudConfigScreen"),
                "other Skyblocker screens remain eligible");
    }

    private static void testFeatureSwitchEligibility() {
        assertFalse(ScreenTextGate.isEligible(false,
                        "net.minecraft.client.gui.screens.OptionsScreen"),
                "disabled feature must reject otherwise eligible screens");
        assertFalse(ScreenTextGate.isEligible(true,
                        "top.iencand.translex.client.screen.ConfigScreen"),
                "Translex screens must stay excluded when the feature is enabled");
        assertTrue(ScreenTextGate.isEligible(true,
                        "net.minecraft.client.gui.screens.OptionsScreen"),
                "enabled feature should accept ordinary screens");
        assertFalse(ScreenTextGate.isEligible(true,
                        "net.minecraft.client.gui.screens.ChatScreen"),
                "enabled feature must reject chat screen");
        assertFalse(ScreenTextGate.isEligible(true,
                        "de.hysky.skyblocker.skyblock.searchoverlay.OverlayScreen"),
                "enabled feature must reject Skyblocker AH/BZ search screen");
    }

    private static void testHudExtractionScope() {
        assertFalse(ScreenTextGate.isHudExtracting(), "HUD scope starts clear");
        ScreenTextGate.beginHudExtraction();
        ScreenTextGate.beginHudExtraction();
        assertTrue(ScreenTextGate.isHudExtracting(), "nested HUD extraction is active");
        ScreenTextGate.endHudExtraction();
        assertTrue(ScreenTextGate.isHudExtracting(), "inner exit must keep outer HUD scope");
        ScreenTextGate.endHudExtraction();
        assertFalse(ScreenTextGate.isHudExtracting(), "HUD extraction must be cleared");
    }

    private static void testItemContentExtractionScope() {
        assertFalse(ScreenTextGate.isItemContentExtracting(), "item content scope starts clear");
        ScreenTextGate.beginItemContentExtraction();
        ScreenTextGate.beginItemContentExtraction();
        assertTrue(ScreenTextGate.isItemContentExtracting(), "nested item content extraction is active");
        ScreenTextGate.endItemContentExtraction();
        assertTrue(ScreenTextGate.isItemContentExtracting(), "inner exit keeps outer item scope");
        ScreenTextGate.endItemContentExtraction();
        assertFalse(ScreenTextGate.isItemContentExtracting(), "item content scope must be cleared");
    }

    private static void testEditableTextExtractionScope() {
        assertFalse(ScreenTextGate.isEditableTextExtracting(), "input scope starts clear");
        ScreenTextGate.runEditableTextExtraction(() -> {
            assertTrue(ScreenTextGate.isEditableTextExtracting(), "input render is protected");
            ScreenTextGate.runEditableTextExtraction(() ->
                    assertTrue(ScreenTextGate.isEditableTextExtracting(), "nested input is protected"));
            assertTrue(ScreenTextGate.isEditableTextExtracting(), "inner exit keeps outer scope");
            try {
                ScreenTextGate.runEditableTextExtraction(() -> {
                    throw new IllegalStateException("render failure");
                });
                throw new AssertionError("render failure should propagate");
            } catch (IllegalStateException expected) {
                assertTrue(ScreenTextGate.isEditableTextExtracting(), "failure restores outer scope");
            }
        });
        assertFalse(ScreenTextGate.isEditableTextExtracting(), "following GUI labels are eligible");
        try {
            ScreenTextGate.runEditableTextExtraction(() -> {
                throw new IllegalStateException("render failure");
            });
            throw new AssertionError("render failure should propagate");
        } catch (IllegalStateException expected) {
            assertFalse(ScreenTextGate.isEditableTextExtracting(), "failure must clear input scope");
        }
    }

    private static void testSensitiveAndNonLabelText() {
        assertFalse(ScreenTextGate.containsEnglish("http://127.0.0.1:25587/?token=example"),
                "WebUI access URL must not be translated");
        assertFalse(ScreenTextGate.containsEnglish("API token=example"),
                "access token must not be translated");
        assertFalse(ScreenTextGate.containsEnglish("/translex reload"),
                "chat commands are not Screen labels");
        assertFalse(ScreenTextGate.containsEnglish("§aEstimated Item Value:"),
                "SkyHanni item-value overlay is not an ordinary GUI label");
        assertFalse(ScreenTextGate.containsEnglish("§7Base item: §dBonzo's Mask §6(4M)"),
                "inline-colored item-value lines keep their original formatting");
        assertFalse(ScreenTextGate.containsEnglish("Preparing [TL_WAIT_TL_SCREEN_BATCH]"),
                "internal progress messages must not recurse into Screen translation");
    }

    private static void assertEquals(Object expected, Object actual, String message) {
        if (!expected.equals(actual)) {
            throw new AssertionError(message + ": expected " + expected + ", got " + actual);
        }
    }

    private static void assertTrue(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }

    private static void assertFalse(boolean value, String message) {
        if (value) throw new AssertionError(message);
    }
}
