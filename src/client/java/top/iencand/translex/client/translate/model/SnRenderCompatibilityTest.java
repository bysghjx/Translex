package top.iencand.translex.client.translate.model;

import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.TextColor;
import tsp.StyledSegment;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Compares the new SN path with a frozen copy of the previous renderer. */
public final class SnRenderCompatibilityTest {
    public static void main(String[] args) {
        Style inherited = Style.EMPTY.withColor(TextColor.fromRgb(0x55AAFF))
                .withBold(true).withItalic(true).withUnderlined(true)
                .withStrikethrough(true).withObfuscated(true);
        Component raw = Component.empty()
                .append(Component.literal("Damage: ").setStyle(inherited))
                .append(Component.literal("250").setStyle(Style.EMPTY.withColor(TextColor.fromRgb(0xFF5555))))
                .append(Component.literal(" points\n  left").setStyle(inherited));
        StyledText source = StyledText.ofBossBar(raw);

        String translated = source.snTemplate().replace("Damage", "伤害").replace("points", "点") + " {77}";
        compareOldAndCurrent(source, translated, false, "numbers, leftover marker cleanup, and full style attributes");
        compareOldAndCurrent(source, source.snTemplate().replace("Damage", "伤害").replace("points", "点"),
                true, "paragraph newline and whitespace normalization");

        StyledText separated = StyledText.of(Component.empty()
                .append(Component.literal("Alpha").setStyle(inherited))
                .append(Component.literal(" and "))
                .append(Component.literal("Beta").setStyle(Style.EMPTY.withColor(TextColor.fromRgb(0xFFFF55)))));
        compareOldAndCurrent(separated, separated.snTemplate().replace("Alpha", "甲").replace("Beta", "乙"),
                false, "tag positions retain their original Minecraft Style values");

        compareReapply("<s1>middle</s1>", sparseStyles(), "unknown ID uses nearest style; equal-distance tie follows map iteration order");
        compareReapply("bare <s0>styled</s0> <sbroken> malformed </s2> tail",
                sparseStyles(), "bare, recognized, and malformed tags mix as before");
        compareReapply("before<s0></s0>after", sparseStyles(), "empty style tag is retained without visible text");
        compareReapply("plain text only", sparseStyles(), "no-tag text remains bare");
        compareReapply("", sparseStyles(), "empty input renders empty");
        compareReapply(null, sparseStyles(), "null input renders empty");

        StyledText ravengard = StyledText.ofRavengard(Component.literal("Cooldown 12s"));
        compareOldAndCurrent(ravengard, "冷却 {0}", false,
                "Ravengard plain SN render with dynamic numeric marker matches legacy behavior");
        Component gray = ravengard.renderTsp(List.of(new StyledSegment("冷却", tsp.Style.EMPTY)), false);
        check(Style.EMPTY.withColor(TextColor.fromRgb(0xAAAAAA)).equals(styleAt(gray, 0)),
                "Ravengard's existing gray default remains in the rendering adapter");
        StyledText ravengardStyled = StyledText.ofRavengard(
                Component.literal("Cooldown 12s").setStyle(Style.EMPTY.withColor(TextColor.fromRgb(0xAAAAAA))));
        compareOldAndCurrent(ravengardStyled, "冷却 {0}", false,
                "Ravengard explicitly styled SN render matches its legacy behavior");
        for (String literal : List.of("Slot {0}: 24", "Level {1} 20", "Price <s0>Gold</s0>",
                "Damage [[1||Value]]", "Keep {0} {2} and 30%")) {
            for (var styled : List.of(StyledText.of(Component.literal(literal)), StyledText.ofBossBar(Component.literal(literal)))) {
                for (var format : List.<TranslationFormat>of(new SnFormat(), new TspFormat(),
                        new TspFormat(tsp.TspEncoder.Policy.HYBRID, true))) {
                    var encoded = format.encode(styled);
                    var rendered = format.decodeStrict(encoded.template(), styled, false, encoded.registryHash(), null);
                    check(rendered != null && literal.equals(rendered.getString()), format.id() + " literal " + literal);
                }
            }
        }
        System.out.println("SnRenderCompatibilityTest passed");
    }

    private static Map<Integer, Style> sparseStyles() {
        Map<Integer, Style> styles = new LinkedHashMap<>();
        styles.put(2, Style.EMPTY.withColor(TextColor.fromRgb(0xFF5555)));
        styles.put(0, Style.EMPTY.withColor(TextColor.fromRgb(0x55FF55)));
        return styles;
    }

    private static void compareReapply(String template, Map<Integer, Style> styleMap, String message) {
        Component expected = frozenLegacyReapply(template, styleMap);
        Component actual = StyleCodec.reapply(template, styleMap);
        equal(styles(expected), styles(actual), message);
    }

    private static void compareOldAndCurrent(StyledText source, String template, boolean paragraph, String message) {
        Component expected = frozenLegacyRender(source, template, paragraph);
        Component actual = source.renderSn(template, paragraph);
        equal(styles(expected), styles(actual), message);
    }

    /** Frozen pre-extraction behavior from StyledText.renderSn + StyleCodec.reapplyInternal. */
    private static Component frozenLegacyRender(StyledText source, String template, boolean paragraph) {
        String filled = template;
        List<String> values = source.numericValues();
        for (int i = 0; i < values.size(); i++) {
            filled = filled.replace("{" + i + "}", values.get(i));
        }
        filled = filled.replaceAll("\\{\\d+\\}", "");
        if (paragraph) filled = filled.replace("\n", " ").replaceAll("\\s{2,}", " ");
        return frozenLegacyReapply(filled, source.extractionResult().styleMap());
    }

    private static Component frozenLegacyReapply(String translated, Map<Integer, Style> styleMap) {
        if (translated == null || translated.isEmpty()) return Component.empty();
        MutableComponent result = Component.empty();
        java.util.regex.Matcher matcher = java.util.regex.Pattern
                .compile("<s(\\d+)>(.*?)</s\\1>", java.util.regex.Pattern.DOTALL)
                .matcher(translated);
        int lastEnd = 0;
        while (matcher.find()) {
            if (matcher.start() > lastEnd) {
                result.append(Component.literal(translated.substring(lastEnd, matcher.start())));
            }
            int id = Integer.parseInt(matcher.group(1));
            Style style = styleMap.getOrDefault(id, Style.EMPTY);
            if (style == Style.EMPTY && !styleMap.isEmpty()) {
                int nearestId = -1;
                int bestDistance = Integer.MAX_VALUE;
                for (int validId : styleMap.keySet()) {
                    int distance = Math.abs(validId - id);
                    if (distance < bestDistance) {
                        bestDistance = distance;
                        nearestId = validId;
                    }
                }
                if (nearestId >= 0) style = styleMap.get(nearestId);
            }
            result.append(Component.literal(matcher.group(2)).setStyle(style));
            lastEnd = matcher.end();
        }
        if (lastEnd < translated.length()) {
            result.append(Component.literal(translated.substring(lastEnd)));
        }
        return result;
    }

    private static List<String> styles(Component component) {
        List<String> result = new ArrayList<>();
        component.visit((style, text) -> {
            for (int offset = 0; offset < text.length();) {
                int codePoint = text.codePointAt(offset);
                result.add(codePoint + "|" + style);
                offset += Character.charCount(codePoint);
            }
            return java.util.Optional.empty();
        }, Style.EMPTY);
        return result;
    }

    private static Style styleAt(Component component, int target) {
        int[] offset = {0};
        Style[] found = {Style.EMPTY};
        component.visit((style, text) -> {
            int length = text.codePointCount(0, text.length());
            if (target >= offset[0] && target < offset[0] + length) found[0] = style;
            offset[0] += length;
            return java.util.Optional.empty();
        }, Style.EMPTY);
        return found[0];
    }

    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }

    private static void equal(Object expected, Object actual, String message) {
        if (!Objects.equals(expected, actual)) {
            throw new AssertionError(message + ": expected=" + expected + ", actual=" + actual);
        }
    }
}
