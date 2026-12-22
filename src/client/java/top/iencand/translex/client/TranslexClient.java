package top.iencand.translex.client;

import java.util.concurrent.atomic.AtomicBoolean;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import top.iencand.translex.client.translate.TranslationManager;
import top.iencand.translex.client.translate.TranslationRequester;
import top.iencand.translex.client.cloud.CloudMetadataSync;
import top.iencand.translex.client.cloud.CloudPresetSync;
import top.iencand.translex.client.command.TranslexCommand;
import top.iencand.translex.client.config.ModConfig;
import top.iencand.translex.client.shaft.ShaftClient;
import top.iencand.translex.client.keybinding.ModKeybindings;
import top.iencand.translex.client.rune.SkyBlockRunes;
import top.iencand.translex.client.listener.ItemTooltipFeedback;
import top.iencand.translex.client.screen.ConfigScreen;
import top.iencand.translex.client.listener.AutoChatHandler;
import top.iencand.translex.client.listener.ChatTranslateHandler;
import top.iencand.translex.client.listener.ClientStateManager;
import top.iencand.translex.client.listener.NpcChatHandler;
import top.iencand.translex.client.listener.LegacyChatHandler;
import top.iencand.translex.client.listener.MessageLookup;
import top.iencand.translex.client.config.NetworkConfig;
import top.iencand.translex.client.spam.SpamOverlayRenderer;
import top.iencand.translex.client.web.WebServer;

/**
 * Translex 模组的客户端初始化入口。
 * 负责初始化翻译管理器、配置、按键绑定、事件监听器和 Web 控制台。
 */
public class TranslexClient implements ClientModInitializer {

    public static final String MOD_ID = "translex";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    private TranslationManager translationManager;
    private ChatTranslateHandler chatTranslateHandler;
    private LegacyChatHandler legacyChatHandler;
    private AutoChatHandler autoChatHandler;
    private ClientStateManager clientStateManager;
    private WebServer webServer;
    private CloudMetadataSync cloudMetadataSync;
    private CloudPresetSync cloudPresetSync;

    @Override
    public void onInitializeClient() {
        LOGGER.info("[{}] 正在初始化客户端组件...", MOD_ID);

        // 0. 检测是否为首次启动（config.toml 和旧版 config.json 均不存在）
        java.io.File configDir = new java.io.File(
                net.fabricmc.loader.api.FabricLoader.getInstance().getConfigDir().toFile(), "translex");
        boolean isFirstLaunch = !new java.io.File(configDir, "config.toml").exists()
                && !new java.io.File(configDir, "config.json").exists();

        // 1. 初始化配置（get() 自动懒加载）
        ModConfig config = ModConfig.get();
        var hintFile = configDir.toPath().resolve("item-hint-uses.txt");
        ItemTooltipFeedback.INSTANCE.load(hintFile);

        // Public Cloud metadata is opt-in and is always fetched off the game/render threads.
        cloudPresetSync = new CloudPresetSync();
        cloudMetadataSync = new CloudMetadataSync();
        cloudMetadataSync.addSnapshotListener(cloudPresetSync::onMetadataSnapshot);
        ModConfig.addListener(cloudMetadataSync::onConfigReload);
        ModConfig.addListener(cloudPresetSync::onConfigReload);
        cloudPresetSync.onConfigReload(config);
        cloudMetadataSync.onConfigReload(config);

        // 2. 实例化核心翻译管理器
        translationManager = new TranslationManager();
        translationManager.setBackgroundBudget(config.backgroundInputTokensPerMinute);
        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> {
            if (ModConfig.hasReadError() && client.player != null) {
                client.player.sendSystemMessage(net.minecraft.network.chat.Component.translatable(
                        "translex.error.config_recovery").withStyle(net.minecraft.ChatFormatting.RED));
            }
        });
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
            ItemTooltipFeedback.INSTANCE.clear();
            top.iencand.translex.client.translate.cache.TemporaryTooltipCache.clear();
            ChatTranslateHandler.clearSession();
            translationManager.onDisconnect();
        });

        // 3. 初始化缓存持久化层。Web Debug 只控制网页日志采集，不改变缓存行为。
        translationManager.initializePersistence(ModConfig.getCacheFile());
        ModConfig.addListener(cfg -> {
            translationManager.setBackgroundBudget(cfg.backgroundInputTokensPerMinute);
            translationManager.getCacheManager().applyConfig(cfg);
            translationManager.clearBackgroundFailures();
        });
        ModConfig.addListener(top.iencand.translex.client.translate.cache.TemporaryTooltipCache::applyConfig);
        if (config.enableCachePersistence) {
            LOGGER.info("[{}] 缓存持久化已启用并初始化。", MOD_ID);
        } else {
            LOGGER.warn("[{}] 配置中缓存持久化功能已禁用。", MOD_ID);
        }

        // 4. 根据 translationMode 选择聊天翻译模式。
        // Explicit [NPC] speech is independent of the Ravengard mode and chat button style.
        ShaftClient.register();
        new NpcChatHandler(translationManager).registerEvents();
        MessageLookup messageLookup;
        switch (config.translationMode) {
            case "message_id" -> {
                LOGGER.info("[{}] 翻译模式：message_id（消息ID模式）", MOD_ID);
                chatTranslateHandler = new ChatTranslateHandler();
                messageLookup = chatTranslateHandler;
                legacyChatHandler = null;
                autoChatHandler = null;
            }
            case "text" -> {
                LOGGER.info("[{}] 翻译模式：text（纯文本模式）", MOD_ID);
                chatTranslateHandler = null;
                legacyChatHandler = new LegacyChatHandler();
                legacyChatHandler.registerEvents();
                messageLookup = legacyChatHandler;
                autoChatHandler = null;
            }
            default -> { // "auto" 或未知
                LOGGER.info("[{}] 翻译模式：auto（自动模式）", MOD_ID);
                autoChatHandler = new AutoChatHandler();
                messageLookup = autoChatHandler;
                chatTranslateHandler = null;
                legacyChatHandler = null;
            }
        }

        // 5. 注册统一的 /translex 子命令系统
        new TranslexCommand(translationManager, messageLookup).register();

        // 6. 注册全局事件与按键绑定
        ModKeybindings.register(config.debug);
        SkyBlockRunes.register();
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            boolean pressed = false;
            while (ModKeybindings.CONFIG_SHORTCUT_KEY.consumeClick()) {
                pressed = true;
            }
            if (pressed && ModConfig.get().enableConfigShortcut && client.gui.screen() == null) {
                client.gui.setScreen(new ConfigScreen(null));
            }
        });

        clientStateManager = new ClientStateManager(translationManager);
        clientStateManager.registerEvents();

        // 7. 初始化 SpamHider 浮动 HUD 渲染器
        SpamOverlayRenderer.getInstance().init();

        // 8. 启动内嵌 Web 控制台（Dashboard）
        webServer = new WebServer(translationManager.getCacheManager());
        webServer.start();

        // 9. 首次启动：自动打开 Web 配置面板，方便用户设置 API Key
        if (isFirstLaunch) {
            new Thread(() -> {
                try {
                    Thread.sleep(2500); // 稍长延迟，确保 Web 服务器与首次配置写入完成
                } catch (InterruptedException ignored) {}
                int port = WebServer.getPort();
                String token = WebServer.getToken();
                String url = "http://127.0.0.1:" + port + "/?token=" + token + "#welcome";
                try {
                    java.awt.Desktop.getDesktop().browse(java.net.URI.create(url));
                    LOGGER.info("[{}] 首次启动：已请求打开本机配置面板", MOD_ID);
                } catch (Exception e) {
                    LOGGER.error("[{}] 无法打开配置面板 ({})，请使用 /translex webui", MOD_ID,
                            e.getClass().getSimpleName());
                }
            }, "Translex-FirstLaunchOpener").start();
        }

        // Stop the HTTP dispatcher before Minecraft returns from main.
        AtomicBoolean stopping = new AtomicBoolean();
        Runnable shutdown = () -> {
            if (!stopping.compareAndSet(false, true)) return;
            LOGGER.info("[{}] 正在关闭，保存翻译数据...", MOD_ID);
            ShaftClient.stop();
            ItemTooltipFeedback.INSTANCE.save(hintFile);
            if (webServer != null) {
                webServer.stop();
            }
            if (translationManager != null) {
                translationManager.shutdown();
            }
            if (cloudMetadataSync != null) {
                cloudMetadataSync.close();
            }
            if (cloudPresetSync != null) {
                cloudPresetSync.close();
            }
            TranslationRequester.shutdownTransport();
            NetworkConfig.shutdown();
        };
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> shutdown.run());
        Runtime.getRuntime().addShutdownHook(new Thread(shutdown, "Translex-Shutdown"));
    }

    public TranslationManager getTranslationManager() {
        return translationManager;
    }

    public ChatTranslateHandler getChatTranslateHandler() {
        return chatTranslateHandler;
    }
}
