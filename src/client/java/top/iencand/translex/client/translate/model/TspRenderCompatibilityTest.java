package top.iencand.translex.client.translate.model;

import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import tsp.RecoveryStats;
import tsp.TspEncoder;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** Render expectations captured against the pre-extraction adapter. */
public final class TspRenderCompatibilityTest {
    public static void main(String[] args) {
        for (var policy : TspEncoder.Policy.values()) {
            for (boolean checksum : List.of(false, true)) {
                TspFormat format = new TspFormat(policy, checksum);
                StyledText source = source(120);
                var encoded = format.encode(source);
                String translated = encoded.template().replace("Damage", "伤害").replace("points", "点").replace("left", "剩余");
                RecoveryStats stats = new RecoveryStats();
                Component result = format.decodeStrict(translated, source(375), false, encoded.registryHash(), stats);
                equal("伤害: 375 点\n  剩余", result.getString(), "current numbers and whitespace");
                equal(colors(Component.empty().append(colored("伤害: ", 0xAAAAAA))
                        .append(colored("375", 0xFF5555)).append(colored(" 点\n  剩余", 0xAAAAAA))),
                        colors(result), "per-character colors retained");
                equal(1L, stats.parseCount(), "success counted once");
                equal("伤害: 375 点 剩余", format.decodeStrict(translated, source(375), true, null, null).getString(),
                        "paragraph normalization");

                StyledText ravengard = StyledText.ofRavengard(Component.literal("Cooldown 12s"));
                var rav = format.encode(ravengard);
                Component restored = format.decodeStrict(rav.template().replace("Cooldown", "冷却"), ravengard, false, null, null);
                equal(colors(colored("冷却 12s", 0xAAAAAA)), colors(restored), "Ravengard default gray");

                RecoveryStats mismatch = new RecoveryStats();
                equal(null, format.decodeStrict(translated, source, false, "wrong registry", mismatch), "strict registry miss");
                equal(null, format.decode(translated, source, false, "wrong registry", mismatch), "compatible registry miss");
                equal(0L, mismatch.parseCount(), "registry miss never reaches decoder statistics");
            }
            testFallback(policy);
        }
        System.out.println("TspRenderCompatibilityTest passed (colors, numbers, paragraphs, defaults, fallback, metrics)");
    }

    private static void testFallback(TspEncoder.Policy policy) {
        TspFormat format = new TspFormat(policy, true);
        StyledText source = StyledText.ofBossBar(colored("Health 123", 0xFF5555));
        String broken = format.encode(source).template().replace("Health", "血量")
                .replaceAll(":([0-9a-f]{4})(?=\\|\\|)", ":deadbeef");
        RecoveryStats strict = new RecoveryStats();
        equal(null, format.decodeStrict(broken, source, false, null, strict), "strict malformed checksum rejected");
        equal(1L, strict.parseCount(), "strict failure counted once");
        equal(1L, strict.failedParses(), "strict failure classified");
        RecoveryStats compatible = new RecoveryStats();
        Component fallback = format.decode(broken, source, false, null, compatible);
        equal("血量 123 (原文: Health 123)", fallback.getString(), "compatible fallback text");
        equal(colors(Component.empty().append(colored("血量 123", 0xFF5555)).append(Component.literal(" "))
                .append(colored("(原文: Health 123)", 0xAAAAAA))), colors(fallback), "fallback colors");
        equal(1L, compatible.parseCount(), "compatible failure counted once");
        equal(1L, compatible.failedParses(), "compatible fallback classified");
        equal(colors(fallback), colors(format.decode(broken, source, true, null)),
                "paragraph fallback retains the body color and gray annotation");

        StyledText multiLine = StyledText.ofBossBar(colored("Health 123\n  left {0}", 0xFF5555));
        String brokenParagraph = format.encode(multiLine).template().replace("Health", "血量").replace("left", "剩余")
                .replaceAll(":([0-9a-f]{4})(?=\\|\\|)", ":deadbeef");
        Component paragraph = format.decode(brokenParagraph, multiLine, true, null);
        equal(colors(Component.empty().append(colored("血量 123 剩余 {0}", 0xFF5555))
                        .append(Component.literal(" ")).append(colored("(原文: Health 123 left {0})", 0xAAAAAA))),
                colors(paragraph), "paragraph fallback normalizes lines and preserves the original literal placeholder");
    }

    private static StyledText source(int value) {
        return StyledText.ofDynamicTooltip(Component.empty().append(colored("Damage: ", 0xAAAAAA))
                .append(colored(Integer.toString(value), 0xFF5555)).append(colored(" points\n  left", 0xAAAAAA)));
    }

    private static Component colored(String text, int rgb) {
        return Component.literal(text).setStyle(Style.EMPTY.withColor(rgb));
    }

    private static List<String> colors(Component component) {
        List<String> result = new ArrayList<>();
        component.visit((style, text) -> {
            String color = style.getColor() == null ? "default" : Integer.toHexString(style.getColor().getValue());
            text.codePoints().forEach(code -> result.add(code + ":" + color));
            return Optional.empty();
        }, Style.EMPTY);
        return result;
    }

    private static void equal(Object expected, Object actual, String message) {
        if (!Objects.equals(expected, actual)) throw new AssertionError(message + ": expected=" + expected + ", actual=" + actual);
    }
}
