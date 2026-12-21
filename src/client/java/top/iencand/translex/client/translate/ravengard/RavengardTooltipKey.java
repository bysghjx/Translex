package top.iencand.translex.client.translate.ravengard;

import top.iencand.translex.client.translate.model.StyledTextDocument;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.List;
import java.util.Locale;

/**
 * Stable, protocol-neutral keys for Ravengard dynamic tooltips.
 *
 * <p>The key deliberately excludes Minecraft colors and current numeric
 * values. Numeric runs are normalized through {@link StyledTextDocument} so
 * the persistence key and the actual tooltip encoder share the same number
 * protection behavior.</p>
 */
public final class RavengardTooltipKey {

    private static final String CACHE_PREFIX = "ravengard-tooltip:v3:";

    private RavengardTooltipKey() {
    }

    /**
     * Normalizes all visible tooltip lines, including the item-name line.
     */
    public static String normalizeTooltip(List<String> lines) {
        if (lines == null || lines.size() < 2) {
            return "";
        }
        StringBuilder normalized = new StringBuilder();
        for (int i = 0; i < lines.size(); i++) {
            if (i > 0) {
                normalized.append('\n');
            }
            normalized.append(normalizeLine(lines.get(i)));
        }
        return normalized.toString();
    }

    /**
     * Normalizes one visible line and uses positional markers for numeric
     * runs. The marker numbering is local to this line because each
     * Ravengard tooltip request stores one cache entry per line.
     */
    public static String normalizeLine(String line) {
        String visible = RavengardTextGate.stripFormatting(line)
                .replaceAll("\\s+", " ")
                .trim();
        StyledTextDocument.NumericProtection protection =
                StyledTextDocument.plain(visible).protectNumberRuns(null);
        return protection.document().plainText();
    }

    /**
     * Returns a compact stable hash of the normalized tooltip lore.
     */
    public static String tooltipHash(List<String> lines) {
        return hash16(normalizeTooltip(lines));
    }

    /**
     * Builds the persistent cache key for one translated lore line.
     *
     * <p>{@code contextFingerprint} should include request-affecting values
     * such as prompts, protocol and checksum mode. Output mode is intentionally
     * absent: Ravengard automatic tooltips are a permanent template cache
     * regardless of chat/temporary/permanent output selection.</p>
     */
    public static String persistentLineKey(
            String itemId,
            String contextFingerprint,
            int lineIndex,
            String line) {
        String identity = join(
                itemId,
                contextFingerprint,
                Integer.toString(lineIndex),
                normalizeLine(line));
        return CACHE_PREFIX + hash16(identity);
    }

    /**
     * Makes a stable request-context fingerprint without depending on
     * {@link Object#hashCode()} implementation details.
     */
    public static String contextFingerprint(
            String systemPrompt,
            String optionalUserPrompt,
            String formatId,
            boolean tspChecksum) {
        return hash16(join(
                systemPrompt,
                optionalUserPrompt,
                formatId,
                Boolean.toString(tspChecksum)));
    }

    /**
     * Exposed for model tests and cache-key adapters.
     */
    public static String hash16(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] bytes = digest.digest(
                    (value == null ? "" : value).getBytes(StandardCharsets.UTF_8));
            StringBuilder result = new StringBuilder(16);
            for (int i = 0; i < 8; i++) {
                result.append(String.format(
                        Locale.ROOT, "%02x", bytes[i] & 0xff));
            }
            return result.toString();
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    private static String join(String... values) {
        StringBuilder result = new StringBuilder();
        if (values != null) {
            for (String value : values) {
                result.append(value == null ? "" : value).append('\u0000');
            }
        }
        return result.toString();
    }
}
