package top.iencand.translex.client.config;

import top.iencand.translex.client.shaft.ShaftConfig;
import top.iencand.translex.client.rune.RunePart;
import top.iencand.translex.client.rune.RuneBindings;
import top.iencand.translex.client.rune.OtherRuneFilter;
import com.google.gson.JsonObject;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.ChatFormatting;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import top.iencand.translex.client.web.ConsoleBroadcaster;

import java.io.*;
import java.util.ArrayList;
import java.util.List;
import java.util.LinkedHashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.Pattern;

public class ModConfig {
    private static final Logger LOGGER = LoggerFactory.getLogger("TranslexConfig");

    public String apiKey = "YOUR_API_KEY_HERE";
    public String apiUrl = "https://api.deepseek.com/chat/completions";
    public String modelName = "deepseek-v4-flash";

    /** AI 供应商适配器 id（见 AiProviders）：openai / anthropic。决定请求/响应格式。 */
    public String provider = "openai";

    /** 样式协议：sN（legacy <sN> 标签，位置 ID）| TSP（[[ID||TEXT]]，Full）
     *  | HYBRID（TSP 的选择性 token 模式）。默认 HYBRID，可切换 TSP Full 或 sN 回退。 */
    public String styleProtocol = "HYBRID";

    /** TSP checksum 开关：true 生成 [[ID:HASH||TEXT]]（checksum 校验，检测 AI 挪内容到错 ID，
     *  颜色率最高但每 token 多 ~2 token）；false 生成 [[ID||TEXT]]（省 ~4.5% token，无校验）。 */
    public boolean tspChecksum = true;

    /** 最大输出 token。Anthropic 必填；OpenAI 兼容端点忽略。 */
    public int maxTokens = 4096;

    /** anthropic-version 请求头取值，仅 Anthropic 供应商使用。 */
    public String anthropicVersion = "2023-06-01";

    /** 采样温度。低值（0~0.3）降低随机性，减少幻觉和占位符模仿。负值表示不发送该字段。 */
    public double temperature = 0.3;

    /** 是否启用 structured output（response_format=json_object），强制 AI 返回合法 JSON。部分端点不支持。 */
    public boolean structuredOutput = false;

    /** 已保存的连接预设库。当前激活的连接由上面的 apiKey/apiUrl/modelName/provider 等字段持有。 */
    public List<Preset> presets = new ArrayList<>();

    /** 当前激活的预设名（为空表示使用自定义、未保存为预设的连接）。 */
    public String activePreset = "";

    /**
     * 一套可命名、可切换的连接配置。
     */
    public static class Preset {
        public String name = "";
        public String provider = "openai";
        public String apiUrl = "";
        public String apiKey = "";
        public String model = "";
        public int maxTokens = 4096;
        public String anthropicVersion = "2023-06-01";

        public Preset() {}

        public Preset(String name, String provider, String apiUrl, String apiKey,
                      String model, int maxTokens, String anthropicVersion) {
            this.name = name;
            this.provider = provider;
            this.apiUrl = apiUrl;
            this.apiKey = apiKey;
            this.model = model;
            this.maxTokens = maxTokens;
            this.anthropicVersion = anthropicVersion;
        }
    }

    /** 目标语言，聊天/物品共用，注入强制 system prompt 的 "translate into X"。 */
    public String targetLanguage = "Simplified Chinese (简体中文)";

    /** 用户可选的聊天翻译补充指令，非空才作为独立 user 消息发送。 */
    public String userChatPrompt = "";

    /** 用户可选的物品翻译补充指令，非空才作为独立 user 消息发送。 */
    public String userItemPrompt = "";

    /** 专有名词处理模式：keep(保留英文)/translate(全部翻译)/item_only(只留物品名)。 */
    public String properNounMode = "keep";

    /** 翻译模式："auto"（自动）、"message_id"（基于消息ID）或 "text"（纯文本）。默认为 "auto"。 */
    public String translationMode = "auto";

    public boolean enableCachePersistence = true;
    public boolean enablePeriodicSave = true;
    public int periodicSaveInterval = 24000;

    /** Legacy ticks setting, converted to wall-clock time at 20 ticks per second. */
    public static int clampPeriodicSaveInterval(long ticks) {
        return (int) Math.clamp(ticks, 1200L, 240000L);
    }

    /** 文本翻译内存缓存上限（条目数）。超过后按 LRU 淘汰最久未访问的条目。 */
    public int cacheMaxEntries = 20000;
    /** Optional one-minute input estimate for labels and preloading. Zero disables the cap. */
    public int backgroundInputTokensPerMinute = 0;

    public boolean enableChatCompact = true;
    public int compactTimeSeconds = 120;
    public String compactColorCode = "GRAY";
    public String buttonStyle = "NORMAL"; // "NORMAL" or "COMPACT"

    /** 是否在聊天消息中添加翻译按钮。默认为 true。 */
    public boolean enableTranslateButton = true;

    public static final List<String> CHAT_COPY_TRIGGERS = List.of("right", "ctrl_right", "off");
    public String chatCopyTrigger = "right";
    public boolean chatCopyKeepName = true;
    public boolean chatCopyKeepCount = true;
    public boolean chatCopyKeepButton = false;

    /** 输出模式："chat"（聊天栏，默认）、"temporary"（临时）或 "permanent"（永久保存）。 */
    public String outputMode = "chat";

    /** 调试模式：启动时自动打开 Web 仪表盘的网络抓包页面。 */
    public boolean debug = false;

    /** 是否手动启用 Ravengard Tooltip 模式；BossBar 自动识别也可在会话中开启。默认关闭。 */
    public boolean ravengardMode = false;

    /** 是否异步翻译常规 Screen 控件和自绘文本。实验功能，默认关闭。 */
    public boolean enableScreenTranslation = false;

    /** 是否翻译世界中的实体名称标签。保持旧版默认行为。 */
    public boolean enableEntityTranslation = true;

    /** 是否翻译 BossBar 标题。保持旧版默认行为。 */
    public boolean enableBossBarTranslation = true;

    /** Translate explicitly tagged [NPC] dialogue received through game messages. */
    public boolean enableNpcTranslation = true;

    /** Local SkyBlock cosmetics filter, independent of translation settings and API keys. */
    public boolean hideOwnSkyBlockRunes = false;
    public boolean hideOtherSkyBlockRunes = false;
    public boolean filterOtherRunesById = false;
    public Set<String> hiddenOtherRunes = new LinkedHashSet<>();
    public boolean replaceBoundRunes = true;
    public Map<String, String> localRunes = new LinkedHashMap<>();
    public Map<String, String> itemRunes = new LinkedHashMap<>();

    public enum OwnRuneMode { ORIGINAL, BOUND, ALL }
    public enum OtherRuneMode { SHOW, SELECTED, ALL }

    public OtherRuneMode otherRuneMode() {
        return !hideOtherSkyBlockRunes ? OtherRuneMode.SHOW : filterOtherRunesById ? OtherRuneMode.SELECTED : OtherRuneMode.ALL;
    }

    public void otherRuneMode(OtherRuneMode mode) {
        hideOtherSkyBlockRunes = mode != OtherRuneMode.SHOW;
        filterOtherRunesById = mode == OtherRuneMode.SELECTED;
    }

    public void ownRuneMode(OwnRuneMode mode) {
        hideOwnSkyBlockRunes = mode == OwnRuneMode.ALL;
        replaceBoundRunes = mode != OwnRuneMode.ORIGINAL;
    }

    public record RuneSettings(boolean own, boolean others, Map<String, String> local, Map<String, String> items,
                               boolean replaceBound, boolean filterOtherRunesById, Set<String> hiddenOtherRunes) {
        public RuneSettings(boolean own, boolean others, Map<String, String> local) { this(own, others, local, Map.of(), true); }
        public RuneSettings(boolean own, boolean others, Map<String, String> local, Map<String, String> items) {
            this(own, others, local, items, true);
        }
        public RuneSettings(boolean own, boolean others, Map<String, String> local, Map<String, String> items, boolean replaceBound) {
            this(own, others, local, items, replaceBound, false, Set.of());
        }
        public boolean hasLooks() { return !local.isEmpty() || !items.isEmpty(); }
        private boolean anyOthers() { return others && (!filterOtherRunesById || !hiddenOtherRunes.isEmpty()); }
        public boolean enabled() { return own || anyOthers() || hasLooks(); }
        public boolean filtering() { return own || anyOthers() || (replaceBound && !items.isEmpty()); }
        public OwnRuneMode mode() { return own ? OwnRuneMode.ALL : replaceBound ? OwnRuneMode.BOUND : OwnRuneMode.ORIGINAL; }
        public OtherRuneMode otherMode() {
            return !others ? OtherRuneMode.SHOW : filterOtherRunesById ? OtherRuneMode.SELECTED : OtherRuneMode.ALL;
        }
        public boolean hidesOther(String runeId) {
            return others && (!filterOtherRunesById || hiddenOtherRunes.contains(runeId));
        }
        public boolean hides(boolean self, String itemKey, String runeId) {
            return self ? hidesOwn(itemKey) : hidesOther(runeId);
        }
        public boolean hidesOwn(String itemKey) {
            return own || (replaceBound && itemKey != null && !itemKey.isEmpty()
                    && RuneBindings.playable(items.get(itemKey)));
        }
        public String selected(RunePart part, String key) {
            return RuneBindings.selected(part, key, local, items);
        }
    }

    public static RuneSettings runeSettings() {
        ModConfig pending = pendingConfigDraft;
        ModConfig current = pending == null ? get() : pending;
        return new RuneSettings(current.hideOwnSkyBlockRunes, current.hideOtherSkyBlockRunes,
                current.localRunes, current.itemRunes, current.replaceBoundRunes,
                current.filterOtherRunesById, current.hiddenOtherRunes);
    }

    /** Whether the in-game configuration screen can be opened with its key binding. */
    public boolean enableConfigShortcut = false;
    public String itemHintMode = "auto";

    /** 是否异步同步公开的 Translex Cloud 版本、公告和预设清单元数据。默认关闭。 */
    public boolean enableCloudMetadataSync = false;

    /** Download and use explicitly selected public Cloud tooltip packages. Default off. */
    public boolean enableCloudPresetPackages = false;

    /** Show public Cloud version and active announcements in the Mod UIs. Default off. */
    public boolean enableCloudNotices = false;

    public ShaftConfig shaft = new ShaftConfig();

    /** Shaft actions must stop as soon as settings are saved, even during a translation. */
    public static ShaftConfig shaftSettings() {
        ModConfig pending = pendingConfigDraft;
        return (pending == null ? get() : pending).shaft;
    }

    /** Package IDs chosen by the user; unknown IDs remain saved for future manifests. */
    public List<String> enabledCloudPresetIds = new ArrayList<>();

    static final Pattern CLOUD_PRESET_ID = Pattern.compile("[a-z0-9_-]{1,64}");

    public static List<String> parseCloudPresetIds(String input) {
        LinkedHashSet<String> ids = new LinkedHashSet<>();
        if (input == null || input.isBlank()) return new ArrayList<>();
        for (String part : input.split(",", -1)) {
            String id = part.trim();
            if (!CLOUD_PRESET_ID.matcher(id).matches() || "manifest".equals(id)) {
                throw new IllegalArgumentException("Invalid Cloud preset ID: " + id);
            }
            ids.add(id);
            if (ids.size() > 256) throw new IllegalArgumentException("Too many Cloud preset IDs");
        }
        return new ArrayList<>(ids);
    }

    /**
     * 获取折叠计数使用的颜色。
     * @return ChatFormatting 枚举值，解析失败时返回 GRAY
     */
    public ChatFormatting getCompactColor() {
        ChatFormatting formatting = findCompactFormatting(compactColorCode);
        return formatting == null ? ChatFormatting.GRAY : formatting;
    }

    private static ChatFormatting findCompactFormatting(String name) {
        if (name == null) return null;
        // Match the names accepted by ChatFormatting.getByName before Minecraft 26.2.
        String normalized = name.toLowerCase(Locale.ROOT).replaceAll("[^a-z]", "");
        for (ChatFormatting formatting : ChatFormatting.values()) {
            if (formatting.name().replace("_", "").equalsIgnoreCase(normalized)) {
                return formatting;
            }
        }
        return null;
    }

    public String getOutputMode() {
        return outputMode;
    }

    /** Persist an output-mode update without changing this object before commit. */
    public void setOutputMode(String mode) {
        Draft draft = createDraft();
        draft.config().outputMode = mode;
        DraftCommit result = commitDraft(draft);
        if (!result.saved()) {
            LOGGER.warn("Output mode update was not committed ({})", result.error());
        }
    }


    private static transient File configFile;
    private static transient LocalSecretStore secretStore;
    private static volatile ModConfig instance;
    private static volatile boolean readFailed;
    private static final List<ConfigReloadListener> listeners = new CopyOnWriteArrayList<>();
    /**
     * 翻译活动计数与延迟重载标记。
     *
     * <p>reload 只在没有活动翻译时真正替换内存配置，避免批处理或重试过程中
     * 读到重载前后的混合状态。</p>
     */
    private static final Object RELOAD_LOCK = new Object();
    private static int activeTranslationActivities;
    private static boolean reloadPending;
    private static volatile ModConfig pendingConfigDraft;

    // A saved draft normally waits for outstanding translations. An explicit opt-out
    // must stop new background sends even while another activity holds that reload.
    public static boolean bossBarTranslationActive() {
        ModConfig pending = pendingConfigDraft;
        return get().enableBossBarTranslation && (pending == null || pending.enableBossBarTranslation);
    }

    public static boolean npcTranslationActive() {
        ModConfig pending = pendingConfigDraft;
        return get().enableNpcTranslation && (pending == null || pending.enableNpcTranslation);
    }

    public static boolean screenTranslationActive() {
        ModConfig pending = pendingConfigDraft;
        return get().enableScreenTranslation && (pending == null || pending.enableScreenTranslation);
    }

    public static boolean entityTranslationActive() {
        ModConfig pending = pendingConfigDraft;
        return get().enableEntityTranslation && (pending == null || pending.enableEntityTranslation);
    }

    public record ChatCopySettings(String trigger, boolean keepName, boolean keepCount, boolean keepButton) {}

    /** A saved gesture preference is safe to use immediately, even during a translation. */
    public static ChatCopySettings chatCopySettings() {
        ModConfig pending = pendingConfigDraft;
        ModConfig cfg = pending != null ? pending : get();
        return new ChatCopySettings(cfg.chatCopyTrigger, cfg.chatCopyKeepName,
                cfg.chatCopyKeepCount, cfg.chatCopyKeepButton);
    }

    ModConfig() { }

    static ModConfig defaults() {
        ModConfig defaults = new ModConfig();
        defaults.presets = builtinPresets();
        return defaults;
    }

    public static ModConfig get() {
        ModConfig current = instance;
        if (current != null) return current;
        synchronized (RELOAD_LOCK) {
            if (instance == null) {
                ModConfig loaded = readSnapshot();
                instance = loaded == null ? defaults() : loaded;
            }
            return instance;
        }
    }

    public static boolean hasReadError() { return readFailed; }

    private static File getConfigFile() {
        if (configFile == null) {
            File configDir = FabricLoader.getInstance().getConfigDir().toFile();
            File modConfigDir = new File(configDir, "translex");
            modConfigDir.mkdirs();
            configFile = new File(modConfigDir, "config.toml");
        }
        return configFile;
    }

    private static LocalSecretStore getSecretStore() {
        if (secretStore == null) {
            secretStore = new LocalSecretStore(getConfigFile().toPath().getParent());
        }
        return secretStore;
    }

    private static ConfigFileStore storage() {
        return new ConfigFileStore(getConfigFile().toPath(), getSecretStore());
    }

    public static File getCacheFile() {
        File configDir = FabricLoader.getInstance().getConfigDir().toFile();
        File modConfigDir = new File(configDir, "translex");
        File cacheDir = new File(modConfigDir, "cache");
        return new File(cacheDir, "translation_cache.json");
    }

    public static void addListener(ConfigReloadListener listener) {
        listeners.add(listener);
    }

    /**
     * 请求从磁盘重载配置。
     *
     * @return {@code true} 表示已立即完成；{@code false} 表示已延迟到翻译活动结束
     */
    public static boolean reload() { return reloadStatus() == ReloadStatus.APPLIED; }

    public enum ReloadStatus { APPLIED, DEFERRED, FAILED }

    public static ReloadStatus reloadStatus() {
        synchronized (RELOAD_LOCK) {
            ModConfig next = readSnapshot();
            if (next == null) return ReloadStatus.FAILED;
            if (activeTranslationActivities > 0) {
                pendingConfigDraft = next;
                reloadPending = true;
                return ReloadStatus.DEFERRED;
            }
            publish(next);
            return ReloadStatus.APPLIED;
        }
    }

    /** Editors see the latest accepted draft, including deferred updates. */
    public static Draft createDraft() {
        synchronized (RELOAD_LOCK) {
            ModConfig current = pendingConfigDraft != null ? pendingConfigDraft : get();
            return new Draft(copyConfig(current));
        }
    }

    /** Copy shown to configuration editors, including a saved draft awaiting active translations. */
    public static ModConfig getForConfigurationEditor() {
        synchronized (RELOAD_LOCK) {
            return copyConfig(pendingConfigDraft != null ? pendingConfigDraft : get());
        }
    }

    /** Validates, persists, then reloads an isolated candidate using the normal listener path. */
    public static DraftCommit commitDraft(Draft draft) {
        return commitDraft(draft, null);
    }

    public static DraftCommit commitDraft(Draft draft, JsonObject expectedVersions) {
        if (draft == null || draft.config == null) {
            return new DraftCommit(false, false, "invalid");
        }
        synchronized (RELOAD_LOCK) {
            ModConfig candidate;
            try {
                ModConfig latest = pendingConfigDraft != null ? pendingConfigDraft : get();
                candidate = ConfigEdits.merge(draft.base, draft.config, latest, expectedVersions);
                if (candidate == null) return new DraftCommit(false, false, "conflict");
                validateAndNormalize(candidate);
            } catch (IllegalArgumentException invalid) {
                return new DraftCommit(false, false, "invalid");
            }
            if (!saveConfig(candidate)) {
                return new DraftCommit(false, false, "write");
            }
            if (activeTranslationActivities > 0) {
                reloadPending = true;
                pendingConfigDraft = copyConfig(candidate);
                return new DraftCommit(true, false, "");
            }
            publish(candidate);
            return new DraftCommit(true, true, "");
        }
    }

    public record DraftCommit(boolean saved, boolean reloadedNow, String error) { }

    /** Mutable form exposed only as a detached config graph. */
    public static final class Draft {
        private final ModConfig base;
        private final ModConfig config;

        private Draft(ModConfig snapshot) {
            base = snapshot;
            config = copyConfig(snapshot);
        }

        public ModConfig config() { return config; }
        public Draft freshCopy() { return new Draft(base); }
        public JsonObject versions() { return ConfigEdits.versions(base); }
    }

    private static ModConfig copyConfig(ModConfig source) {
        ModConfig copy = new ModConfig();
        copy.apiKey = source.apiKey;
        copy.apiUrl = source.apiUrl;
        copy.modelName = source.modelName;
        copy.provider = source.provider;
        copy.styleProtocol = source.styleProtocol;
        copy.tspChecksum = source.tspChecksum;
        copy.maxTokens = source.maxTokens;
        copy.anthropicVersion = source.anthropicVersion;
        copy.temperature = source.temperature;
        copy.structuredOutput = source.structuredOutput;
        copy.presets = new ArrayList<>();
        if (source.presets != null) {
            for (Preset preset : source.presets) {
                if (preset == null) {
                    copy.presets.add(null);
                } else {
                    copy.presets.add(new Preset(preset.name, preset.provider, preset.apiUrl, preset.apiKey,
                            preset.model, preset.maxTokens, preset.anthropicVersion));
                }
            }
        }
        copy.activePreset = source.activePreset;
        copy.targetLanguage = source.targetLanguage;
        copy.userChatPrompt = source.userChatPrompt;
        copy.userItemPrompt = source.userItemPrompt;
        copy.properNounMode = source.properNounMode;
        copy.translationMode = source.translationMode;
        copy.shaft = source.shaft.copy();
        copy.enableCachePersistence = source.enableCachePersistence;
        copy.enablePeriodicSave = source.enablePeriodicSave;
        copy.periodicSaveInterval = source.periodicSaveInterval;
        copy.cacheMaxEntries = source.cacheMaxEntries;
        copy.backgroundInputTokensPerMinute = source.backgroundInputTokensPerMinute;
        copy.enableChatCompact = source.enableChatCompact;
        copy.compactTimeSeconds = source.compactTimeSeconds;
        copy.compactColorCode = source.compactColorCode;
        copy.buttonStyle = source.buttonStyle;
        copy.enableTranslateButton = source.enableTranslateButton;
        copy.chatCopyTrigger = source.chatCopyTrigger;
        copy.chatCopyKeepName = source.chatCopyKeepName;
        copy.chatCopyKeepCount = source.chatCopyKeepCount;
        copy.chatCopyKeepButton = source.chatCopyKeepButton;
        copy.outputMode = source.outputMode;
        copy.debug = source.debug;
        copy.ravengardMode = source.ravengardMode;
        copy.enableScreenTranslation = source.enableScreenTranslation;
        copy.enableEntityTranslation = source.enableEntityTranslation;
        copy.enableBossBarTranslation = source.enableBossBarTranslation;
        copy.enableNpcTranslation = source.enableNpcTranslation;
        copy.hideOwnSkyBlockRunes = source.hideOwnSkyBlockRunes;
        copy.hideOtherSkyBlockRunes = source.hideOtherSkyBlockRunes;
        copy.filterOtherRunesById = source.filterOtherRunesById;
        copy.hiddenOtherRunes = new LinkedHashSet<>(source.hiddenOtherRunes);
        copy.replaceBoundRunes = source.replaceBoundRunes;
        copy.localRunes = new LinkedHashMap<>(source.localRunes);
        copy.itemRunes = new LinkedHashMap<>(source.itemRunes);
        copy.enableConfigShortcut = source.enableConfigShortcut;
        copy.itemHintMode = source.itemHintMode;
        copy.enableCloudMetadataSync = source.enableCloudMetadataSync;
        copy.enableCloudPresetPackages = source.enableCloudPresetPackages;
        copy.enableCloudNotices = source.enableCloudNotices;
        copy.enabledCloudPresetIds = source.enabledCloudPresetIds == null
                ? new ArrayList<>() : new ArrayList<>(source.enabledCloudPresetIds);
        return copy;
    }

    static void validateAndNormalize(ModConfig candidate) {
        RunePart.validate(candidate.localRunes);
        OtherRuneFilter.validate(candidate.hiddenOtherRunes);
        RuneBindings.validate(candidate.itemRunes);
        if (candidate.shaft == null) throw new IllegalArgumentException("Missing ShaftComm settings");
        candidate.shaft.validate();
        if (candidate.chatCopyTrigger == null || !CHAT_COPY_TRIGGERS.contains(candidate.chatCopyTrigger)) {
            throw new IllegalArgumentException("invalid chat copy trigger");
        }
        if (candidate.itemHintMode == null || !List.of("auto", "always", "off").contains(candidate.itemHintMode)) {
            throw new IllegalArgumentException("invalid item hint mode");
        }
        if (candidate.periodicSaveInterval <= 0) {
            throw new IllegalArgumentException("invalid periodic save interval");
        }
        candidate.periodicSaveInterval = clampPeriodicSaveInterval(candidate.periodicSaveInterval);
        if (candidate.cacheMaxEntries <= 0 || candidate.maxTokens <= 0 || candidate.backgroundInputTokensPerMinute < 0
                || candidate.compactTimeSeconds < 0 || !Double.isFinite(candidate.temperature)) {
            throw new IllegalArgumentException("invalid numeric config");
        }
        if (candidate.presets == null) candidate.presets = new ArrayList<>();
        LinkedHashSet<String> presetNames = new LinkedHashSet<>();
        for (Preset preset : candidate.presets) {
            if (preset == null || preset.name == null || preset.name.isBlank()
                    || !presetNames.add(preset.name.trim()) || preset.maxTokens <= 0
                    || preset.apiUrl == null || preset.apiKey == null || preset.model == null
                    || preset.anthropicVersion == null
                    || preset.provider == null || !top.iencand.translex.client.translate.provider.AiProviders.all()
                    .containsKey(preset.provider.toLowerCase(java.util.Locale.ROOT))) {
                throw new IllegalArgumentException("invalid preset");
            }
            preset.name = preset.name.trim();
            preset.provider = preset.provider.toLowerCase(java.util.Locale.ROOT);
        }
        if (candidate.activePreset == null) candidate.activePreset = "";
        candidate.activePreset = candidate.activePreset.trim();
        if (!candidate.activePreset.isEmpty()
                && candidate.presets.stream().noneMatch(p -> p.name.equals(candidate.activePreset))) {
            throw new IllegalArgumentException("missing active preset");
        }
        if (candidate.provider == null || !top.iencand.translex.client.translate.provider.AiProviders.all()
                .containsKey(candidate.provider.toLowerCase(java.util.Locale.ROOT))) {
            throw new IllegalArgumentException("invalid provider");
        }
        candidate.provider = candidate.provider.toLowerCase(java.util.Locale.ROOT);
        String canonicalProtocol = top.iencand.translex.client.translate.model.TranslationFormatRegistry
                .canonicalId(candidate.styleProtocol);
        if (!List.of("SN", "TSP", "HYBRID").contains(canonicalProtocol)) {
            throw new IllegalArgumentException("invalid style protocol");
        }
        candidate.styleProtocol = "SN".equals(canonicalProtocol) ? "sN" : canonicalProtocol;
        if (candidate.outputMode == null || !List.of("chat", "temporary", "permanent")
                .contains(candidate.outputMode.toLowerCase(java.util.Locale.ROOT))) {
            throw new IllegalArgumentException("invalid output mode");
        }
        candidate.outputMode = candidate.outputMode.toLowerCase(java.util.Locale.ROOT);
        if (candidate.translationMode == null || !List.of("auto", "message_id", "text")
                .contains(candidate.translationMode.toLowerCase(java.util.Locale.ROOT))) {
            throw new IllegalArgumentException("invalid translation mode");
        }
        candidate.translationMode = candidate.translationMode.toLowerCase(java.util.Locale.ROOT);
        if (candidate.buttonStyle == null || !List.of("NORMAL", "COMPACT")
                .contains(candidate.buttonStyle.toUpperCase(java.util.Locale.ROOT))) {
            throw new IllegalArgumentException("invalid button style");
        }
        candidate.buttonStyle = candidate.buttonStyle.toUpperCase(java.util.Locale.ROOT);
        if (candidate.properNounMode == null || !List.of("keep", "translate", "item_only")
                .contains(candidate.properNounMode.toLowerCase(java.util.Locale.ROOT))) {
            throw new IllegalArgumentException("invalid proper noun mode");
        }
        candidate.properNounMode = candidate.properNounMode.toLowerCase(java.util.Locale.ROOT);
        if (findCompactFormatting(candidate.compactColorCode) == null) {
            throw new IllegalArgumentException("invalid compact color");
        }
        if (candidate.targetLanguage == null || candidate.targetLanguage.isBlank()) {
            candidate.targetLanguage = top.iencand.translex.client.translate.TranslationPrompts.DEFAULT_TARGET_LANGUAGE;
        }
        if (candidate.apiKey == null) candidate.apiKey = "";
        if (candidate.apiUrl == null || candidate.modelName == null || candidate.anthropicVersion == null
                || candidate.userChatPrompt == null || candidate.userItemPrompt == null
                || candidate.enabledCloudPresetIds == null) {
            throw new IllegalArgumentException("invalid config value");
        }
        candidate.enabledCloudPresetIds = parseCloudPresetIds(String.join(",", candidate.enabledCloudPresetIds));
    }

    /** 标记一项批处理或单条翻译活动开始。 */
    public static void beginTranslationActivity() {
        synchronized (RELOAD_LOCK) {
            activeTranslationActivities++;
        }
    }

    /** 标记翻译活动完成，并在计数归零后执行挂起的重载。 */
    public static void endTranslationActivity() {
        synchronized (RELOAD_LOCK) {
            if (activeTranslationActivities > 0) {
                activeTranslationActivities--;
            }
            if (activeTranslationActivities == 0 && reloadPending) {
                reloadPending = false;
                LOGGER.info("All translation activities finished; applying deferred config reload");
                if (pendingConfigDraft != null) publish(pendingConfigDraft);
            }
        }
    }

    /** 当前是否存在仍未完成的翻译活动。 */
    public static boolean hasActiveTranslationActivities() {
        synchronized (RELOAD_LOCK) {
            return activeTranslationActivities > 0;
        }
    }

    // Called under RELOAD_LOCK. Readers see either complete snapshot, never a partially parsed one.
    private static void publish(ModConfig config) {
        instance = config;
        pendingConfigDraft = null;
        reloadPending = false;
        ConsoleBroadcaster.broadcast("INFO", "Configuration applied.");
        for (ConfigReloadListener listener : listeners) {
            try {
                listener.onConfigReload(config);
            } catch (RuntimeException e) {
                LOGGER.error("Error in config reload listener", e);
            }
        }
    }

    private static ModConfig readSnapshot() {
        try {
            secretStore = null;
            ModConfig loaded = storage().read();
            readFailed = false;
            return loaded;
        } catch (IOException | RuntimeException failure) {
            // Parser errors may contain credentials. Never log exception text here.
            readFailed = true;
            LOGGER.error("Configuration read failed ({}). Retaining previous settings and blocking saves until a successful reload.",
                    failure.getClass().getSimpleName());
            return null;
        }
    }

    public static boolean saveConfig() {
        synchronized (RELOAD_LOCK) {
            ModConfig current = pendingConfigDraft != null ? pendingConfigDraft : instance;
            return current != null && saveConfig(copyConfig(current));
        }
    }

    private static boolean saveConfig(ModConfig config) {
        if (readFailed) return false;
        try {
            validateAndNormalize(config);
            storage().write(config);
            return true;
        } catch (IOException | RuntimeException failure) {
            LOGGER.error("Configuration save failed ({}).", failure.getClass().getSimpleName());
            return false;
        }
    }

    /** 内置两个预设（DeepSeek + Anthropic），含默认端点 URL。 */
    static List<Preset> builtinPresets() {
        List<Preset> list = new ArrayList<>();
        list.add(new Preset("DeepSeek", "openai",
                "https://api.deepseek.com/chat/completions", "YOUR_API_KEY_HERE",
                "deepseek-v4-flash", 4096, "2023-06-01"));
        list.add(new Preset("Anthropic (Claude)", "anthropic",
                "https://api.anthropic.com/v1/messages", "YOUR_API_KEY_HERE",
                "claude-sonnet-4-6", 4096, "2023-06-01"));
        return list;
    }
}
