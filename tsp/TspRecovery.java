package tsp;

/**
 * Protocol-level recovery strategy for TSP tokens.
 *
 * <p>Recovery v0 (per spec §8): malformed tokens are treated as plain text.
 * Recovery v1 adds whitespace tolerance and best-effort repair for common
 * LLM formatting mistakes.</p>
 *
 * <p>This class encapsulates ALL recovery logic — parser delegates to it.
 * No scattered if-else in the parser. Each recovery level is explicit and testable.</p>
 */
public final class TspRecovery {

    private TspRecovery() {}

    /**
     * Recovery level.
     */
    public enum Level {
        /** V0: malformed → plain text, continue parsing. Spec-compliant baseline. */
        V0,
        /** V1: whitespace tolerance around the ID and separator, preserving trailing TEXT whitespace.
         *  e.g. {@code [[ 0 || text ]]} → valid token {@code [[0||text ]]} */
        V1
    }

    /**
     * Attempt to recover whitespace around token components.
     * V1 only: trims the header and leading TEXT whitespace after {@code ||}.
     * Trailing TEXT whitespace is content, including when the entire payload is whitespace.
     *
     * @param raw the raw text between {@code [[} and {@code ]]}
     * @return the cleaned text, or null if unrecoverable
     */
    public static String recoverWhitespace(String raw) {
        if (raw == null || raw.isBlank()) return null;

        // Trim leading whitespace after [[
        String s = raw.stripLeading();

        // Find separator || (may have spaces around it)
        int sep = findSeparator(s);
        if (sep < 0) return null;

        String idPart = s.substring(0, sep).strip();
        // TEXT: strip leading whitespace (structural, after ||), preserve trailing (content)
        String textPart = s.substring(sep + 2);
        if (!textPart.isBlank()) textPart = textPart.stripLeading();

        // v1.1: strip :HASH suffix from idPart before digit validation
        String checksumPart = null;
        int colon = idPart.indexOf(':');
        if (colon >= 0) {
            checksumPart = idPart.substring(colon + 1);
            idPart = idPart.substring(0, colon);
        }

        // Validate ID is purely numeric after trimming (and after stripping :HASH)
        if (idPart.isEmpty() || !idPart.chars().allMatch(Character::isDigit)) {
            return null;
        }

        // Validate ID is not unreasonably large
        try {
            long idVal = Long.parseLong(idPart);
            if (idVal > Integer.MAX_VALUE) return null;
        } catch (NumberFormatException e) {
            return null;
        }

        // Reject nested tokens (spec §7: no nested tokens, checked on wire text)
        if (textPart.contains("[[")) return null;

        // Reconstruct the token with its original trailing TEXT whitespace.
        return (checksumPart != null ? idPart + ":" + checksumPart : idPart) + "||" + textPart;
    }

    /**
     * Find the {@code ||} separator position, skipping whitespace-aware.
     * Returns the index of the first {@code |}, or -1 if not found.
     * Escape-aware: {@code \]\]} and {@code \|\|} are escaped, not delimiters.
     */
    private static int findSeparator(String s) {
        for (int i = 0; i < s.length() - 1; i++) {
            if (s.charAt(i) == '|' && s.charAt(i + 1) == '|') {
                // Count consecutive backslashes — odd → \|\| is escaped, not a separator
                int bs = 0;
                for (int j = i - 1; j >= 0 && s.charAt(j) == '\\'; j--) bs++;
                if ((bs & 1) == 1) continue; // escaped, skip
                return i;
            }
            // If we hit ]] before ||, no separator
            if (s.charAt(i) == ']' && i + 1 < s.length() && s.charAt(i + 1) == ']') {
                int bs = 0;
                for (int j = i - 1; j >= 0 && s.charAt(j) == '\\'; j--) bs++;
                if ((bs & 1) == 1) continue; // \]\] is escaped, not a closing delimiter
                return -1;
            }
        }
        return -1;
    }

    /**
     * Flatten an accidentally nested token like {@code [[A:hashA||[[B:hashB||textB]]textA]]}
     * into {@code [[B:hashB||textB]][[A:hashA||textA]]}. Called when the parser detects
     * {@code [[} inside token content (AI sometimes nests tokens instead of sequencing them).
     *
     * @param rawContent the text between the outer {@code [[} and {@code ]]}
     * @return flattened wire-format string, or null if unrecoverable
     */
    public static String flattenNestedToken(String rawContent) {
        int sep = findSeparator(rawContent);
        if (sep < 0) return null;

        String idPart = rawContent.substring(0, sep);
        String textPart = rawContent.substring(sep + 2);

        // Find the nested [[ (must be after ||, not in ID)
        int nestOpen = textPart.indexOf("[[");
        if (nestOpen < 0) return null;

        // Flatten all direct children in one pass so siblings do not consume recursion depth.
        StringBuilder flattened = new StringBuilder();
        int textStart = 0;
        while (nestOpen >= 0) {
            NestedSpan child = findNestedSpan(textPart, nestOpen + 2, Integer.MAX_VALUE);
            if (child == null) return null;
            int nestClose = child.close();
            String nestedContent = textPart.substring(nestOpen + 2, nestClose);
            if (!nestedContent.contains("||")) return null;

            appendOuterText(flattened, idPart, textPart, textStart, nestOpen);
            flattened.append(textPart, nestOpen, nestClose + 2);
            textStart = nestClose + 2;
            nestOpen = textPart.indexOf("[[", textStart);
        }
        appendOuterText(flattened, idPart, textPart, textStart, textPart.length());
        return flattened.toString();
    }

    /** Finds the matching outer close and checks the nesting budget in the same scan. */
    static NestedSpan findNestedSpan(String text, int fromIndex, int maxDepth) {
        int depth = 1;
        boolean depthExceeded = false;
        for (int i = fromIndex; i < text.length() - 1; i++) {
            if (text.startsWith("[[", i)) {
                depth++;
                depthExceeded |= depth > maxDepth;
                i++;
            } else if (text.startsWith("]]", i) && !isEscaped(text, i)) {
                if (--depth == 0) return new NestedSpan(i, depthExceeded);
                i++;
            }
        }
        return null;
    }

    static boolean isEscaped(String text, int index) {
        int backslashes = 0;
        for (int i = index - 1; i >= 0 && text.charAt(i) == '\\'; i--) backslashes++;
        return (backslashes & 1) != 0;
    }

    record NestedSpan(int close, boolean depthExceeded) {}

    private static void appendOuterText(StringBuilder output, String id, String text, int start, int end) {
        if (start < end) {
            output.append("[[").append(id).append("||").append(text, start, end).append("]]");
        }
    }

    /**
     * Best-effort repair of a malformed token. Returns a repaired TspToken or null.
     *
     * <p>Repair attempts (in order):
     * <ol>
     *   <li>V1: whitespace tolerance</li>
     *   <li>If unrecoverable → null (caller treats as plain text)</li>
     * </ol>
     */
    public static TspToken tryRepair(String rawBetweenBrackets, Level level) {
        return switch (level) {
            case V0 -> null; // no repair, strict parsing only
            case V1 -> {
                String cleaned = recoverWhitespace(rawBetweenBrackets);
                if (cleaned == null) yield null;
                int pipe = cleaned.indexOf("||");
                String idPart = cleaned.substring(0, pipe);
                String wireText = cleaned.substring(pipe + 2);
                // v1.1: idPart 可能含 :HASH，拆出保留 checksum
                String checksum = null;
                int colon = idPart.indexOf(':');
                if (colon >= 0) {
                    checksum = idPart.substring(colon + 1);
                    idPart = idPart.substring(0, colon);
                }
                // v1.1: 非法 checksum -> 降级为 null（不阻塞解析，匹配 parseStrict 行为）
                if (checksum != null) {
                    if (checksum.isEmpty()) {
                        checksum = null;
                    } else if (!checksum.matches("[0-9a-fA-F]{1,8}")) {
                        checksum = null;  // 降级，不拒绝 token
                    }
                }
                int id = Integer.parseInt(idPart);
                // Unescape TEXT (reverse encoder escape of \]  and \\)
                String text = TspParser.unescapeText(wireText);
                yield new TspToken(id, text, checksum);
            }
        };
    }
}
