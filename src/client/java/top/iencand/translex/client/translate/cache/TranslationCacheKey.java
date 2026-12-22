package top.iencand.translex.client.translate.cache;

import top.iencand.translex.client.translate.TranslationRequestContext;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import java.util.Objects;

/** Immutable request identity; credentials, connection addresses and render-time values are excluded. */
public record TranslationCacheKey(
        int keyVersion, TranslationSource source, String targetLanguage, int strategyVersion,
        String protocol, boolean tspChecksum, String originalTemplate,
        String systemPrompt, String optionalUserPrompt) {
    public static final int KEY_VERSION = 1;
    public static final int STRATEGY_VERSION = 1;
    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();

    public TranslationCacheKey {
        Objects.requireNonNull(source, "source");
        if (keyVersion != KEY_VERSION || strategyVersion != STRATEGY_VERSION) {
            throw new IllegalArgumentException("Unsupported translation key version");
        }
        if (targetLanguage == null || targetLanguage.isBlank()
                || originalTemplate == null || originalTemplate.isBlank()) {
            throw new IllegalArgumentException("Language and original template are required");
        }
        if (!"TSP".equals(protocol) && !"HYBRID".equals(protocol) && !"SN".equals(protocol)) {
            throw new IllegalArgumentException("Unsupported cache protocol");
        }
        if ("SN".equals(protocol) && tspChecksum) {
            throw new IllegalArgumentException("SN does not use a checksum");
        }
    }

    public static TranslationCacheKey fromRequest(TranslationSource source, String encodedTemplate,
                                                   String effectiveProtocol, TranslationRequestContext context) {
        return new TranslationCacheKey(KEY_VERSION, source, context.targetLanguage(), STRATEGY_VERSION,
                effectiveProtocol, !"SN".equals(effectiveProtocol) && context.tspChecksum(),
                encodedTemplate, context.systemPrompt(), context.optionalUserPrompt());
    }

    /** A label gate and the actual lookup share one serialization of the exact same identity. */
    public final class Prepared {
        private final String storage = storageKey();
        private Prepared() {}
        public TranslationCacheKey key() { return TranslationCacheKey.this; }
        public String storage() { return storage; }
    }

    public Prepared prepare() { return new Prepared(); }

    /** Fixed-order JSON fields preserve exact identity without hashes or ambiguous delimiters. */
    public String storageKey() {
        JsonArray fields = new JsonArray();
        fields.add(targetLanguage);
        fields.add(strategyVersion);
        fields.add(protocol);
        fields.add(tspChecksum);
        fields.add(originalTemplate);
        fields.add(systemPrompt);
        fields.add(optionalUserPrompt);
        return "translex:v" + keyVersion + ":" + source.namespace() + ":" + GSON.toJson(fields);
    }
}
