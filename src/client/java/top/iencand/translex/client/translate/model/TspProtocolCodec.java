package top.iencand.translex.client.translate.model;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import tsp.HybridPolicy;
import tsp.Style;
import tsp.StyledSegment;
import tsp.TspDecoder;
import tsp.TspElement;
import tsp.TspEncoder;
import tsp.TspParser;
import tsp.TspRegistry;
import tsp.TspRecovery;
import tsp.TspText;
import tsp.TspToken;

/** Pure TSP wire codec over platform-neutral styled text documents. */
public final class TspProtocolCodec {
    private final TspEncoder.Policy policy;
    private final boolean withChecksum;

    public TspProtocolCodec(TspEncoder.Policy policy, boolean withChecksum) {
        this.policy = Objects.requireNonNull(policy, "policy");
        this.withChecksum = withChecksum;
    }

    public Encoding encode(StyledTextDocument source) {
        PreparedSource prepared = prepare(source);
        return new Encoding(prepared.encoding().text(), prepared.registry().fingerprint());
    }

    public TspDecodeResult decode(
            String template,
            StyledTextDocument source,
            String registryHash,
            boolean strict) {
        PreparedSource prepared = prepare(source);
        List<StyledSegment> sourceSegments = prepared.segments();
        TspRegistry registry = prepared.registry();
        String currentRegistryHash = registry.fingerprint();
        Style fallbackStyle = normalize(TspEncoder.detectDefaultStyle(sourceSegments));
        Style defaultStyle = normalize(prepared.defaultStyle());

        if (registryHash != null && !registryHash.isEmpty()
                && !currentRegistryHash.equals(registryHash)) {
            return new TspDecodeResult(List.of(), TspDecodeResult.Status.REJECTED,
                    Set.of(TspDecodeResult.RejectionReason.REGISTRY_MISMATCH),
                    TspDecodeResult.Counts.ZERO, defaultStyle, fallbackStyle, currentRegistryHash);
        }

        Set<String> idHashSet = withChecksum ? new HashSet<>() : null;
        Map<String, List<Integer>> hashToIds = withChecksum ? new HashMap<>() : null;
        Map<String, Integer> expectedPairCounts = new LinkedHashMap<>();
        for (TspToken token : prepared.encoding().tokens()) {
            String pair = Integer.toString(token.id());
            if (withChecksum) {
                pair += ":" + token.checksum();
                idHashSet.add(pair);
                hashToIds.computeIfAbsent(token.checksum(), ignored -> new ArrayList<>()).add(token.id());
            }
            expectedPairCounts.merge(pair, 1, Integer::sum);
        }

        TspParser parser = new TspParser(TspRecovery.Level.V1);
        TspParser.ParseResult parsed = parser.parse(template);
        TspDecoder decoder = new TspDecoder(registry, idHashSet, hashToIds, expectedPairCounts);
        List<StyledSegment> decoded = strict
                ? decoder.decodeStrict(parsed)
                : decoder.decode(parsed);

        boolean invalidPlaceholders = strict && !StyledTextDocument.hasSameNumericPlaceholders(
                prepared.encoding().text(), template);
        boolean emptyResponse = strict && !source.plainText().isBlank()
                && (template == null || template.isBlank());
        boolean tokenIntegrityFailure = decoder.getLevel3Count() > 0
                || (strict && decoder.getDuplicateCount() > 0);
        boolean rejected = tokenIntegrityFailure || invalidPlaceholders || emptyResponse;

        Set<TspDecodeResult.RejectionReason> reasons = new HashSet<>();
        if (tokenIntegrityFailure) reasons.add(TspDecodeResult.RejectionReason.TOKEN_INTEGRITY);
        if (invalidPlaceholders) reasons.add(TspDecodeResult.RejectionReason.NUMERIC_PLACEHOLDERS);
        if (emptyResponse) reasons.add(TspDecodeResult.RejectionReason.EMPTY_RESPONSE);

        TspDecodeResult.Status status = rejected
                ? TspDecodeResult.Status.REJECTED
                : parsed.recoveredCount() > 0 || decoder.getRepairedCount() > 0
                        ? TspDecodeResult.Status.REPAIRED
                        : TspDecodeResult.Status.SUCCESS;
        TspDecodeResult.Counts counts = new TspDecodeResult.Counts(
                decoder.getRepairedCount(), decoder.getAmbiguousCount(), decoder.getInvalidCount(),
                decoder.getMissingCount(), decoder.getDuplicateCount(), decoder.getLevel3Count());
        return new TspDecodeResult(decoded, status, reasons, counts,
                defaultStyle, fallbackStyle, currentRegistryHash);
    }

    /** Strip all tokens with the parser recovery behavior used by TspFormat's display fallback. */
    public static String stripAllTokens(String template) {
        TspParser parser = new TspParser(TspRecovery.Level.V1);
        TspParser.ParseResult parsed = parser.parse(template);
        StringBuilder result = new StringBuilder();
        for (TspElement element : parsed.elements()) {
            if (element instanceof TspToken token) {
                result.append(token.text());
            } else if (element instanceof TspText text) {
                result.append(text.text().replaceAll("\\[\\[[^\\]]*\\|\\|", "")
                        .replace("]]", "").replace("[[", ""));
            }
        }
        return result.toString().trim();
    }

    private PreparedSource prepare(StyledTextDocument source) {
        Objects.requireNonNull(source, "source");
        List<StyledSegment> segments = toTspSegments(source);
        TspRegistry registry = new TspRegistry();
        if (policy == TspEncoder.Policy.HYBRID) {
            segments = HybridPolicy.mergeAdjacentSameColor(segments);
        }
        TspEncoder encoder = policy == TspEncoder.Policy.HYBRID
                ? TspEncoder.withHybrid(registry, segments, withChecksum)
                : new TspEncoder(registry, withChecksum);
        return new PreparedSource(segments, registry, encoder.encodeWithTokens(segments), encoder.defaultStyle());
    }

    private static List<StyledSegment> toTspSegments(StyledTextDocument document) {
        List<StyledSegment> segments = new ArrayList<>();
        for (Segment segment : document.segments()) {
            TextStyle style = segment.style();
            Style tspStyle = style == null || style.colorHex() == null
                    ? Style.EMPTY
                    : Style.of(style.colorHex());
            segments.add(new StyledSegment(segment.text(), tspStyle));
        }
        return segments;
    }

    private static Style normalize(Style style) {
        return style == null || style.isEmpty() ? Style.EMPTY : style;
    }

    private record PreparedSource(
            List<StyledSegment> segments,
            TspRegistry registry,
            TspEncoder.Encoding encoding,
            Style defaultStyle) {
    }

    public record Encoding(String template, String registryHash) {
    }
}
