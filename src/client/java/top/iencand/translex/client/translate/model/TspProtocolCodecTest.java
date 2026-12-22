package top.iencand.translex.client.translate.model;

import java.util.List;
import java.util.Objects;
import java.util.Set;
import tsp.Style;
import tsp.TspEncoder;
import tsp.TspParser;

/** Pure-model regressions for TSP wire encoding and structured decoding. */
public final class TspProtocolCodecTest {
    private static final TextStyle RED = TextStyle.color("#FF5555");

    public static void main(String[] args) {
        testEncodingAndValidRepeatedTokens();
        testStrictTokenFailures();
        testChecksumRepair();
        testStrictIndependentRejections();
        testRegistryMismatch();
        testCompatibleLegacyBehavior();
        testNeutralDecodeResult();
        testStripAllTokens();
        System.out.println("TspProtocolCodecTest passed (encoding, validation, compatibility, neutral result)");
    }

    private static StyledTextDocument repeatedEcho() {
        return new StyledTextDocument(List.of(
                new Segment("Echo", RED),
                Segment.plain(" / "),
                new Segment("Echo", RED)));
    }

    private static void testEncodingAndValidRepeatedTokens() {
        for (TspEncoder.Policy policy : List.of(TspEncoder.Policy.FULL, TspEncoder.Policy.HYBRID)) {
            for (boolean checksum : List.of(false, true)) {
                TspProtocolCodec codec = new TspProtocolCodec(policy, checksum);
                StyledTextDocument source = repeatedEcho();
                TspProtocolCodec.Encoding encoded = codec.encode(source);
                equal(2, new TspParser().parse(encoded.template()).tokens().size(),
                        "two legal repeated style tokens " + policy + checksum);
                TspDecodeResult decoded = codec.decode(
                        encoded.template().replace("Echo", "回声"), source, encoded.registryHash(), true);
                equal(TspDecodeResult.Status.SUCCESS, decoded.status(),
                        "encoded wire decodes under the same registry " + policy + checksum);
                equal(encoded.registryHash(), decoded.currentRegistryHash(), "encode/decode registry hash agrees");
                equal("回声 / 回声", text(decoded.segments()), "legal duplicate tokens preserve their text");
                equal(0, decoded.counts().duplicate(), "source repetitions are not extra duplicates");
            }
        }
    }

    private static void testStrictTokenFailures() {
        for (TspEncoder.Policy policy : List.of(TspEncoder.Policy.FULL, TspEncoder.Policy.HYBRID)) {
            for (boolean checksum : List.of(false, true)) {
                TspProtocolCodec codec = new TspProtocolCodec(policy, checksum);
                StyledTextDocument source = repeatedEcho();
                String encoded = codec.encode(source).template();
                var tokens = new TspParser().parse(encoded).tokens();
                String translated = encoded.replace("Echo", "回声");

                TspDecodeResult missing = codec.decode(tokens.getFirst().toWire(), source, null, true);
                rejectedFor(missing, TspDecodeResult.RejectionReason.TOKEN_INTEGRITY, "missing repeated token");
                check(missing.counts().missing() > 0, "missing-token count is reported");

                TspDecodeResult duplicate = codec.decode(
                        translated + tokens.getFirst().toWire(), source, null, true);
                rejectedFor(duplicate, TspDecodeResult.RejectionReason.TOKEN_INTEGRITY, "extra repeated token");
                equal(1, duplicate.counts().duplicate(), "only the extra identical token is duplicate");

                String unknown = checksum
                        ? "[[99:dead||陌生]]"
                        : "[[99||陌生]]";
                TspDecodeResult unknownId = codec.decode(unknown, source, null, true);
                rejectedFor(unknownId, TspDecodeResult.RejectionReason.TOKEN_INTEGRITY, "unknown token identity");
                check(unknownId.counts().invalid() > 0, "unknown token is counted invalid");
            }
        }
    }

    private static void testChecksumRepair() {
        for (TspEncoder.Policy policy : List.of(TspEncoder.Policy.FULL, TspEncoder.Policy.HYBRID)) {
            TspProtocolCodec codec = new TspProtocolCodec(policy, true);
            StyledTextDocument source = repeatedEcho();
            TspProtocolCodec.Encoding encoded = codec.encode(source);
            String translated = encoded.template().replace("Echo", "回声").replace("[[0:", "[[99:");
            TspDecodeResult repaired = codec.decode(translated, source, encoded.registryHash(), true);
            equal(TspDecodeResult.Status.REPAIRED, repaired.status(), "unique checksum repairs the ID");
            equal(2, repaired.counts().repaired(), "both repeated token IDs are repaired");
            equal(0, repaired.counts().missing(), "repaired IDs still cover expected tokens");
            equal("回声 / 回声", text(repaired.segments()), "repair retains translated text");
        }
    }

    private static void testStrictIndependentRejections() {
        TspProtocolCodec codec = new TspProtocolCodec(TspEncoder.Policy.FULL, true);
        StyledTextDocument plain = StyledTextDocument.plain("Health");
        TspDecodeResult empty = codec.decode("", plain, null, true);
        rejectedFor(empty, TspDecodeResult.RejectionReason.EMPTY_RESPONSE, "empty response");
        equal(Set.of(TspDecodeResult.RejectionReason.EMPTY_RESPONSE), empty.reasons(),
                "empty response has its independent reason");

        StyledTextDocument numeric = StyledTextDocument.plain("Health {0}");
        TspDecodeResult droppedNumber = codec.decode("血量", numeric, null, true);
        rejectedFor(droppedNumber, TspDecodeResult.RejectionReason.NUMERIC_PLACEHOLDERS,
                "numeric placeholder loss");
        equal(Set.of(TspDecodeResult.RejectionReason.NUMERIC_PLACEHOLDERS), droppedNumber.reasons(),
                "placeholder loss has its independent reason");

        TspDecodeResult both = codec.decode("", numeric, null, true);
        equal(TspDecodeResult.Status.REJECTED, both.status(), "empty response with a number is rejected");
        equal(Set.of(TspDecodeResult.RejectionReason.NUMERIC_PLACEHOLDERS,
                        TspDecodeResult.RejectionReason.EMPTY_RESPONSE),
                both.reasons(), "simultaneous rejection reasons are retained");
    }

    private static void testRegistryMismatch() {
        TspProtocolCodec codec = new TspProtocolCodec(TspEncoder.Policy.FULL, true);
        StyledTextDocument source = repeatedEcho();
        TspProtocolCodec.Encoding encoded = codec.encode(source);
        TspDecodeResult mismatch = codec.decode(encoded.template(), source, "different-registry", true);
        rejectedFor(mismatch, TspDecodeResult.RejectionReason.REGISTRY_MISMATCH, "registry mismatch");
        equal(Set.of(TspDecodeResult.RejectionReason.REGISTRY_MISMATCH), mismatch.reasons(),
                "registry mismatch is the only early rejection reason");
        equal(TspDecodeResult.Counts.ZERO, mismatch.counts(), "registry mismatch skips decoder counts");
        equal(encoded.registryHash(), mismatch.currentRegistryHash(), "mismatch reports current registry hash");
    }

    private static void testCompatibleLegacyBehavior() {
        StyledTextDocument source = repeatedEcho();
        TspProtocolCodec checksumCodec = new TspProtocolCodec(TspEncoder.Policy.FULL, true);
        String encoded = checksumCodec.encode(source).template();
        String translated = encoded.replace("Echo", "回声");
        String noChecksums = translated.replaceAll(":([0-9a-fA-F]{4})(?=\\|\\|)", "");
        TspDecodeResult legacy = checksumCodec.decode(noChecksums, source, null, false);
        equal(TspDecodeResult.Status.SUCCESS, legacy.status(), "compatible mode accepts v1.0 tokens");
        equal("回声 / 回声", text(legacy.segments()), "compatible v1.0 token text decodes");

        TspDecodeResult duplicate = checksumCodec.decode(
                translated + new TspParser().parse(encoded).tokens().getFirst().toWire(), source, null, false);
        equal(TspDecodeResult.Status.SUCCESS, duplicate.status(),
                "compatible mode displays extra token prose as before");
        equal(1, duplicate.counts().duplicate(), "compatible checksum duplicate remains diagnostic");
        equal("回声 / 回声Echo", text(duplicate.segments()), "compatible duplicate text is preserved");

        TspProtocolCodec noChecksumCodec = new TspProtocolCodec(TspEncoder.Policy.FULL, false);
        String noChecksumEncoded = noChecksumCodec.encode(source).template();
        TspDecodeResult legacyDuplicate = noChecksumCodec.decode(
                noChecksumEncoded + new TspParser().parse(noChecksumEncoded).tokens().getFirst().toWire(),
                source, null, false);
        equal(TspDecodeResult.Status.SUCCESS, legacyDuplicate.status(), "compatible no-checksum duplicate is accepted");
        equal(0, legacyDuplicate.counts().duplicate(), "legacy no-checksum mode keeps old duplicate counting");
    }

    private static void testNeutralDecodeResult() {
        TspProtocolCodec codec = new TspProtocolCodec(TspEncoder.Policy.HYBRID, true);
        StyledTextDocument source = new StyledTextDocument(List.of(
                new Segment("Damage {0}", TextStyle.color("#AAAAAA"))));
        TspProtocolCodec.Encoding encoded = codec.encode(source);
        TspDecodeResult decoded = codec.decode(encoded.template(), source, encoded.registryHash(), true);
        equal(TspDecodeResult.Status.SUCCESS, decoded.status(), "neutral document decodes strictly");
        equal("Damage {0}", text(decoded.segments()), "numeric marker remains a marker");
        equal(Style.of("#AAAAAA"), decoded.defaultStyle(), "encoder default style is exposed");
        equal(Style.of("#AAAAAA"), decoded.fallbackStyle(), "fallback body style is exposed");
        check(decoded.segments().stream().allMatch(tsp.StyledSegment::isPlain),
                "decoder does not apply the default body color");

        TspProtocolCodec.Encoding plainEncoded = new TspProtocolCodec(TspEncoder.Policy.FULL, false)
                .encode(StyledTextDocument.plain("plain"));
        TspDecodeResult plainDecoded = new TspProtocolCodec(TspEncoder.Policy.FULL, false)
                .decode(plainEncoded.template(), StyledTextDocument.plain("plain"),
                        plainEncoded.registryHash(), true);
        equal(Style.EMPTY, plainDecoded.defaultStyle(), "missing default style normalizes to EMPTY");
        equal(Style.EMPTY, plainDecoded.fallbackStyle(), "missing fallback style normalizes to EMPTY");

        expectUnsupported(() -> decoded.segments().add(tsp.StyledSegment.plain("x")),
                "decoded segments are immutable");
        expectUnsupported(() -> decoded.reasons().add(TspDecodeResult.RejectionReason.TOKEN_INTEGRITY),
                "rejection reasons are immutable");
    }

    private static void testStripAllTokens() {
        equal("before translated after",
                TspProtocolCodec.stripAllTokens("before [[0:abcd||translated]] after"),
                "valid token text is retained without protocol markers");
        equal("before recovered after",
                TspProtocolCodec.stripAllTokens("before [[bad||recovered]] after"),
                "recoverable malformed token text is stripped");
    }

    private static String text(List<tsp.StyledSegment> segments) {
        StringBuilder text = new StringBuilder();
        for (tsp.StyledSegment segment : segments) text.append(segment.text());
        return text.toString();
    }

    private static void rejectedFor(TspDecodeResult result,
                                    TspDecodeResult.RejectionReason reason,
                                    String message) {
        equal(TspDecodeResult.Status.REJECTED, result.status(), message + " is rejected");
        check(result.reasons().contains(reason), message + " includes " + reason);
    }

    private static void expectUnsupported(Runnable action, String message) {
        try {
            action.run();
        } catch (UnsupportedOperationException expected) {
            return;
        }
        throw new AssertionError(message);
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static void equal(Object expected, Object actual, String message) {
        if (!Objects.equals(expected, actual)) {
            throw new AssertionError(message + ": expected=" + expected + ", actual=" + actual);
        }
    }
}
