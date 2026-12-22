package top.iencand.translex.client.translate;

import java.util.regex.Pattern;

/** A conservative request filter shared by rendered text pipelines. */
public final class TranslatableTextPolicy {
    private static final Pattern BRAND_NAMES = Pattern.compile(
            "(?i)(?<![A-Za-z])(?:Minecraft(?:\\s+Realms)?|Mojang(?:\\s+(?:Studios|AB))?|Microsoft|Hypixel)(?![A-Za-z])");
    private static final Pattern ENGLISH_WORD = Pattern.compile("[A-Za-z]{2,}");
    private static final Pattern SPLIT_BRAND_SUFFIX = Pattern.compile(
            "(?i)(?<![A-Za-z])Studios(?=\\p{IsHan})");

    private TranslatableTextPolicy() {
    }

    /**
     * Brand names in an otherwise Chinese label are not translation work.
     * A remaining English word is required, which also excludes animated
     * single-letter loading indicators such as "o O o".
     */
    public static boolean hasTranslatableEnglish(String text) {
        if (text == null || text.isBlank()) return false;
        String withoutBrands = BRAND_NAMES.matcher(text).replaceAll(" ");
        withoutBrands = SPLIT_BRAND_SUFFIX.matcher(withoutBrands).replaceAll(" ");
        return ENGLISH_WORD.matcher(withoutBrands).find();
    }
}
