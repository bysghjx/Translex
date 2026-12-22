package top.iencand.translex.client.translate.entity;

import java.util.regex.Pattern;

/**
 * Determines whether an extracted entity name tag is eligible for translation.
 *
 * <p>Player name tags are intentionally excluded because they are usernames
 * (and may also contain server-owned prefixes/suffixes). Ordinary entities
 * remain eligible for the entity translation pipeline.</p>
 */
public final class EntityNameTranslationPolicy {

    private static final Pattern TIMER = Pattern.compile(
            "(?:\\d+\\s*[dhms])(?:\\s+\\d+\\s*[dhms])*",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{\\d+\\}");

    private EntityNameTranslationPolicy() {
    }

    public static boolean shouldTranslate(boolean playerEntity) {
        return !playerEntity;
    }

    /**
     * Returns whether the visible text contains translatable content.
     *
     * <p>Entity name tags are also used for hologram-like values such as
     * countdowns, percentages, placeholders, and standalone symbols. These
     * values have no useful translation and must not create cache entries or
     * AI requests.</p>
     */
    public static boolean isMeaningfulText(String text) {
        if (text == null || text.isBlank()) {
            return false;
        }
        String normalized = text.trim();
        if (PLACEHOLDER.matcher(normalized).matches()
                || TIMER.matcher(normalized).matches()) {
            return false;
        }
        for (int offset = 0; offset < normalized.length();) {
            int codePoint = normalized.codePointAt(offset);
            if (Character.isLetter(codePoint)) {
                return true;
            }
            offset += Character.charCount(codePoint);
        }
        return false;
    }
}
