package top.iencand.translex.client.translate.model;

import java.util.Locale;

/**
 * Platform-neutral text style used at the boundary between Minecraft text
 * sources and the translation pipeline.
 *
 * <p>Only stable visual attributes are represented here. Minecraft-specific
 * click/hover events and other runtime objects stay in the adapter layer.</p>
 */
public record TextStyle(
        String colorHex,
        boolean bold,
        boolean italic,
        boolean underlined,
        boolean strikethrough,
        boolean obfuscated,
        String fontId
) {

    public static final TextStyle EMPTY =
            new TextStyle(null, false, false, false, false, false, null);

    /** Preserves the original constructor API for callers without font data. */
    public TextStyle(String colorHex, boolean bold, boolean italic, boolean underlined,
                     boolean strikethrough, boolean obfuscated) {
        this(colorHex, bold, italic, underlined, strikethrough, obfuscated, null);
    }

    public TextStyle {
        colorHex = normalizeColor(colorHex);
        fontId = normalizeFontId(fontId);
    }

    public boolean isEmpty() {
        return equals(EMPTY);
    }

    public static TextStyle color(String colorHex) {
        return new TextStyle(colorHex, false, false, false, false, false);
    }

    private static String normalizeFontId(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String normalized = value.trim();
        return "minecraft:default".equals(normalized) ? null : normalized;
    }

    private static String normalizeColor(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String normalized = value.trim().toUpperCase(Locale.ROOT);
        if (!normalized.startsWith("#")) {
            normalized = "#" + normalized;
        }
        if (normalized.length() != 7
                || normalized.substring(1).chars().anyMatch(c -> Character.digit(c, 16) < 0)) {
            throw new IllegalArgumentException("colorHex must be #RRGGBB: " + value);
        }
        return normalized;
    }
}
