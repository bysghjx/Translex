package top.iencand.translex.client.web;

import top.iencand.translex.client.shaft.ShaftConfig;
import top.iencand.translex.client.rune.RunePart;
import top.iencand.translex.client.rune.RuneBindings;
import top.iencand.translex.client.rune.OtherRuneFilter;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.reflect.TypeToken;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import top.iencand.translex.client.translate.TranslationRequester;
import okhttp3.Response;
import top.iencand.translex.client.spam.SpamFilterData;
import top.iencand.translex.client.spam.SpamHider;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import top.iencand.translex.client.config.LocalSecretStore;
import top.iencand.translex.client.config.ModConfig;
import top.iencand.translex.client.translate.cache.TranslationCacheManager;
import top.iencand.translex.client.translate.provider.AiProvider;
import top.iencand.translex.client.translate.provider.AiProviders;

import java.io.*;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * 基于 JDK 内置 {@link HttpServer} 的轻量 Web 控制台（零外部依赖）。
 *
 * <h3>双模静态资源挂载</h3>
 * <ol>
 *   <li>开发模式：{@code config/translex/dev.json} 中 isDevelopment=true，
 *       静态文件直接读取本地文件系统，支持浏览器 F5 热刷新。</li>
 *   <li>生产模式：通过 {@code Class.getResourceAsStream()} 读取 Jar 包内置
 *       {@code /assets/translex/web/} 下的文件。</li>
 * </ol>
 *
 * <h3>API 路由</h3>
 * <ul>
 *   <li>GET  /api/config       — ModConfig JSON（字段映射：modelName→model, translationPrompt→systemPrompt）</li>
 *   <li>POST /api/config/save  — JSON → ModConfig → TOML持久化 → 热重载</li>
 *   <li>GET  /api/metrics      — 可观测性指标 JSON</li>
 *   <li>GET  /api/traces       — 网络抓包记录</li>
 *   <li>GET/POST /api/debug/mode — WebUI 专用 Debug 开关（不写入 TOML）</li>
 *   <li>SSE  /api/debug/console— 长连接日志流</li>
 * </ul>
 */
public class WebServer {
    private final TranslationCacheManager cacheManager;

    public WebServer() { this(null); }

    public WebServer(TranslationCacheManager cacheManager) {
        this.cacheManager = cacheManager;
    }

    private static final OkHttpClient TEST_CLIENT = new OkHttpClient.Builder()
            .retryOnConnectionFailure(false)
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .writeTimeout(10, TimeUnit.SECONDS)
            .build();

    private static final Logger LOGGER = LoggerFactory.getLogger("TranslexWeb");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    private static final int DEFAULT_PORT = 25587;
    private static final String CLASSPATH_WEB = "/assets/translex/web";

    private static volatile int actualPort = DEFAULT_PORT;
    private static volatile String securityToken;

    /** 供外部（如 /translex config 命令）获取实际监听端口 */
    public static int getPort() { return actualPort; }
    /** 供外部（如 /translex config 命令）获取安全 Token，防止其他本地应用访问 API */
    public static String getToken() { return securityToken; }

    private HttpServer server;
    private ScheduledExecutorService metricsSaver;
    private Path metricsFile;

    public void start() {
        int port = resolvePort();
        boolean isDev = resolveDevMode();
        String webRoot = isDev ? resolveDevWebRoot() : null;

        // 指标持久化路径
        metricsFile = FabricLoader.getInstance().getConfigDir()
                .resolve("translex").resolve("metrics.json");

        // 从磁盘恢复上次运行的指标
        MetricsCollector.get().loadFromFile(metricsFile);

        try {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 0);

            // 注册路由
            server.createContext("/api/config",        this::handleGetConfig);
            server.createContext("/api/config/save",   this::handleSaveConfig);
            server.createContext("/api/cloud/notices", this::handleGetCloudNotices);
            server.createContext("/api/metrics",       this::handleGetMetrics);
            server.createContext("/api/recovery-stats", this::handleRecoveryStats);
            server.createContext("/api/traces",        this::handleGetTraces);
            server.createContext("/api/debug/mode",    this::handleDebugMode);
            server.createContext("/api/debug/console", this::handleSseConsole);
            // 兜底 — 静态文件服务
            server.createContext("/api/spam-filters",      this::handleGetSpamFilters);
            server.createContext("/api/spam-filters/save", this::handleSaveSpamFilters);
            server.createContext("/api/status",            this::handleGetStatus);
            server.createContext("/api/test",              this::handleTestConnection);
            server.createContext("/", ex -> handleStatic(ex, isDev, webRoot));

            server.setExecutor(Executors.newCachedThreadPool(r -> {
                Thread t = new Thread(r, "Translex-Http");
                t.setDaemon(true);
                return t;
            }));
            server.start();

            // 仅启动成功后才赋值，避免 /translex config 打开死链
            actualPort = port;
            securityToken = generateToken();

            // 每 5 分钟自动落盘
            metricsSaver = Executors.newSingleThreadScheduledExecutor(r -> {
                Thread t = new Thread(r, "Translex-MetricsSaver");
                t.setDaemon(true);
                return t;
            });
            metricsSaver.scheduleAtFixedRate(
                    () -> MetricsCollector.get().saveToFile(metricsFile),
                    5, 5, TimeUnit.MINUTES);

            LOGGER.info("[Web] {} mode — Dashboard at http://localhost:{}",
                    isDev ? "DEV" : "PROD", port);
        } catch (IOException e) {
            LOGGER.error("[Web] Failed to start HTTP server", e);
        }
    }

    public void stop() {
        // 停掉定时保存，立刻落盘一次
        if (metricsSaver != null) {
            metricsSaver.shutdown();
            try { metricsSaver.awaitTermination(2, TimeUnit.SECONDS); } catch (InterruptedException ignored) {}
        }
        if (metricsFile != null) {
            MetricsCollector.get().saveToFile(metricsFile);
        }
        if (server != null) {
            ConsoleBroadcaster.disconnectAll();
            server.stop(1);
            LOGGER.info("[Web] Server stopped.");
        }
    }

    // ================================================================
    // 路由处理器
    // ================================================================

    /** GET /api/config */
    private void handleGetConfig(HttpExchange ex) throws IOException {
        if (!checkToken(ex)) { sendForbidden(ex); return; }
        ModConfig.Draft snapshot = ModConfig.createDraft();
        ModConfig cfg = snapshot.config();
        JsonObject json = new JsonObject();
        json.add("versions", snapshot.versions());
        json.addProperty("readError", ModConfig.hasReadError());
        json.add("shaft", cfg.shaft.json());
        json.add("shaftSchema", ShaftEditorSchema.DATA);
        // Never send the stored API key back to the browser. An empty apiKey
        // means "leave the existing value unchanged" on save.
        json.addProperty("apiKey",                "");
        json.addProperty("apiKeySet",             LocalSecretStore.isConfigured(cfg.apiKey));
        json.addProperty("apiKeyMasked",          LocalSecretStore.mask(cfg.apiKey));
        json.addProperty("apiUrl",                cfg.apiUrl);
        json.addProperty("model",                 cfg.modelName);
        json.addProperty("provider",              cfg.provider);
        json.addProperty("maxTokens",             cfg.maxTokens);
        json.addProperty("anthropicVersion",      cfg.anthropicVersion);
        json.addProperty("temperature",           cfg.temperature);
        json.addProperty("structuredOutput",      cfg.structuredOutput);
        json.addProperty("activePreset",          cfg.activePreset);
        json.add("presets",                       buildPresetsJson(cfg.presets));
        json.add("availableProviders",            buildProvidersJson());
        json.addProperty("targetLanguage",        cfg.targetLanguage);
        json.addProperty("targetLanguageMode",    top.iencand.translex.client.translate.TranslationPrompts
                .deriveTargetLanguageMode(cfg.targetLanguage));
        json.addProperty("userChatPrompt",        cfg.userChatPrompt);
        json.addProperty("userItemPrompt",        cfg.userItemPrompt);
        json.addProperty("properNounMode",        cfg.properNounMode);
        json.addProperty("styleProtocol",         cfg.styleProtocol);
        json.addProperty("tspChecksum",          cfg.tspChecksum);
        json.addProperty("translationMode", cfg.translationMode);
        json.addProperty("buttonStyle",           cfg.buttonStyle);
        json.addProperty("enableTranslateButton",  cfg.enableTranslateButton);
        json.addProperty("outputMode",            cfg.outputMode);
        json.addProperty("itemHintMode",          cfg.itemHintMode);
        json.addProperty("chatCopyTrigger", cfg.chatCopyTrigger);
        json.addProperty("chatCopyKeepName", cfg.chatCopyKeepName);
        json.addProperty("chatCopyKeepCount", cfg.chatCopyKeepCount);
        json.addProperty("chatCopyKeepButton", cfg.chatCopyKeepButton);
        json.addProperty("ravengardMode",          cfg.ravengardMode);
        json.addProperty("enableScreenTranslation", cfg.enableScreenTranslation);
        json.addProperty("enableEntityTranslation", cfg.enableEntityTranslation);
        json.addProperty("enableBossBarTranslation", cfg.enableBossBarTranslation);
        json.addProperty("enableNpcTranslation", cfg.enableNpcTranslation);
        json.addProperty("hideOwnSkyBlockRunes", cfg.hideOwnSkyBlockRunes);
        json.addProperty("hideOtherSkyBlockRunes", cfg.hideOtherSkyBlockRunes);
        json.addProperty("filterOtherRunesById", cfg.filterOtherRunesById);
        json.add("hiddenOtherRunes", GSON.toJsonTree(cfg.hiddenOtherRunes));
        json.add("otherRuneOptions", GSON.toJsonTree(OtherRuneFilter.catalog().groups()));
        json.addProperty("replaceBoundRunes", cfg.replaceBoundRunes);
        json.add("localRunes", GSON.toJsonTree(cfg.localRunes));
        // The client thread publishes an immutable snapshot. Never read a live ItemStack on an HTTP thread.
        var equipment = RuneBindings.snapshot();
        json.add("runeEquipment", GSON.toJsonTree(equipment));
        var visibleBindings = new JsonObject();
        for (var item : equipment.values()) {
            if (item.bindable() && cfg.itemRunes.containsKey(item.key()))
                visibleBindings.addProperty(item.key(), cfg.itemRunes.get(item.key()));
        }
        json.add("itemRunes", visibleBindings);
        json.add("runeOptions", GSON.toJsonTree(RunePart.palette()));
        json.addProperty("runeLayerLimit", RunePart.MAX_LAYERS);
        json.addProperty("enableConfigShortcut", cfg.enableConfigShortcut);
        json.addProperty("enableCloudMetadataSync", cfg.enableCloudMetadataSync);
        json.addProperty("enableCloudPresetPackages", cfg.enableCloudPresetPackages);
        json.addProperty("enableCloudNotices", cfg.enableCloudNotices);
        json.addProperty("enabledCloudPresetIdsText", cfg.enabledCloudPresetIds == null
                ? "" : String.join(", ", cfg.enabledCloudPresetIds));
        JsonArray availableCloudPresets = new JsonArray();
        for (String id : top.iencand.translex.client.cloud.CloudPresetSync.availablePackageIds()) {
            availableCloudPresets.add(id);
        }
        json.add("availableCloudPresetIds", availableCloudPresets);
        JsonArray loadedCloudPresets = new JsonArray();
        for (String id : top.iencand.translex.client.cloud.CloudPresetSync.loadedPackageIds()) {
            loadedCloudPresets.add(id);
        }
        json.add("loadedCloudPresetIds", loadedCloudPresets);
        json.addProperty("enableCachePersistence",cfg.enableCachePersistence);
        json.addProperty("enablePeriodicSave",    cfg.enablePeriodicSave);
        json.addProperty("periodicSaveInterval",  cfg.periodicSaveInterval);
        json.addProperty("cacheMaxEntries",       cfg.cacheMaxEntries);
        json.addProperty("backgroundInputTokensPerMinute", cfg.backgroundInputTokensPerMinute);
        json.addProperty("enableChatCompact",     cfg.enableChatCompact);
        json.addProperty("compactTimeSeconds",    cfg.compactTimeSeconds);
        json.addProperty("compactColorCode",      cfg.compactColorCode);
        json.addProperty("webDebug",            WebDebugMode.isEnabled());
        sendJson(ex, 200, json);
    }

    /** GET /api/cloud/notices */
    private void handleGetCloudNotices(HttpExchange ex) throws IOException {
        if (!checkToken(ex)) { sendForbidden(ex); return; }
        if (!"GET".equalsIgnoreCase(ex.getRequestMethod())) {
            sendJson(ex, 405, errorJson("Method not allowed"));
            return;
        }
        JsonObject json = new JsonObject();
        boolean enabled = ModConfig.get().enableCloudNotices;
        json.addProperty("enabled", enabled);
        JsonArray announcements = new JsonArray();
        if (enabled) {
            top.iencand.translex.client.cloud.CloudNoticeView view =
                    top.iencand.translex.client.cloud.CloudNoticeView.current();
            json.addProperty("state", view.state() == null ? "IDLE" : view.state().name());
            json.addProperty("latestVersion", view.latestVersion());
            json.addProperty("updatedAt", view.updatedAt() == null ? null : view.updatedAt().toString());
            json.addProperty("downloadUrl", view.downloadUrl() == null ? null : view.downloadUrl().toString());
            json.addProperty("changelogUrl", view.changelogUrl() == null ? null : view.changelogUrl().toString());
            top.iencand.translex.client.cloud.CloudMetadataSync.Status status =
                    top.iencand.translex.client.cloud.CloudMetadataSync.currentStatus();
            json.addProperty("lastSuccessAt", status == null || status.lastSuccessAt() == null
                    ? null : status.lastSuccessAt().toString());
            json.addProperty("error", status == null ? null : status.error());
            for (top.iencand.translex.client.cloud.CloudModels.Announcement notice : view.announcements()) {
                JsonObject item = new JsonObject();
                item.addProperty("id", notice.id());
                item.addProperty("level", notice.level().name());
                item.addProperty("title", notice.title());
                item.addProperty("message", notice.message());
                announcements.add(item);
            }
        } else {
            json.addProperty("state", "DISABLED");
        }
        json.add("announcements", announcements);
        sendJson(ex, 200, json);
    }

    /** POST /api/config/save */
    private void handleSaveConfig(HttpExchange ex) throws IOException {
        if (!checkToken(ex)) { sendForbidden(ex); return; }
        if (!"POST".equalsIgnoreCase(ex.getRequestMethod())) {
            sendJson(ex, 405, errorJson("Method not allowed"));
            return;
        }
        try {
            String body = readBody(ex);
            JsonObject input = JsonParser.parseString(body).getAsJsonObject();
            ModConfig.Draft draft = ModConfig.createDraft();
            ModConfig cfg = draft.config();
            boolean changed = false;
            if (input.has("shaft")) {
                if (!input.get("shaft").isJsonObject()) throw new IllegalArgumentException("Invalid ShaftComm settings");
                JsonObject options = cfg.shaft.json();
                input.getAsJsonObject("shaft").entrySet().forEach(e -> options.add(e.getKey(), e.getValue()));
                cfg.shaft = ShaftConfig.read(options);
                changed = true;
            }
            List<String> requestedCloudPresetIds = null;
            if (input.has("enabledCloudPresetIdsText")) {
                try {
                    requestedCloudPresetIds = ModConfig.parseCloudPresetIds(
                            configString(input, "enabledCloudPresetIdsText", ""));
                } catch (IllegalArgumentException invalidId) {
                    sendJson(ex, 400, errorJson("Invalid configuration field"));
                    return;
                }
            }

            String incomingApiKey = configString(input, "apiKey", "");
            boolean clearApiKey = input.has("clearApiKey") && configBoolean(input, "clearApiKey");
            String requestedActivePreset = input.has("activePreset")
                    ? configString(input, "activePreset", "") : cfg.activePreset;
            if (input.has("presets") && !input.get("presets").isJsonArray()) {
                sendJson(ex, 400, errorJson("Invalid configuration field"));
                return;
            }
            List<ModConfig.Preset> previousPresets = cfg.presets;
            List<ModConfig.Preset> updatedPresets = input.has("presets")
                    ? parsePresets(input.getAsJsonArray("presets"), cfg,
                        input.has("versions") && input.getAsJsonObject("versions").has("connection"))
                    : previousPresets;
            ModConfig.Preset requestedPreset = findPreset(updatedPresets, requestedActivePreset);
            if (input.has("activePreset") && requestedPreset != null && !clearApiKey
                    && !isIncomingApiKey(incomingApiKey)) {
                // Keep the chosen credential and endpoint together, even for partial updates.
                String nextUrl = configString(input, "apiUrl", requestedPreset.apiUrl);
                String nextProvider = configString(input, "provider", requestedPreset.provider);
                if (LocalSecretStore.isConfigured(requestedPreset.apiKey)
                        && !LocalSecretStore.sameService(nextUrl, nextProvider, requestedPreset.apiUrl, requestedPreset.provider)) {
                    sendJson(ex, 400, errorJson("Enter a key for the changed service"));
                    return;
                }
                cfg.apiUrl = nextUrl;
                cfg.provider = nextProvider;
                cfg.modelName = requestedPreset.model;
                cfg.maxTokens = requestedPreset.maxTokens;
                cfg.anthropicVersion = requestedPreset.anthropicVersion;
            }

            if (requestedPreset == null || !input.has("activePreset")) {
                String url = configString(input, "apiUrl", cfg.apiUrl);
                String provider = configString(input, "provider", cfg.provider);
                if (!LocalSecretStore.sameService(url, provider, cfg.apiUrl, cfg.provider)) {
                    if (!clearApiKey && !isIncomingApiKey(incomingApiKey) && LocalSecretStore.isConfigured(cfg.apiKey)) {
                        boolean stale = input.has("versions") && !draft.versions().get("connection")
                                .equals(input.getAsJsonObject("versions").get("connection"));
                        sendJson(ex, stale ? 409 : 400, errorJson(stale
                                ? "Connection changed" : "Enter a key for the changed service"));
                        return;
                    }
                    // An edited endpoint becomes a custom connection. Do not replace the old preset's key.
                    if (!input.has("activePreset")) {
                        requestedPreset = null;
                        cfg.activePreset = "";
                    }
                }
            }

            // The browser never receives the current key. Blank means preserve
            // the server-side value; an explicit clearApiKey is required to
            // remove it. Applying a saved preset can switch the active key
            // without exposing that key to JavaScript.
            if (clearApiKey) {
                cfg.apiKey = "";
                changed = true;
            } else if (isIncomingApiKey(incomingApiKey)) {
                cfg.apiKey = incomingApiKey;
                if (requestedPreset != null) requestedPreset.apiKey = incomingApiKey;
                changed = true;
            } else if (input.has("activePreset") && requestedPreset != null) {
                String requestedKey = effectivePresetApiKey(requestedPreset.apiKey);
                if (!requestedKey.equals(cfg.apiKey)) {
                    cfg.apiKey = requestedKey;
                    changed = true;
                }
            }
            if (clearApiKey && requestedPreset != null) {
                // The API key field represents the active connection. When a
                // preset is selected, clearing it must clear that preset too.
                requestedPreset.apiKey = "";
            }
            if (input.has("apiUrl"))       { cfg.apiUrl = configString(input, "apiUrl", ""); changed = true; }
            if (input.has("model"))        { cfg.modelName = configString(input, "model", ""); changed = true; }
            if (input.has("provider"))     { cfg.provider = configString(input, "provider", ""); changed = true; }
            if (input.has("maxTokens"))    { cfg.maxTokens = configInt(input, "maxTokens"); changed = true; }
            if (input.has("anthropicVersion")) { cfg.anthropicVersion = configString(input, "anthropicVersion", ""); changed = true; }
            if (input.has("temperature"))       { cfg.temperature = configDouble(input, "temperature"); changed = true; }
            if (input.has("structuredOutput"))  { cfg.structuredOutput = configBoolean(input, "structuredOutput"); changed = true; }
            if (input.has("activePreset")) { cfg.activePreset = configString(input, "activePreset", ""); changed = true; }
            if (input.has("presets") && input.get("presets").isJsonArray()) {
                cfg.presets = updatedPresets;
                changed = true;
            }
            if (input.has("targetLanguage")) {
                String tl = configString(input, "targetLanguage", "");
                cfg.targetLanguage = (tl == null || tl.isBlank())
                        ? top.iencand.translex.client.translate.TranslationPrompts.DEFAULT_TARGET_LANGUAGE
                        : tl;
                changed = true;
            }
            if (input.has("userChatPrompt")) { cfg.userChatPrompt = configString(input, "userChatPrompt", ""); changed = true; }
            if (input.has("userItemPrompt")) { cfg.userItemPrompt = configString(input, "userItemPrompt", ""); changed = true; }
            if (input.has("properNounMode")) { cfg.properNounMode = configString(input, "properNounMode", ""); changed = true; }
            if (input.has("styleProtocol"))  { cfg.styleProtocol = configString(input, "styleProtocol", ""); changed = true; }
            if (input.has("tspChecksum"))   { cfg.tspChecksum = configBoolean(input, "tspChecksum"); changed = true; }
            if (input.has("translationMode"))    { cfg.translationMode = configString(input, "translationMode", ""); changed = true; }
            if (input.has("buttonStyle"))   { cfg.buttonStyle = configString(input, "buttonStyle", ""); changed = true; }
            if (input.has("enableTranslateButton")) { cfg.enableTranslateButton = configBoolean(input, "enableTranslateButton"); changed = true; }
            if (input.has("outputMode"))    { cfg.outputMode = configString(input, "outputMode", ""); changed = true; }
            if (input.has("itemHintMode"))  { cfg.itemHintMode = configString(input, "itemHintMode", ""); changed = true; }
            if (input.has("chatCopyTrigger")) { cfg.chatCopyTrigger = configString(input, "chatCopyTrigger", ""); changed = true; }
            if (input.has("chatCopyKeepName")) { cfg.chatCopyKeepName = configBoolean(input, "chatCopyKeepName"); changed = true; }
            if (input.has("chatCopyKeepCount")) { cfg.chatCopyKeepCount = configBoolean(input, "chatCopyKeepCount"); changed = true; }
            if (input.has("chatCopyKeepButton")) { cfg.chatCopyKeepButton = configBoolean(input, "chatCopyKeepButton"); changed = true; }
            if (input.has("ravengardMode")) { cfg.ravengardMode = configBoolean(input, "ravengardMode"); changed = true; }
            if (input.has("enableScreenTranslation")) { cfg.enableScreenTranslation = configBoolean(input, "enableScreenTranslation"); changed = true; }
            if (input.has("enableEntityTranslation")) { cfg.enableEntityTranslation = configBoolean(input, "enableEntityTranslation"); changed = true; }
            if (input.has("enableBossBarTranslation")) { cfg.enableBossBarTranslation = configBoolean(input, "enableBossBarTranslation"); changed = true; }
            if (input.has("enableNpcTranslation")) { cfg.enableNpcTranslation = configBoolean(input, "enableNpcTranslation"); changed = true; }
            if (input.has("hideOwnSkyBlockRunes")) { cfg.hideOwnSkyBlockRunes = configBoolean(input, "hideOwnSkyBlockRunes"); changed = true; }
            if (input.has("hideOtherSkyBlockRunes")) { cfg.hideOtherSkyBlockRunes = configBoolean(input, "hideOtherSkyBlockRunes"); changed = true; }
            if (input.has("filterOtherRunesById")) { cfg.filterOtherRunesById = configBoolean(input, "filterOtherRunesById"); changed = true; }
            if (input.has("hiddenOtherRunes")) {
                if (!input.get("hiddenOtherRunes").isJsonArray()) throw new IllegalArgumentException("Expected a list of rune IDs");
                var ids = input.getAsJsonArray("hiddenOtherRunes");
                if (ids.size() > OtherRuneFilter.MAX_IDS) throw new IllegalArgumentException("Too many rune IDs");
                var available = OtherRuneFilter.catalog().ids();
                var selection = new java.util.LinkedHashSet<String>();
                for (var value : ids) {
                    if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString())
                        throw new IllegalArgumentException("Expected a rune ID");
                    String id = OtherRuneFilter.normalize(value.getAsString());
                    if (!available.contains(id) && !cfg.hiddenOtherRunes.contains(id))
                        throw new IllegalArgumentException("Unknown rune ID");
                    if (!selection.add(id)) throw new IllegalArgumentException("Duplicate rune ID");
                }
                cfg.hiddenOtherRunes = selection;
                changed = true;
            }
            if (input.has("replaceBoundRunes")) { cfg.replaceBoundRunes = configBoolean(input, "replaceBoundRunes"); changed = true; }
            if (input.has("itemRunes")) {
                if (!input.get("itemRunes").isJsonObject()) throw new IllegalArgumentException("Invalid item bindings");
                var equipment = RuneBindings.snapshot();
                var edits = input.getAsJsonObject("itemRunes");
                for (var entry : edits.entrySet()) {
                    String key = entry.getKey();
                    var part = RuneBindings.partOf(key);
                    var item = equipment.get(part.options.key());
                    if (item == null || !item.key().equals(key)) {
                        var expired = errorJson("Equipped item changed");
                        expired.addProperty("runeItemChanged", true);
                        sendJson(ex, 409, expired);
                        return;
                    }
                    if (entry.getValue().isJsonNull()) {
                        cfg.itemRunes.remove(key);
                    } else {
                        String style = configString(edits, key, "");
                        var previous = RunePart.layers(RuneBindings.selected(part, key, cfg.localRunes, cfg.itemRunes));
                        RuneBindings.set(cfg.itemRunes, key, style);
                        for (String layer : RunePart.layers(style)) {
                            if (!part.selectable(layer) && !previous.contains(layer))
                                throw new IllegalArgumentException("Missing item rune style");
                        }
                    }
                    changed = true;
                }
            }
            if (input.has("localRunes")) {
                if (!input.get("localRunes").isJsonObject()) throw new IllegalArgumentException("Invalid rune settings");
                JsonObject looks = input.getAsJsonObject("localRunes");
                var previousLooks = java.util.Map.copyOf(cfg.localRunes);
                cfg.localRunes.clear();
                for (String slot : looks.keySet()) {
                    var part = RunePart.forKey(slot);
                    String value = configString(looks, slot, "");
                    part.set(cfg.localRunes, value);
                    for (String layer : RunePart.layers(value)) {
                        if (!part.selectable(layer) && !RunePart.layers(part.get(previousLooks)).contains(layer))
                            throw new IllegalArgumentException("Missing rune style");
                    }
                }
                changed = true;
            }
            if (input.has("enableConfigShortcut")) { cfg.enableConfigShortcut = configBoolean(input, "enableConfigShortcut"); changed = true; }
            if (input.has("enableCloudMetadataSync")) { cfg.enableCloudMetadataSync = configBoolean(input, "enableCloudMetadataSync"); changed = true; }
            if (input.has("enableCloudPresetPackages")) { cfg.enableCloudPresetPackages = configBoolean(input, "enableCloudPresetPackages"); changed = true; }
            if (input.has("enableCloudNotices")) { cfg.enableCloudNotices = configBoolean(input, "enableCloudNotices"); changed = true; }
            if (requestedCloudPresetIds != null) { cfg.enabledCloudPresetIds = requestedCloudPresetIds; changed = true; }
            if (input.has("enableCachePersistence")) { cfg.enableCachePersistence = configBoolean(input, "enableCachePersistence"); changed = true; }
            if (input.has("enablePeriodicSave"))     { cfg.enablePeriodicSave = configBoolean(input, "enablePeriodicSave"); changed = true; }
            if (input.has("periodicSaveInterval"))   {
                long interval = configLong(input, "periodicSaveInterval");
                if (interval <= 0) throw new IllegalArgumentException("Invalid configuration field");
                cfg.periodicSaveInterval = ModConfig.clampPeriodicSaveInterval(interval);
                changed = true;
            }
            if (input.has("backgroundInputTokensPerMinute")) {
                cfg.backgroundInputTokensPerMinute = configInt(input, "backgroundInputTokensPerMinute");
                changed = true;
            }
            if (input.has("cacheMaxEntries"))        { cfg.cacheMaxEntries = configInt(input, "cacheMaxEntries"); changed = true; }
            if (input.has("enableChatCompact"))      { cfg.enableChatCompact = configBoolean(input, "enableChatCompact"); changed = true; }
            if (input.has("compactTimeSeconds"))     { cfg.compactTimeSeconds = configInt(input, "compactTimeSeconds"); changed = true; }
            if (input.has("compactColorCode"))       { cfg.compactColorCode = configString(input, "compactColorCode", ""); changed = true; }
            if (changed) {
                JsonObject expected = input.has("versions") ? input.getAsJsonObject("versions") : null;
                ModConfig.DraftCommit commit = ModConfig.commitDraft(draft, expected);
                if (!commit.saved()) {
                    if ("conflict".equals(commit.error())) {
                        sendJson(ex, 409, errorJson("Configuration changed in another editor"));
                        return;
                    }
                    if (ModConfig.hasReadError()) {
                    sendJson(ex, 423, errorJson("Repair the configuration and run /translex reload before saving"));
                    return;
                }
                int status = "write".equals(commit.error()) ? 500 : 400;
                    sendJson(ex, status, errorJson("write".equals(commit.error())
                            ? "Unable to save configuration" : "Invalid configuration field"));
                    return;
                }
                JsonObject result = new JsonObject();
                result.addProperty("success", true);
                result.addProperty("reloaded", commit.reloadedNow());
                result.addProperty("message", commit.reloadedNow()
                        ? "Config saved & reloaded"
                        : "Config saved; reload deferred until active translations finish");
                sendJson(ex, 200, result);
            } else {
                sendJson(ex, 400, errorJson("No fields changed"));
            }
        } catch (ShaftConfig.InvalidField invalid) {
            JsonObject error = errorJson("Invalid ShaftComm option");
            error.addProperty("shaftField", invalid.field);
            sendJson(ex, 400, error);
        } catch (Exception e) {
            LOGGER.warn("[Web] Rejected invalid configuration update");
            sendJson(ex, 400, errorJson("Invalid configuration field"));
        }
    }

    /** 构造可用供应商列表 JSON：[{id, name}] */
    private static JsonArray buildProvidersJson() {
        JsonArray arr = new JsonArray();
        for (AiProvider p : AiProviders.all().values()) {
            JsonObject o = new JsonObject();
            o.addProperty("id", p.id());
            o.addProperty("name", p.displayName());
            arr.add(o);
        }
        return arr;
    }

    /** 把前端传来的预设数组解析为 ModConfig.Preset 列表。 */
    private static JsonArray buildPresetsJson(List<ModConfig.Preset> presets) {
        JsonArray arr = new JsonArray();
        if (presets == null) return arr;
        for (ModConfig.Preset p : presets) {
            if (p == null || p.name == null || p.name.isBlank()) continue;
            JsonObject o = new JsonObject();
            o.addProperty("name", p.name);
            o.addProperty("provider", p.provider);
            o.addProperty("apiUrl", p.apiUrl);
            o.addProperty("apiKey", "");
            o.addProperty("apiKeySet", LocalSecretStore.isConfigured(p.apiKey));
            o.addProperty("apiKeyMasked", LocalSecretStore.mask(p.apiKey));
            o.addProperty("model", p.model);
            o.addProperty("maxTokens", p.maxTokens);
            o.addProperty("anthropicVersion", p.anthropicVersion);
            arr.add(o);
        }
        return arr;
    }

    private static List<ModConfig.Preset> parsePresets(
            JsonArray arr, ModConfig saved, boolean versioned) {
        List<ModConfig.Preset> list = new ArrayList<>();
        for (JsonElement el : arr) {
            if (!el.isJsonObject()) throw new IllegalArgumentException("Invalid preset");
            JsonObject o = el.getAsJsonObject();
            ModConfig.Preset p = new ModConfig.Preset();
            p.name = configString(o, "name", "");
            if (p.name.isBlank()) throw new IllegalArgumentException("Invalid preset");
            p.provider = configString(o, "provider", "openai");
            p.apiUrl = configString(o, "apiUrl", "");
            String incomingApiKey = configString(o, "apiKey", "");
            if (isIncomingApiKey(incomingApiKey)) {
                p.apiKey = incomingApiKey;
            } else {
                boolean copy = o.has("copyKeyFrom");
                if (copy && !versioned) throw new IllegalArgumentException("Missing connection version");
                String source = copy ? configString(o, "copyKeyFrom", "") : p.name;
                ModConfig.Preset old = findPreset(saved.presets, source);
                if (copy && !source.isEmpty() && old == null) throw new IllegalArgumentException("Unknown preset");
                if (old != null || copy) {
                    String key = old == null ? saved.apiKey : old.apiKey;
                    String url = old == null ? saved.apiUrl : old.apiUrl;
                    String provider = old == null ? saved.provider : old.provider;
                    if (LocalSecretStore.isConfigured(key) && !LocalSecretStore.sameService(p.apiUrl, p.provider, url, provider)) {
                        throw new IllegalArgumentException("Cannot reuse a key for another service");
                    }
                    p.apiKey = key;
                }
            }
            p.model = configString(o, "model", "");
            p.maxTokens = o.has("maxTokens") && !o.get("maxTokens").isJsonNull()
                    ? configInt(o, "maxTokens") : 4096;
            p.anthropicVersion = configString(o, "anthropicVersion", "2023-06-01");
            list.add(p);
        }
        return list;
    }

    private static ModConfig.Preset findPreset(List<ModConfig.Preset> presets, String name) {
        if (presets == null || name == null || name.isBlank()) return null;
        for (ModConfig.Preset p : presets) {
            if (p != null && name.equals(p.name)) return p;
        }
        return null;
    }

    private static String effectivePresetApiKey(String value) {
        return LocalSecretStore.isConfigured(value) ? value : "";
    }

    private static boolean isIncomingApiKey(String value) {
        return LocalSecretStore.isConfigured(value) && !LocalSecretStore.isEncrypted(value);
    }

    private static String optString(JsonObject o, String key, String def) {
        return o.has(key) && !o.get(key).isJsonNull() ? o.get(key).getAsString() : def;
    }

    private static String configString(JsonObject o, String key, String def) {
        if (!o.has(key) || o.get(key).isJsonNull()) return def;
        if (!o.get(key).isJsonPrimitive() || !o.getAsJsonPrimitive(key).isString()) {
            throw new IllegalArgumentException("Invalid configuration field");
        }
        return o.get(key).getAsString();
    }

    private static boolean configBoolean(JsonObject o, String key) {
        if (!o.has(key) || !o.get(key).isJsonPrimitive() || !o.getAsJsonPrimitive(key).isBoolean()) {
            throw new IllegalArgumentException("Invalid configuration field");
        }
        return o.get(key).getAsBoolean();
    }

    private static int configInt(JsonObject o, String key) {
        try {
            if (!o.has(key) || !o.get(key).isJsonPrimitive() || !o.getAsJsonPrimitive(key).isNumber()) {
                throw new IllegalArgumentException("Invalid configuration field");
            }
            return o.get(key).getAsBigDecimal().intValueExact();
        } catch (NumberFormatException | ArithmeticException invalid) {
            throw new IllegalArgumentException("Invalid configuration field");
        }
    }

    private static long configLong(JsonObject o, String key) {
        try {
            if (!o.has(key) || !o.get(key).isJsonPrimitive() || !o.getAsJsonPrimitive(key).isNumber()) {
                throw new IllegalArgumentException("Invalid configuration field");
            }
            return o.get(key).getAsBigDecimal().longValueExact();
        } catch (NumberFormatException | ArithmeticException invalid) {
            throw new IllegalArgumentException("Invalid configuration field");
        }
    }

    private static double configDouble(JsonObject o, String key) {
        if (!o.has(key) || !o.get(key).isJsonPrimitive() || !o.getAsJsonPrimitive(key).isNumber()) {
            throw new IllegalArgumentException("Invalid configuration field");
        }
        double value = o.get(key).getAsDouble();
        if (!Double.isFinite(value)) throw new IllegalArgumentException("Invalid configuration field");
        return value;
    }

    /** GET /api/metrics */
    private void handleGetMetrics(HttpExchange ex) throws IOException {
        if (!checkToken(ex)) { sendForbidden(ex); return; }
        MetricsCollector mc = MetricsCollector.get();
        JsonObject json = new JsonObject();
        json.addProperty("localHits",            mc.getLocalHits());
        json.addProperty("localCacheWrites",     mc.getLocalCacheWrites());
        json.addProperty("aiRequests",           mc.getAiRequests());
        json.addProperty("totalEstimatedTokens",     mc.getTotalEstimatedTokens());
        json.addProperty("totalSavedTokens",         mc.getTotalSavedTokens());
        json.addProperty("totalActualPromptTokens",  mc.getTotalActualPromptTokens());
        json.addProperty("totalActualCompletionTokens", mc.getTotalActualCompletionTokens());
        json.addProperty("totalActualCachedPromptTokens", mc.getTotalActualCachedPromptTokens());
        json.addProperty("totalCacheObservedPromptTokens", mc.getTotalCacheObservedPromptTokens());
        json.addProperty("totalActualTokens",        mc.getTotalActualTokens());
        json.addProperty("hasActualTokenData",      mc.hasActualTokenData());
        json.add("latencyHistory",               GSON.toJsonTree(mc.getLatencyHistory()));
        json.add("tokenHistory",                 GSON.toJsonTree(mc.getTokenHistory()));
        json.addProperty("sseClientCount",       ConsoleBroadcaster.getClientCount());
        var diagnostics = CacheDiagnostics.get().snapshot();
        if (cacheManager != null) {
            var counts = cacheManager.counts();
            diagnostics.addProperty("memoryEntries", counts.memory());
            diagnostics.addProperty("indexedEntries", counts.indexed());
            diagnostics.addProperty("pendingEntries", counts.pending());
        }
        json.add("cacheDiagnostics", diagnostics);
        sendJson(ex, 200, json);
    }

    /** GET /api/status — 首屏汇总（Dashboard 初始化用，减少首屏请求数）。 */
    /** GET /api/recovery-stats - TSP v1.1 Recovery 统计 */
    private void handleRecoveryStats(HttpExchange ex) throws IOException {
        if (!checkToken(ex)) { sendForbidden(ex); return; }
        tsp.RecoveryStats stats = tsp.RecoveryStats.getInstance();
        JsonObject json = new JsonObject();
        json.addProperty("parseCount", stats.parseCount());
        json.addProperty("perfectParses", stats.perfectParses());
        json.addProperty("recoveredParses", stats.recoveredParses());
        json.addProperty("failedParses", stats.failedParses());
        json.addProperty("tokenRepaired", stats.tokenRepaired());
        json.addProperty("tokenAmbiguous", stats.tokenAmbiguous());
        json.addProperty("tokenInvalid", stats.tokenInvalid());
        json.addProperty("tokenMissing", stats.tokenMissing());
        json.addProperty("healthScore", stats.healthScore());
        sendJson(ex, 200, json);
    }

    private void handleGetStatus(HttpExchange ex) throws IOException {
        if (!checkToken(ex)) { sendForbidden(ex); return; }
        ModConfig cfg = ModConfig.get();
        MetricsCollector mc = MetricsCollector.get();
        JsonObject json = new JsonObject();
        json.addProperty("connected",        ConsoleBroadcaster.getClientCount() > 0);
        json.addProperty("sseClientCount",   ConsoleBroadcaster.getClientCount());
        json.addProperty("provider",         cfg.provider);
        json.addProperty("apiUrl",           cfg.apiUrl);
        json.addProperty("model",            cfg.modelName);
        json.addProperty("translationMode",  cfg.translationMode);
        json.addProperty("webDebug",         WebDebugMode.isEnabled());
        json.addProperty("consoleHistorySize", ConsoleBroadcaster.getHistorySize());
        json.addProperty("localHits",        mc.getLocalHits());
        json.addProperty("aiRequests",       mc.getAiRequests());
        sendJson(ex, 200, json);
    }

    /** GET/POST /api/debug/mode — 仅控制 WebUI 运行时 Debug，不落盘。 */
    private void handleDebugMode(HttpExchange ex) throws IOException {
        if (!checkToken(ex)) { sendForbidden(ex); return; }
        if ("GET".equalsIgnoreCase(ex.getRequestMethod())) {
            JsonObject json = new JsonObject();
            json.addProperty("enabled", WebDebugMode.isEnabled());
            json.addProperty("historySize", ConsoleBroadcaster.getHistorySize());
            sendJson(ex, 200, json);
            return;
        }
        if (!"POST".equalsIgnoreCase(ex.getRequestMethod())) {
            sendJson(ex, 405, errorJson("Method not allowed"));
            return;
        }
        try {
            JsonObject input = JsonParser.parseString(readBody(ex)).getAsJsonObject();
            if (!input.has("enabled")) {
                sendJson(ex, 400, errorJson("Missing enabled"));
                return;
            }
            boolean enabled = input.get("enabled").getAsBoolean();
            WebDebugMode.setEnabled(enabled);
            ConsoleBroadcaster.broadcast("INFO",
                    "Web Debug mode " + (enabled ? "enabled" : "disabled")
                            + " — TSP processing details " + (enabled ? "will be shown" : "are hidden in WebUI"));
            JsonObject result = new JsonObject();
            result.addProperty("success", true);
            result.addProperty("enabled", WebDebugMode.isEnabled());
            result.addProperty("historySize", ConsoleBroadcaster.getHistorySize());
            sendJson(ex, 200, result);
        } catch (Exception e) {
            sendJson(ex, 400, errorJson("Invalid request body: " + e.getMessage()));
        }
    }

    /**
     * POST /api/test — 连接测试。用前端表单当前值（未必已保存）构造一个最小翻译请求，
     * 同步等待响应，返回成功/HTTP码/延迟/响应片段。不记 metrics/trace，不触 Minecraft 主线程。
     * 注意：会消耗少量 token。
     */
    private void handleTestConnection(HttpExchange ex) throws IOException {
        if (!checkToken(ex)) { sendForbidden(ex); return; }
        if (!"POST".equalsIgnoreCase(ex.getRequestMethod())) {
            sendJson(ex, 405, errorJson("Method not allowed"));
            return;
        }
        String provider, apiUrl, apiKey, model, anthropicVersion;
        int maxTokens;
        JsonObject input;
        try {
            input = JsonParser.parseString(readBody(ex)).getAsJsonObject();
            provider = optString(input, "provider", "openai");
            apiUrl = optString(input, "apiUrl", "");
            apiKey = optString(input, "apiKey", "");
            if (input.has("clearApiKey") && configBoolean(input, "clearApiKey") && !isIncomingApiKey(apiKey)) {
                sendJson(ex, 200, testResult(false, 0, 0, "API key pending removal", null));
                return;
            }
            model = optString(input, "model", "");
            anthropicVersion = optString(input, "anthropicVersion", "2023-06-01");
            maxTokens = input.has("maxTokens") && !input.get("maxTokens").isJsonNull()
                    ? input.get("maxTokens").getAsInt() : 64;
        } catch (Exception e) {
            sendJson(ex, 400, errorJson("Invalid request body: " + e.getMessage()));
            return;
        }

        if (!isIncomingApiKey(apiKey)) {
            ModConfig.Draft snapshot = ModConfig.createDraft();
            if (input.has("connectionVersion")
                    && !snapshot.versions().get("connection").equals(input.get("connectionVersion"))) {
                sendJson(ex, 409, testResult(false, 0, 0, "Connection changed; reload settings", null));
                return;
            }
            ModConfig cfg = snapshot.config();
            // The test form may supply an unsaved preset selection. Use the
            // already parsed request object; the request body is one-shot.
            String presetName = optString(input, "activePreset", cfg.activePreset);
            ModConfig.Preset preset = findPreset(cfg.presets, presetName);
            apiKey = presetName.isBlank() ? cfg.apiKey
                    : preset == null ? "" : effectivePresetApiKey(preset.apiKey);
            if (isIncomingApiKey(apiKey) && !LocalSecretStore.sameService(apiUrl, provider,
                    preset == null ? cfg.apiUrl : preset.apiUrl, preset == null ? cfg.provider : preset.provider)) {
                sendJson(ex, 400, testResult(false, 0, 0, "Enter a key for the changed service", null));
                return;
            }
        }

        if (!isIncomingApiKey(apiKey)) {
            sendJson(ex, 200, testResult(false, 0, 0, "API key missing", null));
            return;
        }
        if (apiUrl.isBlank() || model.isBlank()) {
            sendJson(ex, 200, testResult(false, 0, 0, "API URL or model missing", null));
            return;
        }

        AiProvider aiProvider = AiProviders.get(provider);
        long start = System.currentTimeMillis();
        Request request;
        try {
            request = TranslationRequester.connectionRequest(aiProvider, apiKey, apiUrl, model, maxTokens, anthropicVersion);
        } catch (RuntimeException malformed) {
            sendJson(ex, 400, testResult(false, 0, 0, "Invalid connection settings", null));
            return;
        }
        try (Response response = TEST_CLIENT.newCall(request).execute()) {
            String respBody = response.body() != null ? response.body().string() : "";
            long latency = System.currentTimeMillis() - start;
            String sample = respBody.length() > 500 ? respBody.substring(0, 500) + "…" : respBody;
            if (response.isSuccessful() && !respBody.isEmpty()) {
                top.iencand.translex.client.translate.provider.AiResponse parsed = aiProvider.parseResponse(respBody);
                if (parsed.success()) {
                    sendJson(ex, 200, testResult(true, response.code(), latency,
                            "OK — " + (parsed.content().length() > 60 ? parsed.content().substring(0, 60) : parsed.content()),
                            sample));
                } else {
                    sendJson(ex, 200, testResult(false, response.code(), latency,
                            "HTTP " + response.code() + " but empty/unparseable content", sample));
                }
            } else {
                sendJson(ex, 200, testResult(false, response.code(), latency,
                        "HTTP " + response.code(), sample));
            }
        } catch (Exception e) {
            long latency = System.currentTimeMillis() - start;
            String detail = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
            sendJson(ex, 200, testResult(false, 0, latency, "Network error: " + detail, null));
        }
    }

    private static JsonObject testResult(boolean success, int httpCode, long latencyMs, String message, String sample) {
        JsonObject o = new JsonObject();
        o.addProperty("success", success);
        o.addProperty("httpCode", httpCode);
        o.addProperty("latencyMs", latencyMs);
        o.addProperty("message", message);
        if (sample != null) o.addProperty("sampleResponse", sample);
        return o;
    }

    /** GET /api/traces */
    private void handleGetTraces(HttpExchange ex) throws IOException {
        if (!checkToken(ex)) { sendForbidden(ex); return; }
        List<MetricsCollector.TraceEntry> traces = MetricsCollector.get().getTraces();
        // 手动构建 JSON 数组以匹配前端期望的字段名（驼峰）
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < traces.size(); i++) {
            if (i > 0) sb.append(",");
            MetricsCollector.TraceEntry t = traces.get(i);
            sb.append("{\"id\":").append(t.id)
              .append(",\"timestamp\":\"").append(escape(t.timestamp))
              .append("\",\"method\":\"").append(escape(t.method))
              .append("\",\"url\":\"").append(escape(t.url))
              .append("\",\"success\":").append(t.success)
              .append(",\"durationMs\":").append(t.durationMs)
              .append(",\"requestBody\":").append(GSON.toJson(t.requestBody))
              .append(",\"responseBody\":").append(GSON.toJson(t.responseBody))
              .append(",\"estimatedTokens\":").append(t.estimatedTokens)
              .append(",\"estimatedSystemPromptTokens\":").append(t.estimatedSystemPromptTokens)
              .append(",\"estimatedPayloadTokens\":").append(t.estimatedPayloadTokens)
              .append(",\"promptTokens\":").append(t.promptTokens)
              .append(",\"completionTokens\":").append(t.completionTokens)
              .append(",\"totalTokens\":").append(t.totalTokens)
              .append(",\"cachedTokens\":").append(t.cachedTokens)
              .append(",\"reasoningTokens\":").append(t.reasoningTokens)
              .append(",\"processingFormat\":").append(GSON.toJson(t.processingFormat))
              .append(",\"hasTokenData\":").append(t.hasTokenData);
            if (t.debugLines != null) {
                sb.append(",\"debugLines\":").append(t.debugLines);
            }
            sb.append("}");
        }
        sb.append("]");
        sendString(ex, 200, "application/json", sb.toString());
    }

    /** SSE GET /api/debug/console */
    private void handleSseConsole(HttpExchange ex) throws IOException {
        if (!checkToken(ex)) { sendForbidden(ex); return; }
        ex.getResponseHeaders().set("Content-Type", "text/event-stream; charset=utf-8");
        ex.getResponseHeaders().set("Cache-Control", "no-cache, no-store, must-revalidate");
        ex.getResponseHeaders().set("Connection", "keep-alive");
        ex.getResponseHeaders().set("X-Accel-Buffering", "no");
        ex.sendResponseHeaders(200, 0); // chunked encoding

        try (OutputStream out = ex.getResponseBody()) {
            ConsoleBroadcaster.serve(out);
        }
    }

    // ================================================================
    // SpamHider 过滤器 API
    // ================================================================

    /** GET /api/spam-filters — 返回 SpamHider 状态和过滤器列表 */
    private void handleGetSpamFilters(HttpExchange ex) throws IOException {
        if (!checkToken(ex)) { sendForbidden(ex); return; }
        SpamHider sh = SpamHider.getInstance();
        JsonObject json = new JsonObject();
        json.addProperty("enabled", sh.isEnabled());
        json.add("filters", GSON.toJsonTree(sh.getFilters()));
        sendJson(ex, 200, json);
    }

    /** POST /api/spam-filters/save — 保存 SpamHider 状态和全部过滤器 */
    private void handleSaveSpamFilters(HttpExchange ex) throws IOException {
        if (!checkToken(ex)) { sendForbidden(ex); return; }
        if (!"POST".equalsIgnoreCase(ex.getRequestMethod())) {
            sendJson(ex, 405, errorJson("Method not allowed"));
            return;
        }
        try {
            String body = readBody(ex);
            JsonObject input = JsonParser.parseString(body).getAsJsonObject();
            SpamHider sh = SpamHider.getInstance();

            boolean enabled = input.has("enabled") ? configBoolean(input, "enabled") : sh.isEnabled();
            List<SpamFilterData.Filter> rules = input.has("filters")
                    ? GSON.fromJson(input.getAsJsonArray("filters"),
                            new TypeToken<List<SpamFilterData.Filter>>() {}.getType())
                    : sh.getFilters();
            sh.update(enabled, rules);

            JsonObject result = new JsonObject();
            result.addProperty("success", true);
            result.addProperty("message", "Spam filters saved (" + sh.getFilters().size() + " rules)");
            sendJson(ex, 200, result);
        } catch (IOException failure) {
            sendJson(ex, 500, errorJson("Unable to save filters"));
        } catch (RuntimeException invalid) {
            sendJson(ex, 400, errorJson("Enter a nonempty pattern and a valid expression"));
        }
    }

    // ================================================================
    // 静态文件服务
    // ================================================================

    private void handleStatic(HttpExchange ex, boolean isDev, String webRoot) throws IOException {
        String path = ex.getRequestURI().getPath();
        if (path.equals("/") || path.isEmpty()) path = "/index.html";

        // API 路径不打静态文件
        if (path.startsWith("/api/")) {
            sendJson(ex, 404, errorJson("Not found"));
            return;
        }

        // 安全检查：防止路径穿越
        if (path.contains("..")) {
            sendString(ex, 403, "text/plain", "Forbidden");
            return;
        }

        byte[] content;
        String contentType = guessContentType(path);

        if (isDev && webRoot != null) {
            // 开发模式：读本地文件系统
            Path file = Path.of(webRoot, path);
            if (Files.exists(file) && !Files.isDirectory(file)) {
                content = Files.readAllBytes(file);
            } else {
                sendString(ex, 404, "text/plain", "Not found");
                return;
            }
        } else {
            // 生产模式：读 classpath（Jar 内置）
            String classpathResource = CLASSPATH_WEB + path;
            InputStream is = getClass().getResourceAsStream(classpathResource);
            if (is == null) {
                sendString(ex, 404, "text/plain", "Not found");
                return;
            }
            content = is.readAllBytes();
            is.close();
        }

        ex.getResponseHeaders().set("Content-Type", contentType);
        if (!isDev) {
            // 调试期禁用缓存，确认前端加载正常后可改回 max-age=60
            ex.getResponseHeaders().set("Cache-Control", "no-cache, no-store, must-revalidate");
        }
        ex.sendResponseHeaders(200, content.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(content);
        }
    }

    // ================================================================
    // 工具方法
    // ================================================================

    /**
     * 校验请求中的 token 查询参数是否与服务端生成的一致。
     * 静态文件不校验 —— 仅 /api/* 路由需要。
     */
    private boolean checkToken(HttpExchange ex) {
        String query = ex.getRequestURI().getQuery();
        if (query == null) return false;
        for (String param : query.split("&")) {
            int eq = param.indexOf('=');
            if (eq > 0 && param.substring(0, eq).equals("token")
                     && param.substring(eq + 1).equals(securityToken)) {
                return true;
            }
        }
        return false;
    }

    private void sendForbidden(HttpExchange ex) throws IOException {
        sendJson(ex, 403, errorJson("Forbidden: invalid or missing token"));
    }

    /** 生成 128-bit 随机安全 Token（32 位十六进制字符串） */
    private static String generateToken() {
        SecureRandom random = new SecureRandom();
        byte[] bytes = new byte[16];
        random.nextBytes(bytes);
        StringBuilder sb = new StringBuilder(32);
        for (byte b : bytes) {
            sb.append(String.format("%02x", b));
        }
        return sb.toString();
    }

    private String readBody(HttpExchange ex) throws IOException {
        try (InputStream is = ex.getRequestBody()) {
            return new String(is.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private void sendJson(HttpExchange ex, int code, JsonObject json) throws IOException {
        byte[] bytes = GSON.toJson(json).getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        ex.sendResponseHeaders(code, bytes.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(bytes);
        }
    }

    private void sendString(HttpExchange ex, int code, String contentType, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", contentType);
        ex.sendResponseHeaders(code, bytes.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(bytes);
        }
    }

    private JsonObject errorJson(String msg) {
        JsonObject err = new JsonObject();
        err.addProperty("success", false);
        err.addProperty("error", msg);
        return err;
    }

    private String guessContentType(String path) {
        if (path.endsWith(".html")) return "text/html; charset=utf-8";
        if (path.endsWith(".css"))  return "text/css; charset=utf-8";
        if (path.endsWith(".js"))   return "application/javascript; charset=utf-8";
        if (path.endsWith(".json")) return "application/json; charset=utf-8";
        if (path.endsWith(".png"))  return "image/png";
        if (path.endsWith(".jpg") || path.endsWith(".jpeg")) return "image/jpeg";
        if (path.endsWith(".gif"))  return "image/gif";
        if (path.endsWith(".webp")) return "image/webp";
        if (path.endsWith(".svg"))  return "image/svg+xml";
        if (path.endsWith(".ico"))  return "image/x-icon";
        if (path.endsWith(".woff2")) return "font/woff2";
        if (path.endsWith(".woff"))  return "font/woff";
        return "application/octet-stream";
    }

    private static String escape(String s) {
        return s.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    // ================================================================
    // 开发模式判定
    // ================================================================

    private boolean resolveDevMode() {
        Path devFile = getDevJsonPath();
        if (Files.exists(devFile)) {
            try (Reader reader = Files.newBufferedReader(devFile, StandardCharsets.UTF_8)) {
                JsonObject dev = JsonParser.parseReader(reader).getAsJsonObject();
                return dev.has("isDevelopment") && dev.get("isDevelopment").getAsBoolean();
            } catch (Exception e) {
                LOGGER.warn("[Web] Failed to parse dev.json", e);
            }
        }
        return false;
    }

    private int resolvePort() {
        Path devFile = getDevJsonPath();
        if (Files.exists(devFile)) {
            try (Reader reader = Files.newBufferedReader(devFile, StandardCharsets.UTF_8)) {
                JsonObject dev = JsonParser.parseReader(reader).getAsJsonObject();
                if (dev.has("port")) return dev.get("port").getAsInt();
            } catch (Exception ignored) {}
        }
        return DEFAULT_PORT;
    }

    private String resolveDevWebRoot() {
        Path devFile = getDevJsonPath();
        if (Files.exists(devFile)) {
            try (Reader reader = Files.newBufferedReader(devFile, StandardCharsets.UTF_8)) {
                JsonObject dev = JsonParser.parseReader(reader).getAsJsonObject();
                if (dev.has("webRoot")) return dev.get("webRoot").getAsString();
            } catch (Exception ignored) {}
        }
        return FabricLoader.getInstance().getGameDir()
                .resolve("../src/main/resources/assets/translex/web")
                .normalize().toAbsolutePath().toString();
    }

    private Path getDevJsonPath() {
        return FabricLoader.getInstance().getConfigDir()
                .resolve("translex").resolve("dev.json");
    }
}
