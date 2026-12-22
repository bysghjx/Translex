package top.iencand.translex.client.translate.ravengard;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Platform-neutral recognition and cache-key helpers for Ravengard text.
 *
 * <p>This class intentionally accepts plain strings instead of Minecraft
 * objects. Adapters can convert Components to strings at their boundary while
 * the recognition and dynamic-template rules remain testable without starting
 * a client.</p>
 */
public final class RavengardTextGate {

    private static final Pattern NPC_DIALOGUE = Pattern.compile(
            "^\\[\\s*\\d+\\s*/\\s*\\d+\\s*]\\s+[^:\\n]{1,64}:\\s+\\S.*$");
    private static final Pattern INTERNAL_TRACE = Pattern.compile(
            "(?i)(\\[\\[|\\]\\]|\\bHYBRID\\b|\\bTSP\\b|\\\"format\\\"|"
                    + "registryHash|TL_[A-Z_]+|^\\s*\\{)");
    private static final Pattern TOOLTIP_MARKER = Pattern.compile(
            "(?i)\\b(damage|attack\\s+speed|ability|cooldown|"
                    + "press\\s+[a-z0-9]\\s+to\\s+use|consumable|sword|"
                    + "heals?|\\+?\\d+\\s*hp)\\b");
    private static final Pattern NUMBER_RUN = Pattern.compile(
            "(?<![A-Za-z])[-+]?\\d+(?:[.,]\\d+)?(?:[A-Za-z]+|%)?(?![A-Za-z])");
    private static final Pattern MINECRAFT_FORMAT = Pattern.compile(
            "§[0-9a-fk-or]", Pattern.CASE_INSENSITIVE);
    private static final Pattern SPACING = Pattern.compile("\\s+");
    private static final String RAVENGARD_MARKER = "ravengard";

    private RavengardTextGate() {
    }

    /**
     * Matches the page-prefixed NPC dialogue emitted by Ravengard.
     *
     * <p>The page prefix is the important gate: ordinary chat such as
     * {@code Player: hello} is not accepted, even when Ravengard mode is
     * enabled.</p>
     */
    public static boolean matchesNpcDialogue(String text) {
        if (text == null || text.isBlank()) {
            return false;
        }
        String normalized = stripFormatting(text).trim();
        return normalized.length() <= 512
                && !containsInternalTrace(normalized)
                && NPC_DIALOGUE.matcher(normalized).matches();
    }

    /**
     * Detects the Ravengard game family from a BossBar title.
     *
     * <p>BossBar titles can carry Minecraft formatting codes and inconsistent
     * spacing/casing, so detection uses the same visible text after removing
     * formatting, whitespace, and case differences. The marker is
     * intentionally broad: a title containing {@code Ravengard} is enough to
     * identify the mode, while the regular BossBar pipeline continues to
     * process every title.</p>
     */
    public static boolean matchesBossBar(String text) {
        if (text == null || text.length() < RAVENGARD_MARKER.length()) return false;
        if (text.indexOf('§') >= 0) text = stripFormatting(text);
        for (int i = 0; i <= text.length() - RAVENGARD_MARKER.length(); i++) {
            if (text.charAt(i) != 'r' && text.charAt(i) != 'R') continue;
            int pos = 1;
            for (int j = i + 1; j < text.length(); j++) {
                char c = text.charAt(j);
                if (c == ' ' || (c >= '\t' && c <= '\r')) continue;
                if (Character.toLowerCase(c) != RAVENGARD_MARKER.charAt(pos)) break;
                if (++pos == RAVENGARD_MARKER.length()) return true;
            }
        }
        return false;
    }

    /**
     * Returns the canonical form used by {@link #matchesBossBar(String)}.
     * Kept public so adapters and pure JVM tests share exactly one rule.
     */
    public static String normalizeBossBarMarker(String text) {
        return SPACING.matcher(stripFormatting(text)).replaceAll("").toLowerCase(Locale.ROOT);
    }

    /**
     * Identifies the compact Ravengard item-tooltip family by visible labels.
     * The first line is normally the item name and is not required to contain
     * a marker, but it remains part of the translated tooltip once the family
     * has been recognized.
     */
    public static boolean matchesTooltipText(List<String> lines) {
        if (lines == null || lines.size() < 2) {
            return false;
        }
        int markerCount = 0;
        for (String line : lines) {
            String normalized = stripFormatting(line);
            if (containsInternalTrace(normalized)) {
                return false;
            }
            if (TOOLTIP_MARKER.matcher(normalized).find()) {
                markerCount++;
            }
        }
        return markerCount >= 2;
    }

    /**
     * Produces the stable text template used for Ravengard dynamic tooltips.
     *
     * <p>Every visible line, including the item name, keeps its boundary,
     * formatting is removed, whitespace is compacted, and numeric runs are
     * replaced with the same marker used by the model's numeric protection
     * helpers. Thus values such as {@code +250} and {@code +375}, or
     * {@code §cDamage} and {@code §aDamage}, share one template.</p>
     */
    public static String normalizeDynamicTooltip(List<String> lines) {
        return RavengardTooltipKey.normalizeTooltip(lines)
                .replaceAll("\\{\\d+\\}", "{num}");
    }

    /**
     * Returns a compact deterministic hash for a normalized dynamic tooltip.
     */
    public static String dynamicTooltipHash(List<String> lines) {
        return RavengardTooltipKey.hash16(normalizeDynamicTooltip(lines));
    }

    /**
     * Removes legacy Minecraft section formatting before recognition/keying.
     */
    public static String stripFormatting(String text) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        return MINECRAFT_FORMAT.matcher(text).replaceAll("");
    }

    private static boolean containsInternalTrace(String text) {
        return INTERNAL_TRACE.matcher(text).find();
    }

}
