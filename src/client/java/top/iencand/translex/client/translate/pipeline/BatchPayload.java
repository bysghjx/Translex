package top.iencand.translex.client.translate.pipeline;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import java.util.List;
import java.util.Map;
import org.slf4j.LoggerFactory;
import top.iencand.translex.client.translate.RequestRows;
import top.iencand.translex.client.translate.TranslationParser;
import top.iencand.translex.client.translate.TranslationRequestContext;
import top.iencand.translex.client.translate.cache.TranslationSource;

/** Both directions of the wire protocol. Never owns UI state, active requests or retry timers. */
record BatchPayload(String prompt, String json, LabelWirePlan labels) {
    private static final Gson JSON = new GsonBuilder().disableHtmlEscaping().create();

    static BatchPayload encode(List<String> templates, TranslationRequestContext context, TranslationSource compactSource) {
        var plan = compactSource == null ? null : LabelWirePlan.prepare(compactSource, context, templates);
        JsonObject body = new JsonObject();
        for (int i = 0; i < templates.size(); i++) {
            body.addProperty(Integer.toString(i), plan == null ? templates.get(i) : plan.rows().get(i).text());
        }
        return new BatchPayload(plan == null ? context.systemPrompt() : plan.prompt(), JSON.toJson(body), plan);
    }

    /** A retry may shrink the dictionary, but never changes the original row's style metadata. */
    LabelWirePlan selectedLabels(RequestRows rows) {
        if (labels == null || rows == null || rows.size() == labels.rows().size()) return labels;
        return new LabelWirePlan(labels.prompt(), rows.select(labels.rows()));
    }

    static Map<Integer, String> decode(String raw, int size, LabelWirePlan plan) throws TranslationParser.ParseException {
        var parser = new TranslationParser();
        if (plan != null) return parser.parseRawDict(raw, size);
        try {
            var values = parser.parseDict(raw, size);
            if (values.keySet().stream().anyMatch(i -> i < 0 || i >= size)) {
                LoggerFactory.getLogger(BatchPayload.class).warn("Unexpected reply indices, expected {} rows", size);
                return Map.of();
            }
            return values;
        } catch (TranslationParser.ParseException e) {
            LoggerFactory.getLogger(BatchPayload.class).warn("Invalid batch dictionary ({} chars)", raw == null ? 0 : raw.length());
            return Map.of();
        }
    }

    static String restore(LabelWirePlan plan, int index, String text) {
        return plan == null ? text : plan.rows().get(index).restore(text);
    }
}
