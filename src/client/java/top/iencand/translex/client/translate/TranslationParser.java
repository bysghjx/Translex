package top.iencand.translex.client.translate;

import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import top.iencand.translex.client.util.I18nHelper;

import java.io.IOException;
import java.io.StringReader;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Pattern;

/** Indexed replies may omit keys. Positional arrays must account for every input. */
public class TranslationParser {
    private static final Pattern INDEX = Pattern.compile("0|[1-9][0-9]*");
    private static final Pattern FENCE = Pattern.compile("(?is)```(?:json)?\\s*([\\[{].*?[\\]}])\\s*```");
    // Match complete quoted strings first so {0:...} in a translation stays untouched.
    private static final Pattern NUMERIC_KEY =
            Pattern.compile("\"(?:[^\"\\\\]++|\\\\.)*+\"|([,{]\\s*)([0-9]+)(?=\\s*:)");

    public Map<Integer, String> parseDict(String rawResponse, int expectedSize) throws ParseException {
        return parse(rawResponse, expectedSize, false);
    }

    /** Validate compact replies before cleanup can hide extra whitespace, colour codes or escapes. */
    public Map<Integer, String> parseRawDict(String rawResponse, int expectedSize) throws ParseException {
        return parse(rawResponse, expectedSize, true);
    }

    private Map<Integer, String> parse(String rawResponse, int expectedSize, boolean raw) throws ParseException {
        if (rawResponse == null || rawResponse.isBlank()) {
            throw new ParseException(I18nHelper.translate("translex.error.parse.empty"));
        }
        String json = raw ? rawResponse.strip() : rawResponse.replaceAll("(?i)§[0-9a-fk-or]", "").strip();
        var fenced = FENCE.matcher(json);
        if (!json.startsWith("{") && !json.startsWith("[") && fenced.find()) {
            json = fenced.group(1);
        }
        if (json.startsWith("{")) {
            json = NUMERIC_KEY.matcher(json).replaceAll(match -> java.util.regex.Matcher.quoteReplacement(
                    match.group(2) == null ? match.group() : match.group(1) + "\"" + match.group(2) + "\""));
        }
        Map<Integer, String> result = new LinkedHashMap<>();
        try (var reader = new JsonReader(new StringReader(json))) {
            if (reader.peek() == JsonToken.BEGIN_ARRAY) {
                reader.beginArray();
                while (reader.hasNext()) {
                    if (result.size() >= expectedSize || reader.peek() != JsonToken.STRING) {
                        throw new IOException("Ambiguous array reply");
                    }
                    result.put(result.size(), raw ? reader.nextString() : TranslationPostProcessor.clean(reader.nextString()));
                }
                reader.endArray();
                if (result.size() != expectedSize) throw new IOException("Incomplete array reply");
            } else {
                reader.beginObject();
                while (reader.hasNext()) {
                    String name = reader.nextName();
                    if (!INDEX.matcher(name).matches()) throw new IOException("Invalid reply index");
                    int index = Integer.parseInt(name);
                    if (raw && index >= expectedSize) throw new IOException("Unexpected label index");
                    if (result.containsKey(index)) throw new IOException("Duplicate reply index");
                    if (reader.peek() == JsonToken.STRING) {
                        result.put(index, raw ? reader.nextString() : TranslationPostProcessor.clean(reader.nextString()));
                    } else {
                        reader.skipValue();
                        result.put(index, null);
                    }
                }
                reader.endObject();
                result.values().removeIf(java.util.Objects::isNull);
            }
            if (reader.peek() != JsonToken.END_DOCUMENT) throw new IOException("Trailing JSON");
            return result;
        } catch (IOException | IllegalStateException | NumberFormatException invalid) {
            throw new ParseException(I18nHelper.translate("translex.error.parse.json_format"), invalid);
        }
    }

    public static class ParseException extends Exception {
        public ParseException(String message) { super(message); }
        public ParseException(String message, Throwable cause) { super(message, cause); }
    }
}
