package top.iencand.translex.client.cloud;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import java.io.IOException;
import java.io.StringReader;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.DateTimeException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** Strict parser and validator for the version 1 public Cloud contract. */
public final class CloudProtocol {

    public static final int MAX_METADATA_BYTES = 1 << 20;
    public static final int MAX_PRESET_BYTES = 8 << 20;
    public static final int MAX_PRESETS = 256;

    private static final Pattern PRESET_ID = Pattern.compile("[a-z0-9_-]{1,64}");
    private static final Pattern SHA256 = Pattern.compile("[a-f0-9]{64}");

    private CloudProtocol() {
    }

    public static CloudModels.VersionInfo parseVersion(byte[] bytes) {
        JsonObject object = object(bytes, MAX_METADATA_BYTES);
        exactFields(object, Set.of(
                "latest", "minimumSupported", "recommended", "downloadUrl", "changelogUrl", "updatedAt"));
        return new CloudModels.VersionInfo(
                nonBlankString(object, "latest"),
                nonBlankString(object, "minimumSupported"),
                requiredBoolean(object, "recommended"),
                httpsUri(nonBlankString(object, "downloadUrl"), "downloadUrl"),
                httpsUri(nonBlankString(object, "changelogUrl"), "changelogUrl"),
                instant(nonBlankString(object, "updatedAt"), "updatedAt"));
    }

    public static CloudModels.Announcements parseAnnouncements(byte[] bytes) {
        JsonObject root = object(bytes, MAX_METADATA_BYTES);
        exactFields(root, Set.of("announcements"));
        JsonArray array = requiredArray(root, "announcements");
        List<CloudModels.Announcement> announcements = new ArrayList<>(array.size());
        Set<String> ids = new HashSet<>();
        for (JsonElement element : array) {
            JsonObject object = requiredObject(element, "announcement");
            fields(object,
                    Set.of("id", "level", "title", "message", "createdAt"),
                    Set.of("expiresAt"));
            String id = nonBlankString(object, "id");
            if (!ids.add(id)) {
                throw invalid("duplicate announcement id: " + id);
            }
            Instant createdAt = instant(nonBlankString(object, "createdAt"), "createdAt");
            Instant expiresAt = nullableInstant(object, "expiresAt");
            if (expiresAt != null && !expiresAt.isAfter(createdAt)) {
                throw invalid("expiresAt must be after createdAt");
            }
            announcements.add(new CloudModels.Announcement(
                    id,
                    level(nonBlankString(object, "level")),
                    nonBlankString(object, "title"),
                    nonBlankString(object, "message"),
                    createdAt,
                    expiresAt));
        }
        return new CloudModels.Announcements(announcements);
    }

    public static CloudModels.Manifest parseManifest(byte[] bytes) {
        JsonObject root = object(bytes, MAX_METADATA_BYTES);
        exactFields(root, Set.of("schemaVersion", "presets"));
        int schemaVersion = requiredInt(root, "schemaVersion");
        if (schemaVersion != 1) {
            throw invalid("unsupported manifest schemaVersion: " + schemaVersion);
        }
        JsonArray array = requiredArray(root, "presets");
        if (array.size() > MAX_PRESETS) {
            throw invalid("manifest has too many presets");
        }
        List<CloudModels.PresetEntry> entries = new ArrayList<>(array.size());
        Set<String> ids = new HashSet<>();
        for (JsonElement element : array) {
            JsonObject object = requiredObject(element, "preset entry");
            exactFields(object, Set.of("id", "version", "sha256", "size", "url"));
            String id = nonBlankString(object, "id");
            if (!PRESET_ID.matcher(id).matches() || id.equals("manifest") || !ids.add(id)) {
                throw invalid("invalid or duplicate preset id: " + id);
            }
            String sha256 = nonBlankString(object, "sha256");
            if (!SHA256.matcher(sha256).matches()) {
                throw invalid("invalid preset sha256: " + id);
            }
            long size = requiredLong(object, "size");
            if (size < 2 || size > MAX_PRESET_BYTES) {
                throw invalid("invalid preset size: " + id);
            }
            String url = nonBlankString(object, "url");
            if (!url.equals("/api/v1/presets/" + id)) {
                throw invalid("non-canonical preset URL: " + id);
            }
            entries.add(new CloudModels.PresetEntry(
                    id,
                    nonBlankString(object, "version"),
                    sha256,
                    size,
                    url));
        }
        return new CloudModels.Manifest(schemaVersion, entries);
    }

    public static CloudModels.PresetData parsePreset(
            byte[] bytes,
            CloudModels.PresetEntry entry,
            String responseSha256) {
        if (bytes.length != entry.size()) {
            throw invalid("preset size does not match manifest: " + entry.id());
        }
        String actualSha256 = sha256(bytes);
        if (!actualSha256.equals(entry.sha256())) {
            throw invalid("preset digest does not match manifest: " + entry.id());
        }
        if (responseSha256 == null || !actualSha256.equals(responseSha256)) {
            throw invalid("preset digest does not match response header: " + entry.id());
        }
        JsonObject root = object(bytes, MAX_PRESET_BYTES);
        Map<String, List<String>> items = new LinkedHashMap<>();
        for (Map.Entry<String, JsonElement> item : root.entrySet()) {
            if (item.getKey().isEmpty()) {
                throw invalid("preset item key cannot be empty");
            }
            if (!item.getValue().isJsonArray()) {
                throw invalid("preset item value must be a string array: " + item.getKey());
            }
            List<String> lines = new ArrayList<>();
            for (JsonElement line : item.getValue().getAsJsonArray()) {
                if (!line.isJsonPrimitive() || !line.getAsJsonPrimitive().isString()) {
                    throw invalid("preset lines must be strings: " + item.getKey());
                }
                lines.add(line.getAsString());
            }
            items.put(item.getKey(), lines);
        }
        return new CloudModels.PresetData(items);
    }

    public static String sha256(byte[] bytes) {
        try {
            return java.util.HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    private static JsonObject object(byte[] bytes, int maximumBytes) {
        if (bytes == null || bytes.length == 0 || bytes.length > maximumBytes) {
            throw invalid("JSON payload size is invalid");
        }
        String json = decodeUtf8(bytes);
        rejectDuplicateKeys(json);
        try {
            JsonElement parsed = JsonParser.parseString(json);
            return requiredObject(parsed, "root");
        } catch (RuntimeException exception) {
            throw invalid("invalid JSON", exception);
        }
    }

    private static String decodeUtf8(byte[] bytes) {
        try {
            return StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes))
                    .toString();
        } catch (CharacterCodingException exception) {
            throw invalid("payload is not valid UTF-8", exception);
        }
    }

    private static void rejectDuplicateKeys(String json) {
        try (JsonReader reader = new JsonReader(new StringReader(json))) {
            scanValue(reader);
            if (reader.peek() != JsonToken.END_DOCUMENT) {
                throw invalid("trailing JSON value");
            }
        } catch (IOException | IllegalStateException exception) {
            if (exception instanceof IllegalArgumentException illegalArgumentException) {
                throw illegalArgumentException;
            }
            throw invalid("invalid JSON stream", exception);
        }
    }

    private static void scanValue(JsonReader reader) throws IOException {
        switch (reader.peek()) {
            case BEGIN_OBJECT -> {
                reader.beginObject();
                Set<String> names = new HashSet<>();
                while (reader.hasNext()) {
                    String name = reader.nextName();
                    if (!names.add(name)) {
                        throw invalid("duplicate JSON key: " + name);
                    }
                    scanValue(reader);
                }
                reader.endObject();
            }
            case BEGIN_ARRAY -> {
                reader.beginArray();
                while (reader.hasNext()) {
                    scanValue(reader);
                }
                reader.endArray();
            }
            case STRING -> reader.nextString();
            case NUMBER -> reader.nextString();
            case BOOLEAN -> reader.nextBoolean();
            case NULL -> reader.nextNull();
            default -> throw invalid("unexpected JSON token: " + reader.peek());
        }
    }

    private static void exactFields(JsonObject object, Set<String> expected) {
        if (!object.keySet().equals(expected)) {
            throw invalid("unexpected or missing fields: " + object.keySet());
        }
    }

    private static void fields(JsonObject object, Set<String> required, Set<String> optional) {
        if (!object.keySet().containsAll(required)) {
            throw invalid("missing required fields: " + object.keySet());
        }
        Set<String> allowed = new HashSet<>(required);
        allowed.addAll(optional);
        if (!allowed.containsAll(object.keySet())) {
            throw invalid("unexpected fields: " + object.keySet());
        }
    }

    private static JsonObject requiredObject(JsonElement element, String field) {
        if (element == null || !element.isJsonObject()) {
            throw invalid(field + " must be an object");
        }
        return element.getAsJsonObject();
    }

    private static JsonArray requiredArray(JsonObject object, String field) {
        JsonElement element = object.get(field);
        if (element == null || !element.isJsonArray()) {
            throw invalid(field + " must be an array");
        }
        return element.getAsJsonArray();
    }

    private static String nonBlankString(JsonObject object, String field) {
        JsonElement element = object.get(field);
        if (element == null || !element.isJsonPrimitive()
                || !element.getAsJsonPrimitive().isString()
                || element.getAsString().isBlank()) {
            throw invalid(field + " must be a non-blank string");
        }
        return element.getAsString();
    }

    private static boolean requiredBoolean(JsonObject object, String field) {
        JsonElement element = object.get(field);
        if (element == null || !element.isJsonPrimitive()
                || !element.getAsJsonPrimitive().isBoolean()) {
            throw invalid(field + " must be a boolean");
        }
        return element.getAsBoolean();
    }

    private static int requiredInt(JsonObject object, String field) {
        long value = requiredLong(object, field);
        if (value < Integer.MIN_VALUE || value > Integer.MAX_VALUE) {
            throw invalid(field + " is outside the integer range");
        }
        return (int) value;
    }

    private static long requiredLong(JsonObject object, String field) {
        JsonElement element = object.get(field);
        if (element == null || !element.isJsonPrimitive()
                || !element.getAsJsonPrimitive().isNumber()) {
            throw invalid(field + " must be an integer");
        }
        String raw = element.getAsString();
        if (!raw.matches("-?(0|[1-9][0-9]*)")) {
            throw invalid(field + " must be an integer");
        }
        try {
            return Long.parseLong(raw);
        } catch (NumberFormatException exception) {
            throw invalid(field + " is outside the long range", exception);
        }
    }

    private static Instant nullableInstant(JsonObject object, String field) {
        JsonElement element = object.get(field);
        if (element == null || element.isJsonNull()) {
            return null;
        }
        if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString()) {
            throw invalid(field + " must be a timestamp or null");
        }
        return instant(element.getAsString(), field);
    }

    private static Instant instant(String value, String field) {
        try {
            return Instant.parse(value);
        } catch (DateTimeException exception) {
            throw invalid(field + " must be an RFC 3339 timestamp", exception);
        }
    }

    private static URI httpsUri(String value, String field) {
        try {
            URI uri = new URI(value);
            if (!"https".equalsIgnoreCase(uri.getScheme())
                    || uri.getHost() == null
                    || uri.getHost().isBlank()
                    || uri.getUserInfo() != null) {
                throw invalid(field + " must be an HTTPS URL without user info");
            }
            return uri;
        } catch (URISyntaxException exception) {
            throw invalid(field + " is not a valid URI", exception);
        }
    }

    private static CloudModels.Level level(String value) {
        return switch (value.toLowerCase(Locale.ROOT)) {
            case "info" -> CloudModels.Level.INFO;
            case "warning" -> CloudModels.Level.WARNING;
            case "error" -> CloudModels.Level.ERROR;
            default -> throw invalid("invalid announcement level: " + value);
        };
    }

    private static IllegalArgumentException invalid(String message) {
        return new IllegalArgumentException(message);
    }

    private static IllegalArgumentException invalid(String message, Throwable cause) {
        return new IllegalArgumentException(message, cause);
    }
}
