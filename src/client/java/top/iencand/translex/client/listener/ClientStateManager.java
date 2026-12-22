package top.iencand.translex.client.listener;

import top.iencand.translex.client.message.ChatCopy;
import net.fabricmc.api.Environment;
import net.fabricmc.api.EnvType;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenKeyboardEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents;
import net.fabricmc.fabric.api.client.item.v1.ItemTooltipCallback;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.BookViewScreen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.inventory.Slot;
import net.minecraft.network.chat.Component;
import net.minecraft.client.input.KeyEvent;
import org.jetbrains.annotations.NotNull;
import top.iencand.translex.client.mixin.HandledScreenAccessor;
import top.iencand.translex.client.translate.cache.TemporaryTooltipCache;
import top.iencand.translex.client.translate.cache.TooltipTranslationContext;
import top.iencand.translex.client.translate.ItemTranslationOutcome;
import top.iencand.translex.client.config.ModConfig;
import top.iencand.translex.client.config.LocalSecretStore;
import top.iencand.translex.client.util.HarvestFlag;
import top.iencand.translex.client.keybinding.ModKeybindings;
import top.iencand.translex.client.translate.TranslationManager;
import top.iencand.translex.client.translate.model.TranslexTooltipContext;
import top.iencand.translex.client.util.I18nHelper;
import top.iencand.translex.client.util.ItemIdExtractor;
import top.iencand.translex.client.util.LoreHarvester;
import top.iencand.translex.client.util.TooltipKeyUtil;
import top.iencand.translex.client.web.WebDebugMode;
import top.iencand.translex.client.translate.ravengard.RavengardMode;
import top.iencand.translex.client.translate.screen.ScreenTextGate;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.regex.Pattern;
import java.util.regex.Matcher;

@Environment(EnvType.CLIENT)
/**
 * 客户端状态管理器，负责追踪玩家当前悬停的物品、注册按键事件和工具提示回调。
 *
 * <p>核心职责：
 * <ul>
 *   <li>记录最近悬停的物品堆栈（供 Mixin 读取）</li>
 *   <li>管理按键快捷键触发物品说明翻译</li>
 *   <li>清理临时缓存中的旧物品条目</li>
 * </ul>
 */
public class ClientStateManager {

    private final TranslationManager translationManager;

    /** 最近悬停的物品堆栈（静态变量以便 Mixin 访问） */
    private static volatile ItemStack lastHoveredItem = null;
    private static volatile TranslationManager activeTranslationManager;

    private static final Pattern COLOR_CODE_PATTERN = Pattern.compile("§[0-9a-fk-or]");
    private static final long RAVENGARD_TOOLTIP_WARMUP_INTERVAL_MS = 750L;
    private final Map<Screen, Long> screenTranslationEpochs = new WeakHashMap<>();
    private final Map<Screen, Long> ravengardTooltipWarmups = new WeakHashMap<>();

    public ClientStateManager(TranslationManager translationManager) {
        this.translationManager = translationManager;
        activeTranslationManager = translationManager;
    }

    /** 供 GuiGraphicsExtractor Mixin 转发第三方 Screen 的自绘文本。 */
    public static Component resolveScreenText(Component original) {
        if (original == null || activeTranslationManager == null) {
            return original;
        }
        Screen screen = Minecraft.getInstance().gui.screen();
        return screen == null || screen instanceof ChatScreen || ScreenTextGate.isHudExtracting()
                || ScreenTextGate.isItemContentExtracting()
                || ScreenTextGate.isEditableTextExtracting()
                || !ScreenTextGate.isEligible(
                        ModConfig.screenTranslationActive(), screen.getClass().getName())
                ? original
                : activeTranslationManager.resolveRenderedScreenText(screen, original);
    }

    /** BossHealthOverlay 渲染入口适配：翻译 BossEvent 标题。 */
    public static Component resolveBossBarText(UUID id, Component original) {
        if (original == null || activeTranslationManager == null) {
            return original;
        }
        RavengardMode.observeBossBar(top.iencand.translex.client.util.TextSnapshot.text(original));
        return activeTranslationManager.resolveRenderedBossBarText(id, original);
    }

    /** 世界/客户端重置 BossBar 时清理标题门控。 */
    public static void clearBossBarTranslations() {
        RavengardMode.clearAutoDetection();
        if (activeTranslationManager != null) {
            activeTranslationManager.clearBossBarTranslations();
        }
    }

    /** EntityRenderer 渲染状态提取入口：翻译原版名称标签。 */
    public static Component resolveEntityText(UUID id, Component original) {
        if (id == null || original == null || activeTranslationManager == null) {
            return original;
        }
        return activeTranslationManager.resolveRenderedEntityText(id, original);
    }

    /** 世界/客户端重置时清理实体名称门控。 */
    public static void clearEntityTranslations() {
        if (activeTranslationManager != null) {
            activeTranslationManager.clearEntityTranslations();
        }
    }

    /** 供工具提示替换 Mixin 调用，获取当前悬停的物品 */
    public static ItemStack getLastHoveredItem() {
        return lastHoveredItem;
    }

    /** 供 Tooltip Mixin 读取 Ravengard 的持久化动态模板。 */
    public static List<String> lookupRavengardTooltip(
            ItemStack stack, List<Component> lines) {
        if (activeTranslationManager == null) {
            return null;
        }
        return activeTranslationManager.lookupRavengardTooltip(stack, lines);
    }

    public void registerEvents() {
        // 工具提示回调：追踪悬停物品。
        // 实际的文本替换由 ScreenTooltipMixin 和 DrawContextTooltipMixin 完成。
        // 注：temporary 缓存的清理改为在关闭 GUI 时统一 clear（见 ScreenEvents.remove），
        // 不再按"悬停切换"逐条清理 —— 这样切到空格子/别的物品都不会残留旧翻译。
        ItemTooltipCallback.EVENT.register((stack, context, type, lines) -> {
            if (HarvestFlag.isHarvesting()) {
                return;
            }
            lastHoveredItem = stack;
            if (RavengardMode.isEnabled() && RavengardMode.matchesTooltip(lines)) {
                translationManager.warmRavengardTooltip(stack, lines);
            }
        });

        ScreenEvents.AFTER_INIT.register((client, screen, scaledWidth, scaledHeight) -> {
            lastHoveredItem = null;
            ItemTooltipFeedback.INSTANCE.leave();

            if (screen instanceof ChatScreen chat) ChatCopy.attach(client, chat);
            if (!(screen instanceof ChatScreen)
                    && !ScreenTextGate.isExcludedScreenClass(screen.getClass().getName())) {
                // 始终为普通 Screen 注册轻量生命周期检查，使 WebUI 在当前界面中
                // 开关功能时也能立即开始或停止翻译，无须重新打开 Screen。
                updateScreenTranslationState(screen);
                ScreenEvents.afterExtract(screen).register((scr, gge, mouseX, mouseY, delta) ->
                        updateScreenTranslationState(scr));
            }

            if (screen instanceof AbstractContainerScreen) {
                ScreenKeyboardEvents.afterKeyPress(screen).register(this::onGuiKeyPress);
                ScreenMouseEvents.allowMouseClick(screen).register((scr, click) -> {
                    if (!ModKeybindings.TRANSLATE_LORE_KEY.matchesMouse(click)) return true;
                    Slot hovered = ((HandledScreenAccessor) scr).translex$getHoveredSlot();
                    if (hovered == null || !hovered.hasItem()) return true;
                    translateHovered(scr);
                    return false;
                });

                // Never apply a key press to an item left over from the previous frame.
                ScreenEvents.beforeExtract(screen).register((scr, gge, mouseX, mouseY, delta) -> lastHoveredItem = null);
                ScreenEvents.afterExtract(screen).register((scr, gge, mouseX, mouseY, delta) -> {
                    Slot focused = ((HandledScreenAccessor) scr).translex$getHoveredSlot();
                    if (focused == null || !focused.hasItem()) {
                        ItemTooltipFeedback.INSTANCE.leave();
                    }
                    warmRavengardInventory(scr);
                });
            }

            if (screen instanceof BookViewScreen) {
                ScreenKeyboardEvents.afterKeyPress(screen).register(this::onBookKeyPress);
                ScreenMouseEvents.allowMouseClick(screen).register((scr, click) -> {
                    if (!ModKeybindings.TRANSLATE_LORE_KEY.matchesMouse(click)
                            || scr.getChildAt(click.x(), click.y()).isPresent()) return true;
                    translateBook((BookViewScreen) scr);
                    return false;
                });
            }

            // 关闭 GUI 时清空临时翻译缓存：temporary 模式本就是会话内临时，
            // 关 GUI 全清最符合语义，也顺手压住无界增长。
            // remove 是关闭事件（非 refresh），不会误清同一 GUI 内刚存的翻译。
            ScreenEvents.remove(screen).register((removedScreen) -> {
                lastHoveredItem = null;
                ItemTooltipFeedback.INSTANCE.clear();
                TemporaryTooltipCache.clear();
                synchronized (screenTranslationEpochs) {
                    screenTranslationEpochs.remove(removedScreen);
                }
                synchronized (ravengardTooltipWarmups) {
                    ravengardTooltipWarmups.remove(removedScreen);
                }
                translationManager.closeScreenTranslation(removedScreen);
                if (removedScreen instanceof BookViewScreen book) {
                    translationManager.closeBookTranslation(book);
                }
            });
        });
    }

    private void updateScreenTranslationState(Screen screen) {
        if (!ModConfig.screenTranslationActive()) {
            Long removedEpoch;
            synchronized (screenTranslationEpochs) {
                removedEpoch = screenTranslationEpochs.remove(screen);
            }
            if (removedEpoch != null) {
                translationManager.closeScreenTranslation(screen);
            }
            return;
        }

        Long epoch;
        synchronized (screenTranslationEpochs) {
            epoch = screenTranslationEpochs.get(screen);
            if (epoch == null) {
                epoch = translationManager.beginScreenTranslation(screen);
                screenTranslationEpochs.put(screen, epoch);
            }
        }
        // AFTER_INIT 时覆盖现有 Button/CycleButton；后续帧只做本地门控和去重扫描。
        translationManager.scanScreenTranslation(screen, epoch);
    }

    /**
     * Ravengard mode links container contents to the dedicated tooltip
     * pipeline: once the mode is enabled, visible inventory slots are
     * periodically preheated in the background. Hover rendering then only
     * reads the completed cache and never waits for the first request.
     */
    private void warmRavengardInventory(Screen screen) {
        if (!RavengardMode.isEnabled()
                || !(screen instanceof AbstractContainerScreen<?> container)) {
            return;
        }

        long now = System.currentTimeMillis();
        synchronized (ravengardTooltipWarmups) {
            Long previous = ravengardTooltipWarmups.get(screen);
            if (previous != null && now - previous < RAVENGARD_TOOLTIP_WARMUP_INTERVAL_MS) {
                return;
            }
            ravengardTooltipWarmups.put(screen, now);
        }

        Minecraft client = Minecraft.getInstance();
        for (Slot slot : container.getMenu().slots) {
            ItemStack stack = slot.getItem();
            if (stack == null || stack.isEmpty()) {
                continue;
            }

            List<Component> tooltip = HarvestFlag.originalTooltip(client, stack);
            if (RavengardMode.matchesTooltip(tooltip)) {
                translationManager.warmRavengardTooltip(stack, tooltip);
            }
        }
    }

    // ---------------------------------------------------------------
    // Key press handling (translate lore on hotkey)
    // ---------------------------------------------------------------

    private void onGuiKeyPress(Screen screen, KeyEvent input) {
        // H 键：采集当前 GUI 所有物品 tooltip 存本地（TSP 测试数据收集）。
        // 用键位而非命令：容器 GUI 里按 T 打开聊天会关闭容器，命令执行时拿不到 screen。
        if (ModConfig.get().debug
                && ModKeybindings.HARVEST_KEY != null
                && ModKeybindings.HARVEST_KEY.matches(input)) {
            LocalPlayer player = Minecraft.getInstance().player;
            LoreHarvester.HarvestResult result = LoreHarvester.harvestAll();
            if (player != null) {
                if (!result.success()) {
                    player.sendSystemMessage(Component.literal(
                            I18nHelper.getPrefixed("translex.harvest.error_no_screen")));
                } else {
                    player.sendSystemMessage(Component.literal(I18nHelper.getPrefixed(
                            "translex.harvest.success", result.total(), result.added(), result.skipped())));
                    player.sendSystemMessage(Component.literal(I18nHelper.getPrefixed(
                            "translex.harvest.location", LoreHarvester.getHarvestFile().getAbsolutePath())));
                }
            }
            return;
        }

        if (!ModKeybindings.TRANSLATE_LORE_KEY.matches(input) || !(screen instanceof AbstractContainerScreen)) return;
        translateHovered(screen);
    }

    private void translateHovered(Screen screen) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        Slot slot = ((HandledScreenAccessor) screen).translex$getHoveredSlot();
        ItemStack stack = slot == null ? lastHoveredItem : slot.getItem();
        if (stack == null || stack.isEmpty()) {
            if (player != null) player.sendSystemMessage(Component.literal(
                    I18nHelper.getPrefixed("translex.error.no_item_hovered")));
            return;
        }
        List<Component> lines = HarvestFlag.originalTooltip(mc, stack);
        if (lines.isEmpty() || concatenateTooltip(lines).isBlank()) {
            if (player != null) player.sendSystemMessage(Component.literal(
                    I18nHelper.getPrefixed("translex.error.content_empty")));
            return;
        }
        String key = TooltipKeyUtil.buildKey(stack, lines);
        if (key == null) return;
        boolean force = ModKeybindings.isCtrlDown();
        ModConfig config = ModConfig.get();
        boolean temporary = "temporary".equals(config.outputMode);
        var completion = ItemTooltipFeedback.INSTANCE.begin(key, force);
        if (completion == null) return;
        try {
            if (RavengardMode.isEnabled() && RavengardMode.matchesTooltip(lines)) {
                ItemStack snapshot = stack.copy();
                translationManager.translateDynamicTooltip(snapshot, lines, force, outcome -> {
                    completion.accept(outcome);
                    if (outcome == ItemTranslationOutcome.SUCCESS && "chat".equals(config.outputMode)
                            && player != null && mc.player == player && mc.gui.screen() == screen) {
                        var entries = TemporaryTooltipCache.peekDynamic(snapshot, lines);
                        if (entries != null) player.sendSystemMessage(
                                TranslexTooltipContext.forChat(lines, entries, config.tspChecksum, true));
                    }
                });
                return;
            }
            if (!force) {
                List<String> cached = temporary ? TemporaryTooltipCache.completed(key) : null;
                if (cached != null && !TranslexTooltipContext.canDisplay(lines, cached, config.tspChecksum)) {
                    TemporaryTooltipCache.removeByKey(key);
                    cached = null;
                }
                if (cached == null) {
                    var preset = TranslexTooltipContext.exactPreset(key);
                    if (TranslexTooltipContext.canDisplay(lines, preset, config.tspChecksum)) cached = preset;
                }
                if (cached != null) {
                    if (temporary) TemporaryTooltipCache.put(stack, lines, cached);
                    if ("chat".equals(config.outputMode) && player != null) {
                        player.sendSystemMessage(TranslexTooltipContext.forChat(lines, cached, config.tspChecksum));
                    }
                    completion.accept(ItemTranslationOutcome.SUCCESS);
                    return;
                }
            }
            if (!WebDebugMode.isEnabled() && !LocalSecretStore.isConfigured(config.apiKey)) {
                if (!force) {
                    var description = TranslexTooltipContext.legacyDescription(key, lines.size());
                    if (description != null) {
                        if (temporary) TemporaryTooltipCache.putPartial(key, description, TemporaryTooltipCache.capture(
                                TooltipTranslationContext.fromConfig(config), config.outputMode));
                        if ("chat".equals(config.outputMode) && player != null) {
                            player.sendSystemMessage(TranslexTooltipContext.forChat(lines, description, config.tspChecksum));
                        }
                    }
                }
                completion.accept(ItemTranslationOutcome.MISSING_KEY);
                return;
            }
            translationManager.translateItemLoreTemplates(lines, ItemIdExtractor.extractSkyBlockItemId(stack),
                    stack.getHoverName().getString(), stack.copy(), force, completion);
        } catch (RuntimeException error) {
            completion.accept(ItemTranslationOutcome.FAILED);
            org.slf4j.LoggerFactory.getLogger("Translex").warn("Could not start item translation", error);
        }
    }

    /** 书本阅读界面的 P / Ctrl+P 快捷键。 */
    private void onBookKeyPress(Screen screen, KeyEvent input) {
        if (!(screen instanceof BookViewScreen book)
                || !ModKeybindings.TRANSLATE_LORE_KEY.matches(input)) {
            return;
        }
        translateBook(book);
    }

    private void translateBook(BookViewScreen book) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (!WebDebugMode.isEnabled()) {
            String key = ModConfig.get().apiKey;
            if (key == null || key.isBlank() || key.equals("YOUR_API_KEY_HERE")) {
                if (player != null) {
                    player.sendSystemMessage(Component.literal(
                            I18nHelper.getPrefixed("translex.error.api_key_unset")));
                }
                return;
            }
        }

        BookViewScreen.BookAccess access = ((top.iencand.translex.client.mixin.BookViewScreenAccessor) book)
                .translex$getBookAccess();
        if (access == null || access.pages().isEmpty()) {
            if (player != null) {
                player.sendSystemMessage(Component.literal(
                        I18nHelper.getPrefixed("translex.book.no_content")));
            }
            return;
        }

        boolean force = ModKeybindings.isCtrlDown();
        translationManager.translateBook(book, force);
        if (player != null) {
            player.sendSystemMessage(Component.literal(
                    I18nHelper.getPrefixed(force
                            ? "translex.info.force_retranslate"
                            : "translex.book.request_sent")));
        }
    }

    // ===============================================================
    // 辅助方法
    // ===============================================================


    private static String concatenateTooltip(List<Component> tooltip) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < tooltip.size(); i++) {
            String line = tooltip.get(i).getString();
            sb.append(COLOR_CODE_PATTERN.matcher(line).replaceAll(""));
            if (i < tooltip.size() - 1) sb.append("\n");
        }
        return sb.toString().trim();
    }
}
