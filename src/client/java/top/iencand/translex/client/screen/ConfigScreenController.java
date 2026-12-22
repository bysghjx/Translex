package top.iencand.translex.client.screen;

import top.iencand.translex.client.shaft.ShaftConfig;
import top.iencand.translex.client.rune.RunePart;
import top.iencand.translex.client.rune.RuneBindings;
import top.iencand.translex.client.shaft.ShaftField;
import top.iencand.translex.client.config.LocalSecretStore;
import top.iencand.translex.client.config.ModConfig;
import top.iencand.translex.client.translate.ConnectionTestResult;
import top.iencand.translex.client.translate.TranslationService;
import top.iencand.translex.client.util.I18nHelper;
import top.iencand.translex.client.web.WebServer;

import java.awt.Desktop;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

/**
 * Owns the editable state for {@link ConfigScreen}.
 *
 * <p>The screen never edits {@link ModConfig} directly while the user is
 * typing. This keeps cancel/close safe and makes preset switching predictable.
 * API keys are kept in memory only and are persisted through ModConfig's
 * existing encrypted storage path.</p>
 */
public final class ConfigScreenController {
    public record SaveResult(boolean success, String message) {}

    private final TranslationService translationService = new TranslationService();
    private ModConfig.Draft baseline;

    private String selectedPreset = "";
    private String provider = "openai";
    private String apiUrl = "";
    private String model = "";
    private String anthropicVersion = "2023-06-01";
    private int maxTokens = 4096;
    private String storedApiKey = "";
    private String keyProvider = "";
    private String keyUrl = "";
    private String enteredApiKey = "";
    private ShaftConfig shaft;

    private final java.util.Map<ShaftField, String> shaftEdits = new java.util.HashMap<>();

    public ShaftConfig shaft() { return shaft; }
    String shaftValue(ShaftField field, String initial) { return shaftEdits.getOrDefault(field, initial); }
    void editShaft(ShaftField field, String value) { shaftEdits.put(field, value); }

    private boolean clearApiKey;

    private String targetLanguage = "";
    private String styleProtocol = "HYBRID";
    private String outputMode = "chat";
    private String itemHintMode = "auto";
    private String chatCopyTrigger;
    private boolean chatCopyKeepName, chatCopyKeepCount, chatCopyKeepButton;
    private boolean ravengardMode;
    private boolean enableScreenTranslation;
    private boolean enableEntityTranslation;
    private boolean enableBossBarTranslation;
    private boolean enableNpcTranslation;
    private boolean hideOwnSkyBlockRunes;
    private boolean replaceBoundRunes;
    private ModConfig.OtherRuneMode otherRuneMode;
    private final java.util.Set<String> hiddenOtherRunes = new java.util.LinkedHashSet<>();
    private final java.util.Map<String, String> localRunes = new java.util.LinkedHashMap<>();
    private final java.util.Map<String, String> itemRunes = new java.util.LinkedHashMap<>();
    private boolean enableCloudMetadataSync;
    private boolean enableCloudPresetPackages;
    private boolean enableCloudNotices;
    private String enabledCloudPresetIds = "";
    private boolean tspChecksum;
    private boolean enableCachePersistence;
    private boolean enablePeriodicSave;
    private boolean enableConfigShortcut;
    private String periodicSaveInterval = "24000";
    private String cacheMaxEntries = "20000";
    private String backgroundBudget = "0";

    public ConfigScreenController() {
        reload();
    }

    public void reload() {
        baseline = ModConfig.createDraft();
        ModConfig config = baseline.config();
        shaft = config.shaft.copy();
        shaftEdits.clear();
        targetLanguage = safe(config.targetLanguage);
        styleProtocol = normalizeProtocol(config.styleProtocol);
        outputMode = normalizeOutputMode(config.outputMode);
        itemHintMode = config.itemHintMode;
        chatCopyTrigger = config.chatCopyTrigger;
        chatCopyKeepName = config.chatCopyKeepName;
        chatCopyKeepCount = config.chatCopyKeepCount;
        chatCopyKeepButton = config.chatCopyKeepButton;
        ravengardMode = config.ravengardMode;
        enableScreenTranslation = config.enableScreenTranslation;
        enableEntityTranslation = config.enableEntityTranslation;
        enableBossBarTranslation = config.enableBossBarTranslation;
        enableNpcTranslation = config.enableNpcTranslation;
        hideOwnSkyBlockRunes = config.hideOwnSkyBlockRunes;
        replaceBoundRunes = config.replaceBoundRunes;
        otherRuneMode = config.otherRuneMode();
        hiddenOtherRunes.clear();
        hiddenOtherRunes.addAll(config.hiddenOtherRunes);
        localRunes.clear();
        localRunes.putAll(config.localRunes);
        itemRunes.clear();
        itemRunes.putAll(config.itemRunes);
        enableCloudMetadataSync = config.enableCloudMetadataSync;
        enableCloudPresetPackages = config.enableCloudPresetPackages;
        enableCloudNotices = config.enableCloudNotices;
        enabledCloudPresetIds = config.enabledCloudPresetIds == null
                ? "" : String.join(", ", config.enabledCloudPresetIds);
        tspChecksum = config.tspChecksum;
        enableCachePersistence = config.enableCachePersistence;
        enablePeriodicSave = config.enablePeriodicSave;
        enableConfigShortcut = config.enableConfigShortcut;
        periodicSaveInterval = Integer.toString(config.periodicSaveInterval);
        cacheMaxEntries = Integer.toString(config.cacheMaxEntries);
        backgroundBudget = Integer.toString(config.backgroundInputTokensPerMinute);

        selectedPreset = findPreset(config, config.activePreset) != null
                ? config.activePreset
                : "";
        loadConnectionFromConfig(config, null);
    }

    public void selectPreset(String presetName) {
        String normalized = presetName == null || "Custom".equals(presetName) ? "" : presetName;
        if (normalized.equals(selectedPreset)) {
            return;
        }
        selectedPreset = normalized;
        loadConnectionFromConfig(baseline.config(), findPreset(baseline.config(), selectedPreset));
    }

    private void loadConnectionFromConfig(ModConfig config, ModConfig.Preset preset) {
        if (preset == null) {
            provider = safeOr(config.provider, "openai");
            apiUrl = safe(config.apiUrl);
            model = safe(config.modelName);
            anthropicVersion = safeOr(config.anthropicVersion, "2023-06-01");
            maxTokens = config.maxTokens;
            storedApiKey = safe(config.apiKey);
        } else {
            provider = safeOr(preset.provider, "openai");
            apiUrl = safe(preset.apiUrl);
            model = safe(preset.model);
            anthropicVersion = safeOr(preset.anthropicVersion, "2023-06-01");
            maxTokens = preset.maxTokens;
            storedApiKey = safe(preset.apiKey);
        }
        keyProvider = provider;
        keyUrl = apiUrl;
        enteredApiKey = "";
        clearApiKey = false;
    }

    public List<String> presetChoices() {
        List<String> choices = new ArrayList<>();
        choices.add("Custom");
        List<ModConfig.Preset> presets = baseline.config().presets;
        if (presets != null) {
            for (ModConfig.Preset preset : presets) {
                if (preset != null && preset.name != null && !preset.name.isBlank()) {
                    choices.add(preset.name);
                }
            }
        }
        return choices;
    }

    public String selectedPresetDisplay() {
        return selectedPreset.isBlank() ? "Custom" : selectedPreset;
    }

    public String getProvider() {
        return provider;
    }

    public void setProvider(String provider) {
        this.provider = safeOr(provider, "openai");
    }

    public String getApiUrl() {
        return apiUrl;
    }

    public void setApiUrl(String apiUrl) {
        this.apiUrl = safe(apiUrl);
    }

    public String getModel() {
        return model;
    }

    public void setModel(String model) {
        this.model = safe(model);
    }

    public String getTargetLanguage() {
        return targetLanguage;
    }

    public void setTargetLanguage(String targetLanguage) {
        this.targetLanguage = safe(targetLanguage);
    }

    public String getStyleProtocol() {
        return styleProtocol;
    }

    public void setStyleProtocol(String styleProtocol) {
        this.styleProtocol = normalizeProtocol(styleProtocol);
    }

    public String getOutputMode() {
        return outputMode;
    }

    public String getChatCopyTrigger() { return chatCopyTrigger; }
    public void setChatCopyTrigger(String value) { chatCopyTrigger = value; }
    public boolean isChatCopyKeepName() { return chatCopyKeepName; }
    public void setChatCopyKeepName(boolean value) { chatCopyKeepName = value; }
    public boolean isChatCopyKeepCount() { return chatCopyKeepCount; }
    public void setChatCopyKeepCount(boolean value) { chatCopyKeepCount = value; }
    public boolean isChatCopyKeepButton() { return chatCopyKeepButton; }
    public void setChatCopyKeepButton(boolean value) { chatCopyKeepButton = value; }

    public String getItemHintMode() { return itemHintMode; }
    public void setItemHintMode(String mode) { itemHintMode = mode; }

    public void setOutputMode(String outputMode) {
        this.outputMode = normalizeOutputMode(outputMode);
    }

    public boolean isRavengardMode() {
        return ravengardMode;
    }

    public void setRavengardMode(boolean ravengardMode) {
        this.ravengardMode = ravengardMode;
    }

    public boolean isEnableScreenTranslation() {
        return enableScreenTranslation;
    }

    public void setEnableScreenTranslation(boolean enableScreenTranslation) {
        this.enableScreenTranslation = enableScreenTranslation;
    }

    public boolean isEnableEntityTranslation() {
        return enableEntityTranslation;
    }

    public void setEnableEntityTranslation(boolean enableEntityTranslation) {
        this.enableEntityTranslation = enableEntityTranslation;
    }

    public boolean isEnableBossBarTranslation() {
        return enableBossBarTranslation;
    }

    public void setEnableBossBarTranslation(boolean enableBossBarTranslation) {
        this.enableBossBarTranslation = enableBossBarTranslation;
    }

    public boolean isEnableNpcTranslation() { return enableNpcTranslation; }
    public void setEnableNpcTranslation(boolean enabled) { enableNpcTranslation = enabled; }

    public boolean isHideOwnSkyBlockRunes() { return hideOwnSkyBlockRunes; }
    public ModConfig.OwnRuneMode ownRuneMode() {
        return hideOwnSkyBlockRunes ? ModConfig.OwnRuneMode.ALL
                : replaceBoundRunes ? ModConfig.OwnRuneMode.BOUND : ModConfig.OwnRuneMode.ORIGINAL;
    }
    public void setOwnRuneMode(ModConfig.OwnRuneMode mode) {
        hideOwnSkyBlockRunes = mode == ModConfig.OwnRuneMode.ALL;
        replaceBoundRunes = mode != ModConfig.OwnRuneMode.ORIGINAL;
    }
    public void setHideOwnSkyBlockRunes(boolean enabled) { hideOwnSkyBlockRunes = enabled; }
    public boolean isHideOtherSkyBlockRunes() { return otherRuneMode != ModConfig.OtherRuneMode.SHOW; }
    public void setHideOtherSkyBlockRunes(boolean enabled) {
        otherRuneMode = enabled ? ModConfig.OtherRuneMode.ALL : ModConfig.OtherRuneMode.SHOW;
    }
    public ModConfig.OtherRuneMode otherRuneMode() { return otherRuneMode; }
    public void setOtherRuneMode(ModConfig.OtherRuneMode mode) { otherRuneMode = mode; }
    public java.util.Set<String> hiddenOtherRunes() { return java.util.Collections.unmodifiableSet(hiddenOtherRunes); }
    public void selectOtherRunes(java.util.Collection<String> ids, boolean hide) {
        if (hide) hiddenOtherRunes.addAll(ids);
        else hiddenOtherRunes.removeAll(ids);
        otherRuneMode = ModConfig.OtherRuneMode.SELECTED;
    }
    public void clearOtherRunes() {
        hiddenOtherRunes.clear();
        otherRuneMode = ModConfig.OtherRuneMode.SELECTED;
    }
    public String localRune(RunePart part) { return part.get(localRunes); }
    public void setLocalRune(RunePart part, String value) { part.set(localRunes, value); }
    public String itemRune(RunePart part, String key) {
        return RuneBindings.selected(part, key, localRunes, itemRunes);
    }
    public String originalRuneEffect(RunePart part, RuneBindings.Equipped item, boolean zh) {
        return RuneBindings.originalEffect(item, part, ownRuneMode(), itemRunes.get(item.key()),
                itemRune(part, item.key()), zh).getString();
    }
    public boolean hasItemRune(String key) { return itemRunes.containsKey(key); }
    public void setItemRune(String key, String value) { RuneBindings.set(itemRunes, key, value); }
    public void unbindRune(String key) { itemRunes.remove(key); }

    public boolean isEnableCloudMetadataSync() {
        return enableCloudMetadataSync;
    }

    public void setEnableCloudMetadataSync(boolean enableCloudMetadataSync) {
        this.enableCloudMetadataSync = enableCloudMetadataSync;
    }

    public boolean isEnableCloudPresetPackages() {
        return enableCloudPresetPackages;
    }

    public void setEnableCloudPresetPackages(boolean enabled) {
        enableCloudPresetPackages = enabled;
    }

    public boolean isEnableCloudNotices() {
        return enableCloudNotices;
    }

    public void setEnableCloudNotices(boolean enabled) {
        enableCloudNotices = enabled;
    }

    public String getEnabledCloudPresetIds() {
        return enabledCloudPresetIds;
    }

    public void setEnabledCloudPresetIds(String value) {
        enabledCloudPresetIds = safe(value);
    }

    public boolean isTspChecksum() {
        return tspChecksum;
    }

    public void setTspChecksum(boolean tspChecksum) {
        this.tspChecksum = tspChecksum;
    }

    public boolean isEnableCachePersistence() {
        return enableCachePersistence;
    }

    public void setEnableCachePersistence(boolean enableCachePersistence) {
        this.enableCachePersistence = enableCachePersistence;
    }

    public boolean isEnablePeriodicSave() {
        return enablePeriodicSave;
    }

    public void setEnablePeriodicSave(boolean enablePeriodicSave) {
        this.enablePeriodicSave = enablePeriodicSave;
    }

    public boolean isEnableConfigShortcut() {
        return enableConfigShortcut;
    }

    public void setEnableConfigShortcut(boolean enableConfigShortcut) {
        this.enableConfigShortcut = enableConfigShortcut;
    }

    public String getPeriodicSaveInterval() {
        return periodicSaveInterval;
    }

    public void setPeriodicSaveInterval(String periodicSaveInterval) {
        this.periodicSaveInterval = safe(periodicSaveInterval);
    }

    public String getBackgroundBudget() { return backgroundBudget; }
    public void setBackgroundBudget(String value) { backgroundBudget = safe(value); }

    public String getCacheMaxEntries() {
        return cacheMaxEntries;
    }

    public void setCacheMaxEntries(String cacheMaxEntries) {
        this.cacheMaxEntries = safe(cacheMaxEntries);
    }

    /** Only text typed into this draft. Never expose the previously stored credential here. */
    String keyDraft() { return enteredApiKey; }

    public void setApiKeyInput(String value) {
        enteredApiKey = value == null ? "" : value;
        if (!enteredApiKey.isBlank()) {
            clearApiKey = false;
        }
    }

    public void clearApiKey() {
        enteredApiKey = "";
        clearApiKey = true;
    }

    public String apiKeyStatus() {
        String key = effectiveApiKey();
        if (!LocalSecretStore.isConfigured(key)) {
            return I18nHelper.translate("translex.config.status.api_key_not_configured");
        }
        return I18nHelper.translate(enteredApiKey.isBlank()
                ? "translex.config.status.api_key_configured" : "translex.config.status.api_key_draft");
    }

    public String apiKeyHint() {
        if (clearApiKey) {
            return I18nHelper.translate("translex.config.hint.api_key_cleared");
        }
        if (LocalSecretStore.isConfigured(storedApiKey)) {
            return I18nHelper.translate("translex.config.hint.api_key_keep");
        }
        return I18nHelper.translate("translex.config.hint.api_key_enter");
    }

    private boolean needsNewKey() {
        return !clearApiKey && enteredApiKey.isBlank() && LocalSecretStore.isConfigured(storedApiKey)
                && !LocalSecretStore.sameService(apiUrl, provider, keyUrl, keyProvider);
    }

    private String effectiveApiKey() {
        if (clearApiKey) {
            return "";
        }
        return enteredApiKey.isBlank() ? storedApiKey : enteredApiKey;
    }

    public void testConnection(Consumer<ConnectionTestResult> callback) {
        if (needsNewKey()) {
            callback.accept(new ConnectionTestResult(false, I18nHelper.translate("translex.config.error.changed_endpoint")));
            return;
        }
        translationService.testConnection(
                effectiveApiKey(),
                apiUrl,
                model,
                provider,
                maxTokens,
                anthropicVersion,
                callback);
    }

    public void shutdown() {
        translationService.shutdown();
    }

    private SaveResult badShaftValue(String id) {
        return new SaveResult(false, I18nHelper.translate("translex.shaft.invalid",
                I18nHelper.translate("translex.config.field.shaft." + id)));
    }

    public SaveResult save() {
        if (ModConfig.hasReadError()) return new SaveResult(false, I18nHelper.translate("translex.error.config_recovery"));
        if (needsNewKey()) return new SaveResult(false, I18nHelper.translate("translex.config.error.changed_endpoint"));
        try {
            int parsedPeriodicSaveInterval = parsePositiveInt(periodicSaveInterval);
            int parsedCacheMaxEntries = parsePositiveInt(cacheMaxEntries);
            List<String> parsedCloudPresetIds = ModConfig.parseCloudPresetIds(enabledCloudPresetIds);

            ModConfig.Draft draft = baseline.freshCopy();
            ModConfig config = draft.config();
            String resolvedApiKey = effectiveApiKey();
            boolean connectionChanged = !selectedPreset.equals(config.activePreset)
                    || !provider.equals(config.provider) || !apiUrl.equals(config.apiUrl)
                    || !model.equals(config.modelName) || !resolvedApiKey.equals(config.apiKey)
                    || !anthropicVersion.equals(config.anthropicVersion) || maxTokens != config.maxTokens
                    || clearApiKey;

            config.provider = provider;
            config.apiUrl = apiUrl;
            config.modelName = model;
            config.apiKey = resolvedApiKey;
            config.anthropicVersion = anthropicVersion;
            config.maxTokens = maxTokens;
            config.activePreset = selectedPreset;

            config.targetLanguage = targetLanguage;
            var options = shaft.json();
            for (var edit : shaftEdits.entrySet()) {
                var field = edit.getKey();
                if (field.numeric()) {
                    try { options.addProperty(field.id(), Integer.parseInt(edit.getValue().strip())); }
                    catch (NumberFormatException invalid) { return badShaftValue(field.id()); }
                } else options.addProperty(field.id(), edit.getValue());
            }
            try { config.shaft = ShaftConfig.read(options); }
            catch (ShaftConfig.InvalidField invalid) { return badShaftValue(invalid.field); }
            if (!normalizeProtocol(config.styleProtocol).equals(styleProtocol)) config.styleProtocol = styleProtocol;
            config.outputMode = outputMode;
            config.itemHintMode = itemHintMode;
            config.chatCopyTrigger = chatCopyTrigger;
            config.chatCopyKeepName = chatCopyKeepName;
            config.chatCopyKeepCount = chatCopyKeepCount;
            config.chatCopyKeepButton = chatCopyKeepButton;
            config.ravengardMode = ravengardMode;
            config.enableScreenTranslation = enableScreenTranslation;
            config.enableEntityTranslation = enableEntityTranslation;
            config.enableBossBarTranslation = enableBossBarTranslation;
            config.enableNpcTranslation = enableNpcTranslation;
            config.hideOwnSkyBlockRunes = hideOwnSkyBlockRunes;
            config.replaceBoundRunes = replaceBoundRunes;
            config.otherRuneMode(otherRuneMode);
            config.hiddenOtherRunes = new java.util.LinkedHashSet<>(hiddenOtherRunes);
            config.localRunes = new java.util.LinkedHashMap<>(localRunes);
            config.itemRunes = new java.util.LinkedHashMap<>(itemRunes);
            config.enableCloudMetadataSync = enableCloudMetadataSync;
            config.enableCloudPresetPackages = enableCloudPresetPackages;
            config.enableCloudNotices = enableCloudNotices;
            config.enabledCloudPresetIds = parsedCloudPresetIds;
            config.tspChecksum = tspChecksum;
            config.enableCachePersistence = enableCachePersistence;
            config.enablePeriodicSave = enablePeriodicSave;
            config.enableConfigShortcut = enableConfigShortcut;
            config.periodicSaveInterval = ModConfig.clampPeriodicSaveInterval(parsedPeriodicSaveInterval);
            config.cacheMaxEntries = parsedCacheMaxEntries;
            config.backgroundInputTokensPerMinute = Integer.parseInt(backgroundBudget.strip());

            if (connectionChanged && !selectedPreset.isBlank()) {
                ModConfig.Preset preset = findPreset(config, selectedPreset);
                if (preset == null) {
                    return new SaveResult(false,
                            I18nHelper.translate("translex.config.error.preset_missing"));
                }
                preset.provider = provider;
                preset.apiUrl = apiUrl;
                preset.model = model;
                preset.apiKey = resolvedApiKey;
                preset.maxTokens = maxTokens;
                preset.anthropicVersion = anthropicVersion;
            }

            ModConfig.DraftCommit committed = ModConfig.commitDraft(draft);
            if (!committed.saved()) {
                if ("conflict".equals(committed.error())) {
                    return new SaveResult(false, I18nHelper.translate("translex.config.error.conflict"));
                }
                String error = "write".equals(committed.error())
                        ? I18nHelper.translate("translex.config.error.save_write")
                        : I18nHelper.translate("translex.config.error.save_invalid");
                return new SaveResult(false, error);
            }
            if (committed.reloadedNow()) {
                reload();
                return new SaveResult(true, I18nHelper.translate("translex.config.status.saved"));
            }
            reload();
            return new SaveResult(true, I18nHelper.translate("translex.config.status.saved_deferred"));
        } catch (RuntimeException e) {
            return new SaveResult(false, I18nHelper.translate("translex.config.error.save_invalid"));
        }
    }

    public static String openWebUi() {
        int port = WebServer.getPort();
        String token = WebServer.getToken();
        String url = "http://127.0.0.1:" + port + "/?token=" + token;
        Thread opener = new Thread(() -> {
            try {
                if (Desktop.isDesktopSupported()
                        && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
                    Desktop.getDesktop().browse(URI.create(url));
                } else {
                    Runtime.getRuntime().exec("cmd /c start \"\" \"" + url + "\"");
                }
            } catch (Exception ignored) {
                try {
                    Runtime.getRuntime().exec("cmd /c start \"\" \"" + url + "\"");
                } catch (Exception ignoredAgain) {
                    // /translex webui offers a local copy action without logging the link.
                }
            }
        }, "Translex-BrowserOpener");
        opener.setDaemon(true);
        opener.start();
        return url;
    }

    private static ModConfig.Preset findPreset(ModConfig config, String name) {
        if (name == null || name.isBlank() || config.presets == null) {
            return null;
        }
        for (ModConfig.Preset preset : config.presets) {
            if (preset != null && name.equals(preset.name)) {
                return preset;
            }
        }
        return null;
    }

    private static int parsePositiveInt(String value) {
        int parsed = Integer.parseInt(value.trim());
        if (parsed <= 0) throw new IllegalArgumentException("positive integer required");
        return parsed;
    }

    private static String normalizeProtocol(String value) {
        String normalized = safeOr(value, "HYBRID").trim().toUpperCase(Locale.ROOT);
        return switch (normalized) {
            case "SN" -> "SN";
            case "TSP", "TSP-FULL" -> "TSP";
            default -> "HYBRID";
        };
    }

    private static String normalizeOutputMode(String value) {
        String normalized = safeOr(value, "chat").trim().toLowerCase(Locale.ROOT);
        return switch (normalized) {
            case "temporary", "permanent" -> normalized;
            default -> "chat";
        };
    }

    private static String safe(String value) {
        return value == null ? "" : value;
    }

    private static String safeOr(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value;
    }

}
