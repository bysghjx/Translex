package top.iencand.translex.client.web;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import top.iencand.translex.client.shaft.ShaftConfig;
import top.iencand.translex.client.shaft.ShaftField;

import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/** Build the browser form from the same option order, bounds and translations as the game. */
final class ShaftEditorSchema {
    static final JsonObject DATA = build();

    private static JsonObject build() {
        var gson = new Gson();
        JsonObject schema = new JsonObject();
        JsonArray groups = new JsonArray();
        for (var group : ShaftConfig.Group.values()) {
            JsonObject section = new JsonObject();
            section.addProperty("id", group.name());
            section.add("features", gson.toJsonTree(Arrays.stream(ShaftConfig.Feature.values())
                    .filter(f -> f.group == group).toList()));
            section.add("fields", gson.toJsonTree(ShaftField.ALL.stream().filter(f -> f.group() == group).toList()));
            groups.add(section);
        }
        schema.add("groups", groups);
        schema.add("zh", strings("zh_cn"));
        schema.add("en", strings("en_us"));
        return schema;
    }

    private static JsonObject strings(String locale) {
        var strings = new JsonObject();
        String path = "/assets/translex/lang/" + locale + ".json";
        try (var input = ShaftEditorSchema.class.getResourceAsStream(path)) {
            if (input == null) return strings;
            var reader = new InputStreamReader(input, StandardCharsets.UTF_8);
            JsonParser.parseReader(reader).getAsJsonObject().entrySet().forEach(entry -> {
                String key = entry.getKey();
                if (key.startsWith("translex.config.") && key.contains(".shaft.")) {
                    strings.add(key.substring("translex.config.".length()).replace(".shaft.", "."), entry.getValue());
                } else if (key.startsWith("translex.shaft.")) {
                    strings.add(key.substring("translex.shaft.".length()), entry.getValue());
                }
            });
        } catch (IOException | RuntimeException invalidBundle) {
            // Never keep a broken translation bundle from opening the rest of the configuration.
            return new JsonObject();
        }
        return strings;
    }

    private ShaftEditorSchema() {}
}
