package top.iencand.translex.client.translate.pipeline;

import net.minecraft.network.chat.Component;
import top.iencand.translex.client.translate.TranslationService;
import top.iencand.translex.client.translate.model.StyledText;
import top.iencand.translex.client.translate.model.TranslationCacheEntry;
import top.iencand.translex.client.translate.model.TranslationFormat;
import top.iencand.translex.client.translate.model.TranslationFormatRegistry;

import java.util.List;

/**
 * Pure JVM regression coverage for partial Ravengard tooltip cache results.
 */
public final class RavengardTooltipPipelineTest {

    private RavengardTooltipPipelineTest() {
    }

    public static void main(String[] args) {
        List<Component> lines = List.of(
                Component.literal("Rusty Sword"),
                Component.literal("+250 Damage"),
                Component.literal("+1.7 Attack Speed"),
                Component.literal("mKNIGHT"));

        List<String> partial = List.of("", "cached-damage", "", "");
        assertFalse(
                RavengardTooltipPipeline.hasAllEntries(lines, partial),
                "one missing translatable line keeps the cache partial");

        List<String> complete = List.of("cached-name", "cached-damage", "cached-speed", "");
        assertTrue(
                RavengardTooltipPipeline.hasAllEntries(lines, complete),
                "all translatable lines make the cache complete");

        List<Component> metadataOnly = List.of(
                Component.literal("Rusty Sword"),
                Component.literal("mKNIGHT"));
        assertTrue(
                RavengardTooltipPipeline.hasAllEntries(
                        metadataOnly, List.of("cached-name", "")),
                "non-player-facing metadata does not block completion");
        assertFalse(
                RavengardTooltipPipeline.hasAllEntries(
                        lines, List.of("", "cached-damage", "cached-speed", "")),
                "the item name is now part of the translated tooltip");
        testNumericRunRestoration();

        System.out.println("RavengardTooltipPipelineTest passed");
    }

    private static void testNumericRunRestoration() {
        Component original = Component.literal("+28 Damage");
        StyledText dynamic = StyledText.ofDynamicTooltip(original);
        TranslationFormat format = TranslationFormatRegistry.forId("HYBRID", true);
        TranslationFormat.Encoded encoded = format.encode(dynamic);
        TranslationCacheEntry entry = new TranslationCacheEntry(
                format.id(), encoded.template(), null, true);
        Component restored = TranslationService.restoreCachedStrict(
                entry, dynamic, false, true);
        assertEquals("+28 Damage", restored.getString(),
                "dynamic numeric placeholder is restored during tooltip rendering");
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

    private static void assertEquals(String expected, String actual, String message) {
        if (!expected.equals(actual)) {
            throw new AssertionError(message + ": expected=" + expected + ", actual=" + actual);
        }
    }
}
