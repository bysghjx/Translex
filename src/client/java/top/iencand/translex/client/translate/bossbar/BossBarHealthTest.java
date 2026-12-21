package top.iencand.translex.client.translate.bossbar;

import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import top.iencand.translex.client.translate.model.StyledText;
import top.iencand.translex.client.translate.model.TspFormat;
import tsp.TspEncoder;
import tsp.TspParser;
import tsp.TspRecovery;
import tsp.TspText;
import tsp.TspToken;

import java.util.List;
import java.util.Objects;

/** Regressions based on the user's cached Reindrake/Littlefoot BossBar titles. */
public final class BossBarHealthTest {
    public static void main(String[] args) {
        testCachedTitle();
        testBracketRoundTrips();
        testHealthNumbers();
        testStyledHealthRoundTrip();
        System.out.println("BossBarHealthTest passed");
    }

    private static void testCachedTitle() {
        String cached = "[[[0:521c||等级1{0}]]] [[1:6edc||\uE079]][[2:9892||\uE080]]"
                + "[[3:7be5||\uE077 ]][[4:e387||Reindrake]] [[4:cd80||{1}]]"
                + "[[1:8a5e||/]][[5:f5e1||{2}]][[4:cc13||❤]]";
        var parsed = new TspParser(TspRecovery.Level.V1).parse(cached);
        equal(9, parsed.tokens().size(), "all nine cached title tokens must survive the outer bracket");
        check(!parsed.hasErrors(), "a literal bracket before a valid token is not malformed TSP");
        equal("[等级1{0}] \uE079\uE080\uE077 Reindrake {1}/{2}❤", text(parsed), "outer brackets preserved");
    }

    private static void testBracketRoundTrips() {
        for (TspRecovery.Level recovery : TspRecovery.Level.values()) {
            for (String prefix : List.of("[", "[[", "[[[", "[Lvl ", "")) {
                TspToken token = new TspToken(0, "Reindrake", "abcd");
                var parsed = new TspParser(recovery).parse(prefix + token.toWire() + "]");
                equal(List.of(token), parsed.tokens(), "literal bracket prefix " + prefix);
                equal(prefix + "Reindrake]", text(parsed), "literal brackets round trip");
            }
        }
        var nested = new TspParser(TspRecovery.Level.V1).parse("[[0||outer [[1||inner]] tail]]");
        check(nested.hasErrors(), "actual nested tokens still require recovery");
    }

    private static void testHealthNumbers() {
        StyledText text = StyledText.ofBossBar(Component.literal("[Lv100] Reindrake 1,234,567/2,000,000❤"));
        equal(List.of("100", "1,234,567", "2,000,000"), text.numericValues(), "complete level and health values");
        equal("[Lv{0}] Reindrake {1}/{2}❤", text.protectedDocument().plainText(), "level and health normalized");
        StyledText changed = StyledText.ofBossBar(Component.literal("[Lv99] Reindrake 999/2,000,000❤"));
        equal(text.protectedDocument().plainText(), changed.protectedDocument().plainText(),
                "digit count changes keep the same request template");
        StyledText identifier = StyledText.ofBossBar(Component.literal("Player123 R2D2 prtl2 abc100"));
        equal(List.of(), identifier.numericValues(), "numeric suffixes of names must not be partially protected");
    }

    private static void testStyledHealthRoundTrip() {
        for (TspEncoder.Policy policy : List.of(TspEncoder.Policy.FULL, TspEncoder.Policy.HYBRID)) {
            for (boolean checksum : List.of(false, true)) {
                var format = new TspFormat(policy, checksum);
                StyledText first = StyledText.ofBossBar(title("100", "1,234,567", 0xFF5555));
                StyledText current = StyledText.ofBossBar(title("99", "999", 0x55FF55));
                var encoded = format.encode(first);
                equal(encoded.template(), format.encode(current).template(), "health and level changes keep identity");
                String translated = encoded.template().replace("Reindrake", "驯鹿龙");
                Component decoded = format.decodeStrict(translated, current, false, null, null);
                check(decoded != null, "valid health title must decode without fallback " + policy + checksum);
                equal("[Lv99] \uE079\uE080\uE077 驯鹿龙 999/2,000,000❤", decoded.getString(), "current health restored");
                String dropped = translated.replaceFirst("\\[\\[0(?::[0-9a-f]+)?\\|\\|.*?]]", "");
                if (checksum) {
                    var stats = new tsp.RecoveryStats("missing-level-token");
                    check(format.decodeStrict(dropped, current, false, null, stats) == null,
                            "a genuinely missing level token must still be rejected");
                    equal(1L, stats.failedParses(), "missing-only fallback counts as a failed decode");
                    equal(0L, stats.perfectParses(), "missing-only fallback is not a perfect decode");
                }
            }
        }
    }

    private static Component title(String level, String health, int healthColor) {
        return Component.literal("[")
                .append(Component.literal("Lv" + level).setStyle(Style.EMPTY.withColor(0xFFAA00)))
                .append(Component.literal("] "))
                .append(Component.literal("\uE079").setStyle(Style.EMPTY.withColor(0xFFFFFF)))
                .append(Component.literal("\uE080").setStyle(Style.EMPTY.withColor(0xFFFF55)))
                .append(Component.literal("\uE077 ").setStyle(Style.EMPTY.withColor(0x55FFFF)))
                .append(Component.literal("Reindrake").setStyle(Style.EMPTY.withColor(0xAA00AA)))
                .append(Component.literal(" "))
                .append(Component.literal(health).setStyle(Style.EMPTY.withColor(healthColor)))
                .append(Component.literal("/").setStyle(Style.EMPTY.withColor(0xFFFFFF)))
                .append(Component.literal("2,000,000").setStyle(Style.EMPTY.withColor(0xAAAAAA)))
                .append(Component.literal("❤").setStyle(Style.EMPTY.withColor(0xAA00AA)));
    }

    private static String text(TspParser.ParseResult parsed) {
        StringBuilder result = new StringBuilder();
        for (var element : parsed.elements()) {
            if (element instanceof TspToken token) result.append(token.text());
            else if (element instanceof TspText plain) result.append(plain.text());
        }
        return result.toString();
    }

    private static void check(boolean value, String message) { if (!value) throw new AssertionError(message); }
    private static void equal(Object expected, Object actual, String message) {
        if (!Objects.equals(expected, actual)) throw new AssertionError(message + ": expected=" + expected + ", actual=" + actual);
    }
}
