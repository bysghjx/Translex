package top.iencand.translex.client.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.List;

/** Three-way merge for long-lived editors. Only opaque field versions leave the client. */
final class ConfigEdits {
    private static final Gson JSON = new GsonBuilder().serializeNulls().create();
    private static final List<String> CONNECTION = List.of("provider", "apiUrl", "modelName",
            "apiKey", "maxTokens", "anthropicVersion", "activePreset", "presets");
    private static final List<String> OTHER_RUNES = List.of("hideOtherSkyBlockRunes", "filterOtherRunesById", "hiddenOtherRunes");
    private static final SecretKeySpec SESSION_KEY =
            new SecretKeySpec(new SecureRandom().generateSeed(32), "HmacSHA256");

    private ConfigEdits() {}

    // Keep endpoint, credentials and preset edits atomic, even if different fields changed.
    private static JsonObject fields(ModConfig config) {
        JsonObject fields = JSON.toJsonTree(config).getAsJsonObject();
        JsonObject connection = new JsonObject();
        for (String name : CONNECTION) connection.add(name, fields.remove(name));
        fields.add("connection", connection);
        // Never combine a stale list from one editor with a different filter mode from another.
        JsonObject otherRunes = new JsonObject();
        for (String name : OTHER_RUNES) otherRunes.add(name, fields.remove(name));
        fields.add("otherRuneFilter", otherRunes);
        return fields;
    }

    // Session-local tags allow multiple browser tabs without keeping old credentials on the server.
    static JsonObject versions(ModConfig config) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(SESSION_KEY);
            JsonObject tags = new JsonObject();
            fields(config).entrySet().forEach(entry -> {
                String value = entry.getKey() + "=" + entry.getValue();
                tags.addProperty(entry.getKey(), Base64.getUrlEncoder().withoutPadding()
                        .encodeToString(mac.doFinal(value.getBytes(StandardCharsets.UTF_8))));
            });
            return tags;
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Returns null on conflict. Called under ModConfig's commit lock. */
    static ModConfig merge(ModConfig base, ModConfig edited, ModConfig latest, JsonObject expected) {
        JsonObject original = fields(base);
        JsonObject changes = fields(edited);
        JsonObject merged = fields(latest);
        JsonObject versions = expected == null ? null : versions(latest);
        for (String name : changes.keySet()) {
            JsonElement value = changes.get(name);
            if (value.equals(original.get(name)) || value.equals(merged.get(name))) continue;
            if (!original.get(name).equals(merged.get(name))
                    || (expected != null && !versions.get(name).equals(expected.get(name)))) {
                return null;
            }
            merged.add(name, value);
        }
        JsonObject connection = merged.remove("connection").getAsJsonObject();
        for (String name : CONNECTION) merged.add(name, connection.get(name));
        JsonObject otherRunes = merged.remove("otherRuneFilter").getAsJsonObject();
        for (String name : OTHER_RUNES) merged.add(name, otherRunes.get(name));
        return JSON.fromJson(merged, ModConfig.class);
    }
}
