package top.iencand.translex.client.translate.model;

import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import tsp.RecoveryStats;
import tsp.TspEncoder;
import tsp.TspParser;
import tsp.TspToken;

import java.util.List;
import java.util.Objects;

/** Strict cache acceptance must be stronger than legacy display recovery. */
public final class TspIntegrityTest {
    public static void main(String[] args) {
        for (TspEncoder.Policy policy : List.of(TspEncoder.Policy.FULL, TspEncoder.Policy.HYBRID)) {
            for (boolean checksum : List.of(false, true)) testStrictStructure(policy, checksum);
            testChecksumRepair(policy);
            testNumbersAndFallback(policy);
        }
        System.out.println("TspIntegrityTest passed");
    }

    private static StyledText repeated() {
        return StyledText.of(Component.empty().append(colored("Echo", 0xFF5555))
                .append(Component.literal(" / ")).append(colored("Echo", 0xFF5555)));
    }

    private static Component colored(String text, int color) {
        return Component.literal(text).setStyle(Style.EMPTY.withColor(color));
    }

    private static void testStrictStructure(TspEncoder.Policy policy, boolean checksum) {
        TspFormat format = new TspFormat(policy, checksum);
        StyledText original = repeated();
        var encoded = format.encode(original);
        List<TspToken> tokens = new TspParser().parse(encoded.template()).tokens();
        equal(2, tokens.size(), "source has two legitimate identical tokens");
        String translated = encoded.template().replace("Echo", "回声");
        check(format.decodeStrict(translated, original, false, null, null) != null, "legitimate repetitions accepted");
        reject(format, "回声 / 回声", original, "all tokens disappeared " + policy + checksum);
        reject(format, tokens.getFirst().toWire(), original, "one of two identical tokens missing");
        reject(format, translated + tokens.getFirst().toWire(), original, "extra token rejected by strict decode");
        reject(format, translated + " [[broken", original, "malformed syntax cannot enter cache");
        reject(format, "", original, "empty response rejected");
        if (checksum) {
            String withoutHashes = translated.replaceAll(":([0-9a-f]{4})(?=\\|\\|)", "");
            reject(format, withoutHashes, original, "required checksum missing");
            reject(format, translated.replaceAll(":([0-9a-f]{4})(?=\\|\\|)", ":zzzz"), original,
                    "malformed checksum cannot silently disable validation");
            check(format.decode(withoutHashes, original, false, null) != null, "legacy display still supports v1.0");
        } else {
            reject(format, translated.replace("[[0||", "[[99||"), original, "unknown style IDs rejected without checksum");
        }
        // Compatible display still keeps duplicate prose while removing unproven extra styling.
        check(format.decode(translated + tokens.getFirst().toWire(), original, false, null) != null,
                "legacy duplicate display behavior retained");
    }

    private static void testChecksumRepair(TspEncoder.Policy policy) {
        TspFormat format = new TspFormat(policy, true);
        StyledText original = repeated();
        var encoded = format.encode(original);
        String translated = encoded.template().replace("Echo", "回声");
        RecoveryStats repaired = new RecoveryStats();
        Component restored = format.decodeStrict(translated.replace("[[0:", "[[99:"), original, false, null, repaired);
        check(restored != null, "repeated same-color hash remains uniquely repairable");
        equal("回声 / 回声", restored.getString(), "repaired repetitions preserved");
        equal(2L, repaired.tokenRepaired(), "both ID corrections counted");
        equal(0L, repaired.tokenMissing(), "repaired IDs count towards coverage");
        reject(format, translated + translated.replace("[[0:", "[[99:"), original,
                "repair cannot bypass duplicate counting");
        String hash = new TspParser().parse(encoded.template()).tokens().getFirst().checksum();
        check(format.decodeStrict(translated.replace(":" + hash, ":" + hash.toUpperCase(java.util.Locale.ROOT)),
                original, false, null, null) != null, "hex checksums are case-insensitive");

        StyledText differentColors = StyledText.of(Component.empty().append(colored("Echo", 0xFF5555))
                .append(Component.literal(" / ")).append(colored("Echo", 0x55FFFF)));
        String ambiguous = format.encode(differentColors).template().replace("Echo", "回声")
                .replace("[[0:", "[[99:").replace("[[1:", "[[99:");
        reject(format, ambiguous, differentColors, "same hash with different colors is genuinely ambiguous");
    }

    private static void testNumbersAndFallback(TspEncoder.Policy policy) {
        TspFormat format = new TspFormat(policy, true);
        StyledText plain = StyledText.ofBossBar(Component.literal("Health 123 / 456"));
        reject(format, "血量", plain, "plain numeric placeholders must not disappear");
        reject(format, "血量 {0} {0} / {1}", plain, "numeric placeholders must not duplicate");
        reject(format, "血量 {0} / {2}", plain, "unknown numeric placeholder rejected");
        equal("456 / 123 血量", format.decodeStrict("{1} / {0} 血量", plain, false, null, null).getString(),
                "numbers may move with translated text");
        StyledText allPlain = StyledText.of(Component.literal("Hello"));
        reject(format, "", allPlain, "empty response rejected even for unprotected text");
        reject(format, " \n ", allPlain, "blank response rejected even for unprotected text");
        reject(format, null, allPlain, "null response rejected even for unprotected text");
        equal("你好", format.decodeStrict("你好", allPlain, false, null, null).getString(),
                "plain input requires no invented style tokens");
        reject(format, "[[99:abcd||你好]]", allPlain, "invented tokens rejected for plain source");

        StyledText health = StyledText.ofBossBar(colored("Health 123", 0xFF5555));
        String broken = format.encode(health).template().replace("Health", "血量")
                .replaceAll(":([0-9a-f]{4})(?=\\|\\|)", ":deadbeef");
        Component fallback = format.decode(broken, health, false, null);
        check(fallback != null && fallback.getString().contains("123"), "display fallback restores current health");
        check(!fallback.getString().contains("{0}"), "display fallback never leaks numeric markers");
    }

    private static void reject(TspFormat format, String response, StyledText original, String message) {
        RecoveryStats stats = new RecoveryStats();
        check(format.decodeStrict(response, original, false, null, stats) == null, message);
        equal(1L, stats.failedParses(), "rejected decode counted once: " + message);
    }

    private static void check(boolean value, String message) { if (!value) throw new AssertionError(message); }
    private static void equal(Object expected, Object actual, String message) {
        if (!Objects.equals(expected, actual)) throw new AssertionError(message + ": expected=" + expected + ", actual=" + actual);
    }
}
