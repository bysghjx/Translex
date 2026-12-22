package top.iencand.translex.client.translate.pipeline;

import top.iencand.translex.client.translate.TranslationPrompts;
import top.iencand.translex.client.translate.TranslationRequestContext;
import top.iencand.translex.client.translate.cache.TranslationSource;
import tsp.TspParser;
import tsp.TspToken;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/** Short labels only. All cache keys and caller-visible results still use the full, original protocol. */
record LabelWirePlan(String prompt, List<Row> rows) {
    private static final Pattern HEALTH = Pattern.compile("\\{[0-9]+}/\\{[0-9]+}[❤♥]");
    private static final Pattern LEVEL = Pattern.compile("^\\[Lv(\\{[0-9]+})] ");
    private static final Pattern NAME = Pattern.compile("[A-Za-z][A-Za-z'’.-]*(?: [A-Za-z][A-Za-z'’.-]*)*");
    private static final Pattern SLOT = Pattern.compile("\\{[0-9]+}");
    private static final Pattern RESERVED = Pattern.compile("[\\[\\]{}<>|\\\\§\\p{Cc}\\p{Cf}]");

    /** Immutable, per-subscriber metadata. The HTTP layer can share a reply without sharing any styles. */
    record Row(String text, String prefix, String suffix, TspToken wrapper, String extra) {
        String restore(String answer) {
            if (answer == null || answer.isBlank() || !answer.equals(answer.strip()) || answer.length() > 256
                    || answer.startsWith("/") || answer.startsWith("`") || answer.startsWith("\"")) return null;
            String body = SLOT.matcher(answer).replaceAll("");
            if (RESERVED.matcher(body).find() || !body.codePoints().anyMatch(Character::isLetter)
                    || (!suffix.isEmpty() && body.codePoints().anyMatch(Character::isDigit))
                    || !slots(text).equals(slots(answer))) return null;
            String result = prefix + answer + suffix;
            if (wrapper != null) result = new TspToken(wrapper.id(), result, wrapper.checksum()).toWire();
            return result + extra;
        }
        private static List<String> slots(String s) {
            return SLOT.matcher(s).results().map(m -> m.group()).toList();
        }
    }

    static LabelWirePlan prepare(TranslationSource source, TranslationRequestContext context, List<String> texts) {
        if (source != TranslationSource.BOSSBAR_TITLE && source != TranslationSource.ENTITY_NAME) return null;
        if (!"HYBRID".equals(context.protocolId()) || !context.tspChecksum() || context.simulated()
                || (context.optionalUserPrompt() != null && !context.optionalUserPrompt().isBlank())
                || !TranslationPrompts.usesChineseTerms(context.targetLanguage())) return null;

        var rows = new ArrayList<Row>(texts.size());
        boolean placeholders = false;
        for (String original : texts) {
            Row row = peel(original);
            if (row == null) return null; // Never split a mixed-format batch into extra requests.
            rows.add(row);
            placeholders |= row.text().contains("{");
        }
        String prompt = TranslationPrompts.shortLabelPrompt(context, source == TranslationSource.BOSSBAR_TITLE, placeholders);
        return prompt == null ? null : new LabelWirePlan(prompt, List.copyOf(rows));
    }

    private static Row peel(String original) {
        if (original == null || original.isBlank() || original.length() > 256) return null;
        String text = original, prefix = "", suffix = "", extra = "";
        TspToken wrapper = null;
        if (original.startsWith("[[")) {
            var parsed = new TspParser().parse(original);
            var tokens = parsed.tokens();
            if (parsed.hasErrors() || tokens.size() != parsed.elements().size() || tokens.isEmpty() || tokens.size() > 2
                    || tokens.stream().anyMatch(t -> t.checksum() == null)) return null;
            wrapper = tokens.getFirst();
            text = wrapper.text();
            if (tokens.size() == 2) {
                // Only the completely numeric health block may have a separate colour.
                if (!text.endsWith(" ") || !HEALTH.matcher(tokens.getLast().text()).matches()) return null;
                extra = tokens.getLast().toWire();
                suffix = " ";
                text = text.substring(0, text.length() - 1);
            }
            if (!(wrapper.toWire() + extra).equals(original)) return null;
        }
        if (extra.isEmpty()) {
            int sep = text.lastIndexOf(' ');
            if (sep > 0 && HEALTH.matcher(text.substring(sep + 1)).matches()) {
                suffix = text.substring(sep);
                text = text.substring(0, sep);
            }
        }
        if (text.startsWith("⚔ ")) {
            prefix = "⚔ ";
            text = text.substring(2);
        }
        var level = LEVEL.matcher(text);
        if (level.find()) {
            prefix += "[等级" + level.group(1) + "] ";
            text = text.substring(level.end());
        }
        // A trailing duration can affect grammar. Leave that placeholder in the translated phrase.
        int tail = text.lastIndexOf(' ');
        String name = tail > 0 && SLOT.matcher(text.substring(tail + 1)).matches() ? text.substring(0, tail) : text;
        if (!NAME.matcher(name).matches()) return null;
        return new Row(text, prefix, suffix, wrapper, extra);
    }
}
