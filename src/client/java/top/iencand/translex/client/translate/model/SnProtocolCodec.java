package top.iencand.translex.client.translate.model;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Pure helpers for the positional {@code <sN>} translation format. */
public final class SnProtocolCodec {
    private static final Pattern STYLE_TAG = Pattern.compile(
            "<s(\\d+)>(.*?)</s\\1>", Pattern.DOTALL);
    private static final Pattern ANY_STYLE_TAG = Pattern.compile("</?s\\d+>");

    private SnProtocolCodec() { }

    public static Encoding encode(StyledTextDocument source) {
        StyledTextDocument.TaggedText tagged = source.tagStyledSegments();
        return new Encoding(tagged.text(), tagged.segments());
    }

    /** Encodes fragments whose style IDs belong to a platform's existing local style table. */
    public static String encodeFragments(List<Fragment> fragments) {
        StringBuilder result = new StringBuilder();
        for (Fragment fragment : fragments) {
            if (fragment.styleId() == null) {
                result.append(fragment.text());
            } else {
                result.append("<s").append(fragment.styleId()).append(">")
                        .append(fragment.text())
                        .append("</s").append(fragment.styleId()).append(">");
            }
        }
        return result.toString();
    }

    /** Splits recognized style tags and intervening bare text without applying platform styles. */
    public static List<Fragment> parse(String taggedText) {
        if (taggedText == null || taggedText.isEmpty()) {
            return List.of();
        }
        List<Fragment> fragments = new java.util.ArrayList<>();
        Matcher matcher = STYLE_TAG.matcher(taggedText);
        int lastEnd = 0;
        while (matcher.find()) {
            if (matcher.start() > lastEnd) {
                fragments.add(new Fragment(taggedText.substring(lastEnd, matcher.start()), null));
            }
            fragments.add(new Fragment(matcher.group(2), Integer.parseInt(matcher.group(1))));
            lastEnd = matcher.end();
        }
        if (lastEnd < taggedText.length()) {
            fragments.add(new Fragment(taggedText.substring(lastEnd), null));
        }
        return List.copyOf(fragments);
    }

    public static String stripTags(String taggedText) {
        return taggedText == null ? "" : ANY_STYLE_TAG.matcher(taggedText).replaceAll("");
    }

    /** Preserves the existing cache rule: each recognized positional tag must have the same count. */
    public static boolean hasSameStyleTags(String source, String translated) {
        return source != null && translated != null
                && tagCounts(source).equals(tagCounts(translated))
                && ANY_STYLE_TAG.matcher(translated).results().count() == 2 * STYLE_TAG.matcher(translated).results().count();
    }

    private static Map<String, Integer> tagCounts(String text) {
        Map<String, Integer> counts = new HashMap<>();
        Matcher matcher = STYLE_TAG.matcher(text);
        while (matcher.find()) {
            counts.merge(matcher.group(1), 1, Integer::sum);
        }
        return counts;
    }

    public record Encoding(String template, List<StyledTextDocument.TaggedSegment> taggedSegments) {
        public Encoding {
            template = template == null ? "" : template;
            taggedSegments = taggedSegments == null ? List.of() : List.copyOf(taggedSegments);
        }
    }

    public record Fragment(String text, Integer styleId) { }
}
