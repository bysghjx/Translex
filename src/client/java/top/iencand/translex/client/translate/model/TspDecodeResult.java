package top.iencand.translex.client.translate.model;

import java.util.List;
import java.util.Set;
import tsp.Style;
import tsp.StyledSegment;

/** Platform-neutral result of validating and decoding a TSP template. */
public record TspDecodeResult(
        List<StyledSegment> segments,
        Status status,
        Set<RejectionReason> reasons,
        Counts counts,
        Style defaultStyle,
        Style fallbackStyle,
        String currentRegistryHash) {

    public TspDecodeResult {
        segments = segments == null ? List.of() : List.copyOf(segments);
        status = status == null ? Status.REJECTED : status;
        reasons = reasons == null ? Set.of() : Set.copyOf(reasons);
        counts = counts == null ? Counts.ZERO : counts;
        defaultStyle = normalize(defaultStyle);
        fallbackStyle = normalize(fallbackStyle);
    }

    private static Style normalize(Style style) {
        return style == null || style.isEmpty() ? Style.EMPTY : style;
    }

    public enum Status { SUCCESS, REPAIRED, REJECTED }

    public enum RejectionReason {
        REGISTRY_MISMATCH,
        TOKEN_INTEGRITY,
        NUMERIC_PLACEHOLDERS,
        EMPTY_RESPONSE
    }

    public record Counts(int repaired, int ambiguous, int invalid, int missing, int duplicate, int level3) {
        public static final Counts ZERO = new Counts(0, 0, 0, 0, 0, 0);
    }
}
