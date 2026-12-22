package top.iencand.translex.client.config;

import top.iencand.translex.client.shaft.ShaftConfig;
import top.iencand.translex.client.rune.RunePart;
import top.iencand.translex.client.rune.RuneBindings;
import top.iencand.translex.client.rune.OtherRuneFilter;
import com.google.gson.Gson;
import com.moandjiezana.toml.Toml;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import top.iencand.translex.client.config.ModConfig.Preset;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;

/** Reads and verifies independent snapshots. Only ModConfig publishes them. */
final class ConfigFileStore {
    private static final Logger LOGGER = LoggerFactory.getLogger("TranslexConfig");
    private static final Gson GSON = new Gson();
    private final Path target;
    private final LocalSecretStore secrets;

    ConfigFileStore(Path target, LocalSecretStore secrets) {
        this.target = target;
        this.secrets = secrets;
    }

    ModConfig read() throws IOException {
        // A read error (including a missing local key) must never cause a write.
        if (!Files.notExists(target)) return decode(target);
        Path legacy = target.resolveSibling("config.json");
        if (Files.notExists(legacy)) {
            ModConfig initial = ModConfig.defaults();
            write(initial);
            return initial;
        }
        ModConfig migrated = GSON.fromJson(Files.readString(legacy), ModConfig.class);
        if (migrated == null) throw new IOException("Empty legacy configuration");
        migrated.apiKey = secrets.decrypt(migrated.apiKey);
        if (migrated.presets == null || migrated.presets.isEmpty()) migrated.presets = ModConfig.builtinPresets();
        for (Preset p : migrated.presets) p.apiKey = secrets.decrypt(p.apiKey);
        ModConfig.validateAndNormalize(migrated);
        write(migrated);
        try {
            Files.move(legacy, legacy.resolveSibling("config.json.bak"));
        } catch (IOException e) {
            LOGGER.warn("Keeping the existing JSON configuration after successful migration.");
        }
        return migrated;
    }

    private ModConfig decode(Path source) throws IOException {
        Toml toml = new Toml().read(Files.readString(source));
        if (toml.isEmpty()) throw new IOException("Empty TOML configuration");
        ModConfig next = new ModConfig();
        next.apiKey = secrets.decrypt(toml.getString("apiKey", next.apiKey));
        next.apiUrl = toml.getString("apiUrl", next.apiUrl);
        next.modelName = toml.getString("modelName", next.modelName);
        next.provider = toml.getString("provider", next.provider);
        next.styleProtocol = toml.getString("styleProtocol", next.styleProtocol);
        next.maxTokens = Math.toIntExact(toml.getLong("maxTokens", (long) next.maxTokens));
        next.anthropicVersion = toml.getString("anthropicVersion", next.anthropicVersion);
        next.temperature = toml.getDouble("temperature", next.temperature);
        next.structuredOutput = toml.getBoolean("structuredOutput", next.structuredOutput);
        next.activePreset = toml.getString("activePreset", next.activePreset);
        next.presets = toml.contains("presets") ? readPresets(toml) : ModConfig.builtinPresets();
        next.targetLanguage = toml.getString("targetLanguage", next.targetLanguage);
        next.userChatPrompt = toml.getString("userChatPrompt", next.userChatPrompt);
        next.userItemPrompt = toml.getString("userItemPrompt", next.userItemPrompt);
        next.properNounMode = toml.getString("properNounMode", next.properNounMode);
        // translationMode: new string field, with backward compat for old boolean enableMessageIdSystem
        if (toml.contains("translationMode")) {
            next.translationMode = toml.getString("translationMode", next.translationMode);
        } else if (toml.contains("enableMessageIdSystem")) {
            boolean old = toml.getBoolean("enableMessageIdSystem", true);
            next.translationMode = old ? "message_id" : "text";
        }
        next.enableCachePersistence = toml.getBoolean("enableCachePersistence", next.enableCachePersistence);
        next.enablePeriodicSave = toml.getBoolean("enablePeriodicSave", next.enablePeriodicSave);
        next.periodicSaveInterval = ModConfig.clampPeriodicSaveInterval(
                toml.getLong("periodicSaveInterval", (long) next.periodicSaveInterval));
        next.cacheMaxEntries = Math.toIntExact(toml.getLong("cacheMaxEntries", (long) next.cacheMaxEntries));
        next.backgroundInputTokensPerMinute = Math.toIntExact(toml.getLong("backgroundInputTokensPerMinute", 0L));
        next.enableChatCompact = toml.getBoolean("enableChatCompact", next.enableChatCompact);
        next.compactTimeSeconds = Math.toIntExact(toml.getLong("compactTimeSeconds", (long) next.compactTimeSeconds));
        next.compactColorCode = toml.getString("compactColorCode", next.compactColorCode);
        next.buttonStyle = toml.getString("buttonStyle", next.buttonStyle);
        next.enableTranslateButton = toml.getBoolean("enableTranslateButton", next.enableTranslateButton);
        next.chatCopyTrigger = toml.getString("chatCopyTrigger", next.chatCopyTrigger);
        next.chatCopyKeepName = toml.getBoolean("chatCopyKeepName", next.chatCopyKeepName);
        next.chatCopyKeepCount = toml.getBoolean("chatCopyKeepCount", next.chatCopyKeepCount);
        next.chatCopyKeepButton = toml.getBoolean("chatCopyKeepButton", next.chatCopyKeepButton);
        next.outputMode = toml.getString("outputMode", next.outputMode);
        next.debug = toml.getBoolean("debug", next.debug);
        next.ravengardMode = toml.getBoolean("ravengardMode", next.ravengardMode);
        next.enableScreenTranslation = toml.getBoolean(
                "enableScreenTranslation", next.enableScreenTranslation);
        next.enableEntityTranslation = toml.getBoolean(
                "enableEntityTranslation", next.enableEntityTranslation);
        next.enableBossBarTranslation = toml.getBoolean(
                "enableBossBarTranslation", next.enableBossBarTranslation);
        next.enableNpcTranslation = toml.getBoolean("enableNpcTranslation", next.enableNpcTranslation);
        next.hideOwnSkyBlockRunes = toml.getBoolean("hideOwnSkyBlockRunes", next.hideOwnSkyBlockRunes);
        next.hideOtherSkyBlockRunes = toml.getBoolean("hideOtherSkyBlockRunes", next.hideOtherSkyBlockRunes);
        next.filterOtherRunesById = toml.getBoolean("filterOtherRunesById", next.filterOtherRunesById);
        if (toml.contains("hiddenOtherRunes")) {
            List<?> hidden = toml.getList("hiddenOtherRunes");
            if (hidden == null || hidden.size() > OtherRuneFilter.MAX_IDS) throw new IllegalArgumentException("Invalid rune selection");
            for (Object value : hidden) {
                if (!(value instanceof String id)) throw new IllegalArgumentException("Expected a rune ID");
                next.hiddenOtherRunes.add(OtherRuneFilter.normalize(id));
            }
        }
        next.replaceBoundRunes = toml.getBoolean("replaceBoundRunes", next.replaceBoundRunes);
        next.enableConfigShortcut = toml.getBoolean(
                "enableConfigShortcut", next.enableConfigShortcut);
        String hints = toml.getString("itemHintMode", "auto");
        next.itemHintMode = List.of("auto", "always", "off").contains(hints) ? hints : "auto";
        next.enableCloudMetadataSync = toml.getBoolean(
                "enableCloudMetadataSync", next.enableCloudMetadataSync);
        next.enableCloudPresetPackages = toml.getBoolean(
                "enableCloudPresetPackages", next.enableCloudPresetPackages);
        next.enableCloudNotices = toml.getBoolean(
                "enableCloudNotices", next.enableCloudNotices);
        List<?> cloudPresetIds = toml.getList("enabledCloudPresetIds");
        if (cloudPresetIds != null) {
            List<String> validIds = new ArrayList<>();
            for (Object value : cloudPresetIds) {
                if (value instanceof String id && ModConfig.CLOUD_PRESET_ID.matcher(id).matches()
                        && !"manifest".equals(id) && !validIds.contains(id)) {
                    validIds.add(id);
                }
                if (validIds.size() == 256) break;
            }
            next.enabledCloudPresetIds = validIds;
        }
        next.tspChecksum = toml.getBoolean("tspChecksum", next.tspChecksum);

        if (toml.contains("itemRunes")) {
            var table = toml.getTable("itemRunes");
            if (table == null) throw new IOException("Invalid item runes table");
            table.toMap().forEach((key, value) -> {
                if (!(value instanceof String style)) throw new IllegalArgumentException("Invalid item rune appearance");
                RuneBindings.set(next.itemRunes, key, style);
            });
        }
        if (toml.contains("localRunes")) {
            var table = toml.getTable("localRunes");
            if (table == null) throw new IOException("Invalid local runes table");
            table.toMap().forEach((key, value) -> {
                if (!(value instanceof String style)) throw new IllegalArgumentException("Invalid rune appearance");
                RunePart.forKey(key).set(next.localRunes, style);
            });
        }
        if (toml.contains("shaft")) {
            var table = toml.getTable("shaft");
            if (table == null) throw new IOException("Invalid ShaftComm table");
            next.shaft = ShaftConfig.read(GSON.toJsonTree(table.toMap()).getAsJsonObject());
        }
        ModConfig.validateAndNormalize(next);
        return next;
    }

    private List<Preset> readPresets(Toml toml) {
        List<Preset> result = new ArrayList<>();
        List<Toml> tables = toml.getTables("presets");
        if (tables != null) {
            for (Toml t : tables) {
                Preset p = new Preset();
                p.name = t.getString("name", "");
                p.provider = t.getString("provider", "openai");
                p.apiUrl = t.getString("apiUrl", "");
                p.apiKey = secrets.decrypt(t.getString("apiKey", ""));
                p.model = t.getString("model", "");
                p.maxTokens = Math.toIntExact(t.getLong("maxTokens", 4096L));
                p.anthropicVersion = t.getString("anthropicVersion", "2023-06-01");
                result.add(p);
            }
        }
        return result;
    }

    void write(ModConfig candidate) throws IOException {
        Files.createDirectories(target.getParent());
        Path temporary = Files.createTempFile(target.getParent(), "config-", ".tmp");
        try {
            Files.writeString(temporary, encode(candidate), StandardCharsets.UTF_8);
            // Use a fresh reader so a removed/replaced local key cannot leave an unreadable file.
            ModConfig reread = new ConfigFileStore(target, new LocalSecretStore(target.getParent())).decode(temporary);
            if (!GSON.toJsonTree(candidate).equals(GSON.toJsonTree(reread))) {
                throw new IOException("Configuration did not round-trip");
            }
            try {
                Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException unsupported) {
                Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    private String encode(ModConfig config) {
        StringBuilder sb = new StringBuilder();
        sb.append("# Translex Mod Configuration\n");
        sb.append("# Edit this file and run /translex reload to apply changes\n");
        sb.append("\n");

        sb.append("# Your AI API Key (encrypted at rest; empty means not configured)\n");
        sb.append("apiKey = \"").append(escapeToml(secrets.encrypt(config.apiKey))).append("\"\n");
        sb.append("\n");

        sb.append("# API endpoint URL\n");
        sb.append("apiUrl = \"").append(escapeToml(config.apiUrl)).append("\"\n");
        sb.append("\n");

        sb.append("# Model name\n");
        sb.append("modelName = \"").append(escapeToml(config.modelName)).append("\"\n");
        sb.append("\n");

        sb.append("# AI provider adapter: \"openai\" (OpenAI-compatible) or \"anthropic\" (Claude native)\n");
        sb.append("provider = \"").append(escapeToml(config.provider)).append("\"\n");
        sb.append("# Style protocol: \"sN\" (legacy), \"TSP\" (TSP Full), or \"HYBRID\" (TSP Hybrid). Default HYBRID.\n");
        sb.append("styleProtocol = \"").append(escapeToml(config.styleProtocol)).append("\"\n");
        sb.append("# Max output tokens (required by Anthropic; ignored by OpenAI-compatible endpoints)\n");
        sb.append("maxTokens = ").append(config.maxTokens).append("\n");
        sb.append("# anthropic-version header value (Anthropic only)\n");
        sb.append("anthropicVersion = \"").append(escapeToml(config.anthropicVersion)).append("\"\n");
        sb.append("# Sampling temperature (low = less hallucination; negative = omit field)\n");
        sb.append("temperature = ").append(config.temperature).append("\n");
        sb.append("# Use structured output (response_format=json_object); unsupported by some endpoints\n");
        sb.append("structuredOutput = ").append(config.structuredOutput).append("\n");
        sb.append("# Name of the currently active saved preset (empty = custom connection)\n");
        sb.append("activePreset = \"").append(escapeToml(config.activePreset)).append("\"\n");
        sb.append("\n");

        sb.append("# Target language for all translations (chat & items). Injected into the forced system prompt.\n");
        sb.append("targetLanguage = \"").append(escapeToml(config.targetLanguage)).append("\"\n");
        sb.append("\n");

        sb.append("# Optional extra user instructions. Leave empty to send nothing. Format constraints are handled internally.\n");
        writeTomlString(sb, "userChatPrompt", config.userChatPrompt);
        writeTomlString(sb, "userItemPrompt", config.userItemPrompt);
        sb.append("\n");

        sb.append("# Proper noun handling: \"keep\" (English), \"translate\" (all), or \"item_only\" (keep item names)\n");
        sb.append("properNounMode = \"").append(escapeToml(config.properNounMode)).append("\"\n");
        sb.append("\n");

        sb.append("# Translation mode: \"auto\" (default), \"message_id\", or \"text\"\n");
        sb.append("translationMode = \"").append(escapeToml(config.translationMode)).append("\"\n");
        sb.append("\n");

        sb.append("# --- Cache ---\n");
        sb.append("# Persist translation cache to disk\n");
        sb.append("enableCachePersistence = ").append(config.enableCachePersistence).append("\n");
        sb.append("# Periodically auto-save the cache\n");
        sb.append("enablePeriodicSave = ").append(config.enablePeriodicSave).append("\n");
        sb.append("# Wall-clock save interval: 20 ticks/second, range 1200..240000 (24000 = 20 minutes)\n");
        sb.append("periodicSaveInterval = ").append(config.periodicSaveInterval).append("\n");
        sb.append("# Max in-memory cache entries; oldest unused entries are evicted (LRU) beyond this\n");
        sb.append("cacheMaxEntries = ").append(config.cacheMaxEntries).append("\n");
        sb.append("# Estimated background input tokens per minute. 0 disables the limit.\n");
        sb.append("backgroundInputTokensPerMinute = ").append(config.backgroundInputTokensPerMinute).append("\n");
        sb.append("\n");

        sb.append("# --- Chat Compact ---\n");
        sb.append("# Fold duplicate chat messages\n");
        sb.append("enableChatCompact = ").append(config.enableChatCompact).append("\n");
        sb.append("# Time window in seconds for folding duplicates\n");
        sb.append("compactTimeSeconds = ").append(config.compactTimeSeconds).append("\n");
        sb.append("# Color for the fold counter (GRAY, DARK_GRAY, GREEN, etc.)\n");
        sb.append("compactColorCode = \"").append(escapeToml(config.compactColorCode)).append("\"\n");
        sb.append("\n");

        sb.append("# Translation button style: \"NORMAL\" or \"COMPACT\" ([T])\n");
        sb.append("buttonStyle = \"").append(escapeToml(config.buttonStyle)).append("\"\n");
        sb.append("\n");

        sb.append("# Show translation button on chat messages\n");
        sb.append("enableTranslateButton = ").append(config.enableTranslateButton).append("\n");
        sb.append("\n");

        sb.append("# Chat copy trigger: right, ctrl_right or off. Keep displayed names, fold counts, buttons.\n");
        sb.append("chatCopyTrigger = \"").append(escapeToml(config.chatCopyTrigger)).append("\"\n");
        sb.append("chatCopyKeepName = ").append(config.chatCopyKeepName).append("\n");
        sb.append("chatCopyKeepCount = ").append(config.chatCopyKeepCount).append("\n");
        sb.append("chatCopyKeepButton = ").append(config.chatCopyKeepButton).append("\n\n");

        sb.append("# Translation output mode: \"chat\", \"temporary\", or \"permanent\"\n");
        sb.append("outputMode = \"").append(escapeToml(config.outputMode)).append("\"\n");
        sb.append("\n");

        sb.append("# Debug mode: auto-open web dashboard to network traces tab on startup\n");
        sb.append("debug = ").append(config.debug).append("\n");
        sb.append("# Enable Ravengard tooltip mode manually; BossBar detection can also enable it\n");
        sb.append("ravengardMode = ").append(config.ravengardMode).append("\n");
        sb.append("# Translate regular Screen widgets and rendered text asynchronously (experimental)\n");
        sb.append("enableScreenTranslation = ").append(config.enableScreenTranslation).append("\n");
        sb.append("enableEntityTranslation = ").append(config.enableEntityTranslation).append("\n");
        sb.append("enableBossBarTranslation = ").append(config.enableBossBarTranslation).append("\n");
        sb.append("# Automatically translate [NPC] Name: dialogue in game messages\n");
        sb.append("enableNpcTranslation = ").append(config.enableNpcTranslation).append("\n");
        sb.append("# Hide recognized Hypixel SkyBlock rune effects by player\n");
        sb.append("hideOwnSkyBlockRunes = ").append(config.hideOwnSkyBlockRunes).append("\n");
        sb.append("hideOtherSkyBlockRunes = ").append(config.hideOtherSkyBlockRunes).append("\n");
        sb.append("# Restrict the other-player filter to these server rune IDs. An empty selection hides nothing.\n");
        sb.append("filterOtherRunesById = ").append(config.filterOtherRunesById).append("\n");
        sb.append("hiddenOtherRunes = ").append(GSON.toJson(config.hiddenOtherRunes)).append("\n");
        sb.append("replaceBoundRunes = ").append(config.replaceBoundRunes).append("\n");
        sb.append("# Allow the in-game configuration screen key binding (default F8)\n");
        sb.append("enableConfigShortcut = ").append(config.enableConfigShortcut).append("\n");
        sb.append("itemHintMode = \"").append(config.itemHintMode).append("\"\n");
        sb.append("# Fetch public Translex Cloud metadata asynchronously; no keys, chat, or translation content is sent\n");
        sb.append("enableCloudMetadataSync = ").append(config.enableCloudMetadataSync).append("\n");
        sb.append("# Use only the public Cloud preset packages listed below; this also refreshes the public manifest\n");
        sb.append("enableCloudPresetPackages = ").append(config.enableCloudPresetPackages).append("\n");
        sb.append("# Show public Cloud version information and active announcements in the Mod UIs\n");
        sb.append("enableCloudNotices = ").append(config.enableCloudNotices).append("\n");
        sb.append("enabledCloudPresetIds = [");
        List<String> cloudIdsToSave = config.enabledCloudPresetIds == null
                ? List.of() : config.enabledCloudPresetIds;
        for (int i = 0; i < cloudIdsToSave.size(); i++) {
            if (i > 0) sb.append(", ");
            sb.append('"').append(escapeToml(cloudIdsToSave.get(i))).append('"');
        }
        sb.append("]\n");
        sb.append("# TSP checksum mode: true = [[ID:HASH||TEXT]] (tamper detection), false = [[ID||TEXT]]\n");
        sb.append("tspChecksum = ").append(config.tspChecksum).append("\n");

        // ── 连接预设库（TOML array of tables）──
        if (config.presets.isEmpty()) {
            sb.append("\npresets = []\n");
        } else {
            sb.append("\n");
            sb.append("# --- Saved connection presets ---\n");
            for (Preset p : config.presets) {
                sb.append("\n[[presets]]\n");
                sb.append("name = \"").append(escapeToml(p.name)).append("\"\n");
                sb.append("provider = \"").append(escapeToml(p.provider)).append("\"\n");
                sb.append("apiUrl = \"").append(escapeToml(p.apiUrl)).append("\"\n");
                sb.append("apiKey = \"").append(escapeToml(secrets.encrypt(p.apiKey))).append("\"\n");
                sb.append("model = \"").append(escapeToml(p.model)).append("\"\n");
                sb.append("maxTokens = ").append(p.maxTokens).append("\n");
                sb.append("anthropicVersion = \"").append(escapeToml(p.anthropicVersion)).append("\"\n");
            }
        }

        sb.append("\n# Local slot defaults. Individual equipment overrides take precedence.\n[localRunes]\n");
        config.localRunes.forEach((key, style) -> writeTomlString(sb, key, style));
        sb.append("\n# Local overrides by slot and item UUID. An explicit off disables the default for this item.\n[itemRunes]\n");
        config.itemRunes.forEach((key, style) -> writeTomlString(sb, key, style));
        sb.append("\n# Optional ShaftComm module. Each action requires opt-in.\n[shaft]\n");
        config.shaft.json().entrySet().forEach(field -> {
            var value = field.getValue();
            if (value.isJsonPrimitive() && value.getAsJsonPrimitive().isString()) {
                writeTomlString(sb, field.getKey(), value.getAsString());
            } else {
                // Boolean, integral values, or the list of enum names.
                sb.append(field.getKey()).append(" = ").append(value).append('\n');
            }
        });
        return sb.toString();
    }

    private static void writeTomlString(StringBuilder sb, String key, String value) {
        sb.append(key).append(" = \"").append(escapeToml(value)).append("\"\n");
    }

    private static String escapeToml(String value) {
        return value.replace("\\", "\\\\").replace("\"", "\\\"")
                .replace("\r", "\\r").replace("\n", "\\n").replace("\t", "\\t")
                .replace("\b", "\\b").replace("\f", "\\f");
    }
}
