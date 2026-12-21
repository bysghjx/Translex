package top.iencand.translex.client.translate.cache;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import top.iencand.translex.client.translate.model.TranslationCacheEntry;
import top.iencand.translex.client.translate.model.StyledTextDocument;

import java.util.Objects;

/** Versioned persistent record with enough metadata to validate its request identity. */
public record TranslationRecord(int schemaVersion, TranslationCacheKey key,
                                TranslationCacheEntry translation, long createdAtMillis,
                                Boolean confirmedUnchanged) {
    public static final int SCHEMA_VERSION = 1;
    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();

    public TranslationRecord {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(translation, "translation");
        if (schemaVersion != SCHEMA_VERSION || createdAtMillis < 0
                || translation.template() == null || translation.template().isBlank()
                || !hasSameNumericPlaceholders(key.originalTemplate(), translation.template())
                || !key.protocol().equals(translation.format())
                || (!"SN".equals(key.protocol()) && (translation.tspChecksum() == null
                    || translation.tspChecksum() != key.tspChecksum()))) {
            throw new IllegalArgumentException("Invalid translation record");
        }
    }

    public static TranslationRecord create(TranslationCacheKey key, TranslationCacheEntry translation) {
        // Older batches sometimes returned the original on failure. Only a real
        // completed request can positively identify an intentionally unchanged name.
        return new TranslationRecord(SCHEMA_VERSION, key, translation, System.currentTimeMillis(),
                key.originalTemplate().equals(translation.template()) ? Boolean.TRUE : null);
    }

    public String toJson() { return GSON.toJson(this); }

    public static boolean hasSameNumericPlaceholders(String original, String translated) {
        return StyledTextDocument.hasSameNumericPlaceholders(original, translated);
    }

    /** Reject unknown versions and malformed metadata; never treat them as plain translated text. */
    public static TranslationRecord parse(String json) {
        if (json == null || json.isBlank()) return null;
        try {
            JsonObject root = JsonParser.parseString(json).getAsJsonObject();
            requireNumber(root, "schemaVersion");
            requireNumber(root, "createdAtMillis");
            if (root.has("confirmedUnchanged")) requireBoolean(root, "confirmedUnchanged");
            JsonObject key = root.getAsJsonObject("key");
            requireNumber(key, "keyVersion");
            requireNumber(key, "strategyVersion");
            for (String field : new String[]{"source", "targetLanguage", "protocol", "originalTemplate"}) {
                requireString(key, field);
            }
            for (String field : new String[]{"systemPrompt", "optionalUserPrompt"}) {
                if (key.has(field) && !key.get(field).isJsonNull()) requireString(key, field);
            }
            requireBoolean(key, "tspChecksum");
            JsonObject entry = root.getAsJsonObject("translation");
            requireString(entry, "format");
            requireString(entry, "template");
            if (!"SN".equals(entry.get("format").getAsString())) requireBoolean(entry, "tspChecksum");
            if (entry.has("registryHash")) requireString(entry, "registryHash");
            return GSON.fromJson(root, TranslationRecord.class);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static void requireString(JsonObject object, String name) {
        if (!object.getAsJsonPrimitive(name).isString()) throw new IllegalArgumentException(name);
    }

    private static void requireBoolean(JsonObject object, String name) {
        if (!object.getAsJsonPrimitive(name).isBoolean()) throw new IllegalArgumentException(name);
    }

    private static void requireNumber(JsonObject object, String name) {
        if (!object.getAsJsonPrimitive(name).isNumber()) throw new IllegalArgumentException(name);
        // Reject fractions and overflow rather than allowing Gson's integer coercion.
        long value = object.get(name).getAsBigDecimal().longValueExact();
        if (!"createdAtMillis".equals(name)) Math.toIntExact(value);
    }
}
