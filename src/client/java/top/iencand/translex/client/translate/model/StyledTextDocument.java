package top.iencand.translex.client.translate.model;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.HashMap;
import java.util.Objects;
import java.util.function.Predicate;
import java.util.regex.Pattern;

/**
 * Platform-neutral styled text document.
 *
 * <p>This is deliberately separate from the legacy {@link StyledText}, which
 * still owns Minecraft {@code Component} rendering and SN/TSP compatibility
 * data. New text sources can use this document without depending on either
 * Minecraft or a wire protocol.</p>
 */
public final class StyledTextDocument {
    private static final Pattern NUMERIC_PLACEHOLDER = Pattern.compile("\\{\\d+}");

    private static final Pattern NUMBER = Pattern.compile(
            "[\\d.,+%kmb\\-s()]*\\d[\\d.,+%kmb\\-s()]*",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern NUMBER_RUN = Pattern.compile(
            "(?:(?<![A-Za-z0-9])|(?<=\\b[Ll][Vv]))[-+]?\\d+(?:[.,]\\d+)*(?:[A-Za-z]+|%)?(?![A-Za-z0-9])");

    // A compact countdown must be a single value. A generic numeric run would leave
    // the changing digits in "1m09s" in the translated template or miss them entirely.
    private static final Pattern LABEL_NUMBER_RUN = Pattern.compile(
            "(?<![A-Za-z0-9])(?:\\d+[dDhHmM]){1,3}\\d+(?:[.,]\\d+)?[hHmMsS](?![A-Za-z0-9])"
            + "|(?<=\\b(?i:lvl|level|hp|mp|x))\\d+(?:[.,]\\d+)*(?:[kKmMbB]|%)?(?![A-Za-z0-9])"
            + "|" + NUMBER_RUN.pattern());

    private final List<Segment> segments;

    public StyledTextDocument(List<Segment> segments) {
        List<Segment> normalized = new ArrayList<>();
        if (segments != null) {
            for (Segment segment : segments) {
                if (segment == null || segment.text().isEmpty()) {
                    continue;
                }
                normalized.add(segment);
            }
        }
        this.segments = List.copyOf(normalized);
    }

    public static StyledTextDocument empty() {
        return new StyledTextDocument(List.of());
    }

    public static StyledTextDocument plain(String text) {
        if (text == null || text.isEmpty()) {
            return empty();
        }
        return new StyledTextDocument(List.of(Segment.plain(text)));
    }

    /**
     * Joins documents in model space without flattening their styles.
     *
     * <p>The separator is inserted between input positions, including empty
     * documents. That preserves meaningful boundaries such as an empty
     * Minecraft tooltip line or an empty book page.</p>
     */
    public static StyledTextDocument join(
            List<StyledTextDocument> documents,
            String separator) {
        if (documents == null || documents.isEmpty()) {
            return empty();
        }

        List<Segment> joined = new ArrayList<>();
        String actualSeparator = separator == null ? "" : separator;
        for (int i = 0; i < documents.size(); i++) {
            if (i > 0 && !actualSeparator.isEmpty()) {
                joined.add(Segment.plain(actualSeparator));
            }
            StyledTextDocument document = documents.get(i);
            if (document != null) {
                joined.addAll(document.segments);
            }
        }
        return new StyledTextDocument(joined);
    }

    public List<Segment> segments() {
        return segments;
    }

    /** Translation may reorder numeric slots, but cannot add, remove or duplicate them. */
    public static boolean hasSameNumericPlaceholders(String original, String translated) {
        return original != null && translated != null
                && placeholders(original).equals(placeholders(translated));
    }

    private static Map<String, Integer> placeholders(String text) {
        Map<String, Integer> counts = new HashMap<>();
        NUMERIC_PLACEHOLDER.matcher(text).results()
                .forEach(match -> counts.merge(match.group(), 1, Integer::sum));
        return counts;
    }

    public boolean isEmpty() {
        return segments.isEmpty();
    }

    public String plainText() {
        StringBuilder result = new StringBuilder();
        for (Segment segment : segments) {
            result.append(segment.text());
        }
        return result.toString();
    }

    /**
     * Protects complete numeric segments with positional {@code {N}} markers.
     *
     * <p>The match intentionally applies to a complete segment, rather than
     * scanning through arbitrary text. This preserves the existing tooltip
     * behavior where a styled value such as {@code +250} is protected while
     * surrounding labels remain translatable text.</p>
     */
    public NumericProtection protectNumbers() {
        return protectNumbers(segment -> true);
    }

    /**
     * Protects numeric segments selected by the caller.
     *
     * <p>The selector is useful for compatibility adapters that need to
     * preserve a legacy rule, such as protecting only styled numeric runs.</p>
     */
    public NumericProtection protectNumbers(Predicate<Segment> selector) {
        Predicate<Segment> actualSelector =
                selector == null ? segment -> true : selector;
        List<Segment> protectedSegments = new ArrayList<>(segments.size());
        List<String> values = new ArrayList<>();
        for (Segment segment : segments) {
            String text = segment.text();
            if (actualSelector.test(segment) && NUMBER.matcher(text).matches()) {
                protectedSegments.add(new Segment(
                        "{" + values.size() + "}", segment.style()));
                values.add(text);
            } else {
                protectedSegments.add(segment);
            }
        }
        return new NumericProtection(
                new StyledTextDocument(protectedSegments),
                values);
    }

    /**
     * Protects numeric runs inside otherwise textual segments.
     *
     * <p>This is intentionally separate from {@link #protectNumbers(Predicate)}:
     * the legacy adapter protects only segments that are entirely numeric, while
     * dynamic overlays such as {@code "11d 05h 59m 58s"} contain several numeric
     * values in one styled text segment.</p>
     */
    public NumericProtection protectNumberRuns(Predicate<Segment> selector) {
        return protectRuns(selector, NUMBER_RUN);
    }

    NumericProtection protectLabelRuns(Predicate<Segment> selector) {
        return protectRuns(selector, LABEL_NUMBER_RUN);
    }

    private NumericProtection protectRuns(Predicate<Segment> selector, Pattern numbers) {
        Predicate<Segment> actualSelector =
                selector == null ? segment -> true : selector;
        List<Segment> protectedSegments = new ArrayList<>();
        List<String> values = new ArrayList<>();
        for (Segment segment : segments) {
            String text = segment.text();
            if (!actualSelector.test(segment)) {
                protectedSegments.add(segment);
                continue;
            }

            java.util.regex.Matcher matcher = numbers.matcher(text);
            int lastEnd = 0;
            boolean matched = false;
            while (matcher.find()) {
                matched = true;
                if (matcher.start() > lastEnd) {
                    protectedSegments.add(new Segment(
                            text.substring(lastEnd, matcher.start()), segment.style()));
                }
                protectedSegments.add(new Segment(
                        "{" + values.size() + "}", segment.style()));
                values.add(matcher.group());
                lastEnd = matcher.end();
            }
            if (!matched) {
                protectedSegments.add(segment);
            } else if (lastEnd < text.length()) {
                protectedSegments.add(new Segment(
                        text.substring(lastEnd), segment.style()));
            }
        }
        return new NumericProtection(
                new StyledTextDocument(protectedSegments),
                values);
    }

    /**
     * Assigns stable positional IDs to styled segments and emits the legacy
     * {@code <sN>...</sN>} representation without depending on Minecraft.
     *
     * <p>IDs are assigned in document order. Plain segments stay outside
     * tags, while every non-empty styled segment receives its own ID. The
     * returned segment list keeps the same order so protocol adapters can
     * derive their own wire representation from one source of truth.</p>
     */
    public TaggedText tagStyledSegments() {
        StringBuilder tagged = new StringBuilder();
        List<TaggedSegment> taggedSegments = new ArrayList<>(segments.size());
        int nextStyleId = 0;
        for (Segment segment : segments) {
            if (segment.style().isEmpty()) {
                tagged.append(segment.text());
                taggedSegments.add(new TaggedSegment(-1, segment));
                continue;
            }

            int styleId = nextStyleId++;
            tagged.append("<s").append(styleId).append(">")
                    .append(segment.text())
                    .append("</s").append(styleId).append(">");
            taggedSegments.add(new TaggedSegment(styleId, segment));
        }
        return new TaggedText(tagged.toString(), taggedSegments);
    }

    /**
     * Splits this document into newline-delimited documents while retaining
     * each segment's style on every resulting piece.
     */
    public List<StyledTextDocument> splitLines() {
        if (segments.isEmpty()) {
            return List.of();
        }

        List<List<Segment>> lines = new ArrayList<>();
        lines.add(new ArrayList<>());
        for (Segment segment : segments) {
            String[] parts = segment.text().split("\\n", -1);
            for (int i = 0; i < parts.length; i++) {
                if (!parts[i].isEmpty()) {
                    lines.get(lines.size() - 1).add(
                            new Segment(parts[i], segment.style()));
                }
                if (i < parts.length - 1) {
                    lines.add(new ArrayList<>());
                }
            }
        }

        List<StyledTextDocument> result = new ArrayList<>(lines.size());
        for (List<Segment> line : lines) {
            result.add(new StyledTextDocument(line));
        }
        return List.copyOf(result);
    }

    public StyledTextDocument withAppended(Segment segment) {
        Objects.requireNonNull(segment, "segment");
        List<Segment> appended = new ArrayList<>(segments);
        appended.add(segment);
        return new StyledTextDocument(appended);
    }

    /**
     * Result of numeric protection, including the immutable protected
     * document and the values needed to restore its markers.
     */
    public record NumericProtection(
            StyledTextDocument document,
            List<String> values
    ) {
        public NumericProtection {
            document = document == null ? StyledTextDocument.empty() : document;
            values = values == null ? List.of() : List.copyOf(values);
        }

        public String restoreNumbers(String text) {
            if (text == null) {
                return null;
            }
            return restoreSlots(text, false);
        }

        String restoreSlots(String text, boolean omitUnknown) {
            if (text == null || text.indexOf('{') == -1) return text;
            return NUMERIC_PLACEHOLDER.matcher(text).replaceAll(match -> {
                String matched = match.group();
                int slot;
                try {
                    slot = Integer.parseInt(matched, 1, matched.length() - 1, 10);
                } catch (NumberFormatException invalid) {
                    return omitUnknown ? "" : matched;
                }
                String value = slot < values.size() ? values.get(slot) : omitUnknown ? "" : matched;
                return java.util.regex.Matcher.quoteReplacement(value);
            });
        }
    }

    /**
     * A document with positional IDs assigned to styled segments.
     */
    public record TaggedText(
            String text,
            List<TaggedSegment> segments
    ) {
        public TaggedText {
            text = text == null ? "" : text;
            segments = segments == null ? List.of() : List.copyOf(segments);
        }
    }

    /**
     * One original segment and its positional style ID, or {@code -1} for a
     * plain segment.
     */
    public record TaggedSegment(
            int styleId,
            Segment segment
    ) {
        public TaggedSegment {
            segment = Objects.requireNonNull(segment, "segment");
        }

        public boolean isPlain() {
            return styleId < 0;
        }
    }
}
