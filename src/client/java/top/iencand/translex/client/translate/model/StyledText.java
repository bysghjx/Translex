package top.iencand.translex.client.translate.model;

import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.TextColor;
import tsp.StyledSegment;
import top.iencand.translex.client.translate.provider.minecraft.MinecraftTextAdapter;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.function.Predicate;

/**
 * Protocol-neutral representation of one styled Minecraft text value.
 *
 * <p>The object owns the expensive style extraction and numeric placeholders.
 * Translation providers can therefore choose a wire format without duplicating
 * the Component traversal or changing how numbers are restored.</p>
 */
public final class StyledText {

    private static final Pattern LITERAL_MARKUP = Pattern.compile("\\{[0-9]+}|</?s[0-9]+>|\\[\\[|]]");
    private static final Pattern MARKER = Pattern.compile("\\{(\\d+)\\}");

    private final Component component;
    private final StyleCodec.ExtractionResult styles;
    private final StyledTextDocument protectedDocument;
    private final StyledTextDocument.NumericProtection numericProtection;
    private final String snTemplate;
    private final List<String> numericValues;
    private final tsp.Style defaultRenderStyle;

    private StyledText(Component component, StyleCodec.ExtractionResult styles,
                       StyledTextDocument protectedDocument,
                       StyledTextDocument.NumericProtection numericProtection,
                       String snTemplate, List<String> numericValues,
                       tsp.Style defaultRenderStyle) {
        this.component = component;
        this.styles = styles;
        this.protectedDocument = protectedDocument;
        this.numericProtection = numericProtection;
        this.snTemplate = snTemplate;
        this.numericValues = List.copyOf(numericValues);
        this.defaultRenderStyle = defaultRenderStyle;
    }

    private enum NumericMode { WHOLE, RUNS, LABEL }

    public static StyledText of(Component component) {
        return create(component, segment -> !segment.style().isEmpty(), NumericMode.WHOLE);
    }

    /**
     * BossBar adapter variant: protect numeric runs inside mixed text so
     * countdowns can update without changing the translation request key.
     */
    public static StyledText ofBossBar(Component component) {
        return create(component, segment -> true, NumericMode.LABEL);
    }

    /** NPC objectives may include mutable counts and prices in the middle of styled spans. */
    public static StyledText ofDialogue(Component component) {
        return create(component, segment -> true, NumericMode.RUNS);
    }

    /**
     * Ravengard tooltip adapter: protect every numeric run, including values
     * embedded in labels such as {@code "Damage: +250"} or {@code "Heals +35 HP
     * over 6 seconds"}. The legacy {@link #of(Component)} behavior remains
     * unchanged for ordinary item tooltip validation.
     */
    public static StyledText ofDynamicTooltip(Component component) {
        return create(component, segment -> true, NumericMode.RUNS);
    }

    /**
     * Ravengard adapter: preserve explicit colors from the source while
     * rendering uncolored translated tooltip text with the mode's gray default.
     */
    public static StyledText ofRavengard(Component component) {
        return create(component, segment -> true, NumericMode.RUNS, tsp.Style.of("#AAAAAA"));
    }

    private static StyledText create(
            Component component,
            Predicate<Segment> numberSelector,
            NumericMode numericMode) {
        return create(component, numberSelector, numericMode, null);
    }

    private static StyledText create(
            Component component,
            Predicate<Segment> numberSelector,
            NumericMode numericMode,
            tsp.Style defaultRenderStyle) {
        Component source = component == null ? Component.empty() : component;
        List<SnProtocolCodec.Fragment> raw = new ArrayList<>();
        StyleCodec.ExtractionResult extraction = StyleCodec.extract(source, raw);
        List<SourceFragment> sourceFragments = new ArrayList<>(raw.size());
        for (var fragment : raw) {
            Integer id = fragment.styleId();
            sourceFragments.add(new SourceFragment(id == null ? -1 : id,
                    id == null ? Segment.plain(fragment.text()) : new Segment(fragment.text(),
                            MinecraftTextAdapter.fromMinecraftStyle(extraction.styleMap().get(id)))));
        }

        ProtectedSource protectedSource = protectSourceFragments(
                sourceFragments, numberSelector, numericMode);
        StyledTextDocument.NumericProtection protection = protectedSource.protection();
        String sn = protectedSource.snTemplate();

        return new StyledText(source, extraction, protection.document(), protection, sn,
                protection.values(), defaultRenderStyle);
    }

    /**
     * Applies the shared numeric rules per source fragment while assigning
     * one global placeholder sequence. The source fragment boundaries retain
     * the style IDs allocated by {@link StyleCodec#extract(Component)}.
     */
    private static ProtectedSource protectSourceFragments(
            List<SourceFragment> fragments,
            Predicate<Segment> numberSelector,
            NumericMode numericMode) {
        List<Segment> protectedSegments = new ArrayList<>();
        List<String> values = new ArrayList<>();
        List<SnProtocolCodec.Fragment> snFragments = new ArrayList<>();
        for (SourceFragment fragment : fragments) {
            var input = fragment.segment();
            StringBuilder fragmentText = new StringBuilder();
            Matcher literals = LITERAL_MARKUP.matcher(input.text());
            int position = 0;
            while (literals.find()) {
                if (literals.start() > position) {
                    protectPart(new Segment(input.text().substring(position, literals.start()), input.style()),
                            numberSelector, numericMode, values, protectedSegments, fragmentText);
                }
                String marker = "{" + values.size() + "}";
                values.add(literals.group());
                protectedSegments.add(new Segment(marker, input.style()));
                fragmentText.append(marker);
                position = literals.end();
            }
            if (position < input.text().length()) {
                protectPart(position == 0 ? input : new Segment(input.text().substring(position), input.style()),
                        numberSelector, numericMode, values, protectedSegments, fragmentText);
            }
            snFragments.add(new SnProtocolCodec.Fragment(fragmentText.toString(),
                    fragment.styleId() < 0 ? null : fragment.styleId()));
        }
        return new ProtectedSource(
                new StyledTextDocument.NumericProtection(new StyledTextDocument(protectedSegments), values),
                SnProtocolCodec.encodeFragments(snFragments));
    }

    private static void protectPart(Segment input, Predicate<Segment> selector, NumericMode mode,
                                    List<String> values, List<Segment> segments, StringBuilder encoded) {
        StyledTextDocument document = new StyledTextDocument(List.of(input));
        StyledTextDocument.NumericProtection local = switch (mode) {
            case WHOLE -> document.protectNumbers(selector);
            case RUNS -> document.protectNumberRuns(selector);
            case LABEL -> document.protectLabelRuns(selector);
        };
        for (Segment segment : local.document().segments()) {
            String text = offsetLocalMarker(segment.text(), local.values().size(), values.size());
            segments.add(new Segment(text, segment.style()));
            encoded.append(text);
        }
        values.addAll(local.values());
    }

    private static String offsetLocalMarker(String text, int localValueCount, int offset) {
        if (localValueCount == 0 || offset == 0) return text;
        Matcher matcher = MARKER.matcher(text);
        StringBuffer result = new StringBuffer();
        while (matcher.find()) {
            int localIndex = Integer.parseInt(matcher.group(1));
            String replacement = localIndex < localValueCount
                    ? "{" + (localIndex + offset) + "}"
                    : matcher.group();
            matcher.appendReplacement(result, Matcher.quoteReplacement(replacement));
        }
        matcher.appendTail(result);
        return result.toString();
    }

    private record SourceFragment(int styleId, Segment segment) { }
    private record ProtectedSource(
            StyledTextDocument.NumericProtection protection,
            String snTemplate) { }

    public Component component() {
        return component;
    }

    public StyleCodec.ExtractionResult extractionResult() {
        return styles;
    }

    /**
     * Returns the platform-neutral document after numeric values have been
     * replaced with positional markers.
     */
    public StyledTextDocument protectedDocument() {
        return protectedDocument;
    }

    public String snTemplate() {
        return snTemplate;
    }

    public List<String> numericValues() {
        return numericValues;
    }

    /**
     * Returns the shared numeric protection state used by SN/TSP templates.
     *
     * <p>The accessor keeps compatibility callers on the same neutral
     * protection implementation instead of making each adapter recreate its
     * own marker replacement loop.</p>
     */
    public StyledTextDocument.NumericProtection numericProtection() {
        return numericProtection;
    }

    public List<StyledSegment> tspSegments() {
        List<StyledSegment> result = new ArrayList<>();
        for (Segment segment : protectedDocument.segments()) {
            result.add(new StyledSegment(segment.text(), toTspStyle(segment.style())));
        }
        return List.copyOf(result);
    }

    public String plainText() {
        return restoreNumbers(protectedDocument.plainText());
    }

    public Component renderSn(String template, boolean isParagraph) {
        return StyleCodec.reapply(template, styles.styleMap(), part -> {
            String restored = numericProtection.restoreSlots(part, true);
            return isParagraph ? normalizeParagraph(restored) : restored;
        });
    }

    public Component renderTsp(List<StyledSegment> segments, boolean isParagraph) {
        MutableComponent result = Component.empty();
        for (StyledSegment segment : segments) {
            String text = restoreNumbers(segment.text());
            if (isParagraph) {
                text = normalizeParagraph(text);
            }
            tsp.Style style = segment.style();
            if ((style == null || style.isEmpty())
                    && defaultRenderStyle != null && !defaultRenderStyle.isEmpty()) {
                style = defaultRenderStyle;
            }
            result.append(Component.literal(text).setStyle(toMcStyle(style)));
        }
        return result;
    }

    public String restoreNumbers(String template) {
        return numericProtection.restoreNumbers(template);
    }

    public static net.minecraft.network.chat.Style toMcStyle(tsp.Style style) {
        if (style == null || style.isEmpty()) {
            return net.minecraft.network.chat.Style.EMPTY;
        }
        try {
            int rgb = Integer.parseInt(style.colorHex().substring(1), 16);
            return net.minecraft.network.chat.Style.EMPTY.withColor(TextColor.fromRgb(rgb));
        } catch (Exception ignored) {
            return net.minecraft.network.chat.Style.EMPTY;
        }
    }

    private static tsp.Style toTspStyle(TextStyle style) {
        if (style == null || style.colorHex() == null) {
            return tsp.Style.EMPTY;
        }
        return tsp.Style.of(style.colorHex());
    }

    static String normalizeParagraph(String text) {
        return text.replace("\n", " ").replaceAll("\\s{2,}", " ");
    }
}
