package top.iencand.translex.client.translate;

import net.minecraft.world.item.ItemStack;
import net.minecraft.network.chat.Component;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.BookViewScreen;
import top.iencand.translex.client.translate.cache.TranslationCacheManager;
import top.iencand.translex.client.translate.model.ItemPresetLibrary;
import top.iencand.translex.client.translate.pipeline.ChatTranslationPipeline;
import top.iencand.translex.client.translate.pipeline.ItemTranslationPipeline;
import top.iencand.translex.client.translate.pipeline.ScreenTranslationPipeline;
import top.iencand.translex.client.translate.pipeline.BookTranslationPipeline;
import top.iencand.translex.client.translate.pipeline.BossBarTranslationPipeline;
import top.iencand.translex.client.translate.pipeline.EntityTranslationPipeline;
import top.iencand.translex.client.translate.chat.NpcDialogue;
import top.iencand.translex.client.translate.pipeline.NpcDialoguePipeline;
import top.iencand.translex.client.translate.pipeline.RavengardTooltipPipeline;

import java.io.File;
import java.util.List;

/**
 * 翻译入口门面。
 *
 * <p>已彻底分离为两条独立管线：
 * <ul>
 *   <li>{@link ChatTranslationPipeline} —— 聊天消息 / {@code /translex text}，不走持久缓存，
 *       独立 dispatcher / prompt（translationPrompt）/ 进度行（TL_CHAT）。</li>
 *   <li>{@link ItemTranslationPipeline} —— 物品 lore 逐行模板翻译，走行级 shard 缓存 + 输出模式存储，
 *       独立 dispatcher / prompt（itemTranslationPrompt）/ 进度行（TL_ITEM）。</li>
 * </ul>
 * 两条管线共享一个 {@link TranslationService}；底层请求器仍复用 OkHttp 连接池。
 * 本类仅做转发，保持对外契约不变（命令、监听器、Mixin 调用方零改动）。</p>
 */
public class TranslationManager {

    private final TranslationService sharedService = TranslationService.withCache();
    private final tsp.RecoveryStats recoveryStats = tsp.RecoveryStats.getInstance();
    private final ChatTranslationPipeline chatPipeline = new ChatTranslationPipeline(sharedService);
    private final ItemTranslationPipeline itemPipeline = new ItemTranslationPipeline(sharedService, recoveryStats);
    private final ScreenTranslationPipeline screenPipeline = new ScreenTranslationPipeline(sharedService);
    private final BookTranslationPipeline bookPipeline =
            new BookTranslationPipeline(sharedService, recoveryStats);
    private final BossBarTranslationPipeline bossBarPipeline =
            new BossBarTranslationPipeline(sharedService, recoveryStats);
    private final EntityTranslationPipeline entityPipeline =
            new EntityTranslationPipeline(sharedService, recoveryStats);
    private final NpcDialoguePipeline dialoguePipeline = new NpcDialoguePipeline(sharedService, recoveryStats);
    private final RavengardTooltipPipeline ravengardTooltipPipeline =
            new RavengardTooltipPipeline(sharedService, recoveryStats, itemPipeline.getPresetLibrary());

    public TranslationManager() {
    }

    public void setBackgroundBudget(int tokens) { sharedService.setBackgroundBudget(tokens); }

    public void initializePersistence(File file) {
        sharedService.initializeCache(file);
    }

    // -------- 聊天管线转发 --------

    public void translateChatMessageAsync(String text, String displayId) {
        chatPipeline.translateChatMessageAsync(text, displayId);
    }

    public void translateTextAsync(String text, String displayId) {
        chatPipeline.translateTextAsync(text, displayId);
    }

    public void translateAsync(int id, String text, String playerPrefix) {
        chatPipeline.translateChatMessageAsync((playerPrefix == null ? "" : playerPrefix) + text, String.valueOf(id));
    }

    /** 反向翻译并自动发送到聊天（{@code /translex say <中文>}）。 */
    public void sayAsync(String text) {
        chatPipeline.sayAsync(text);
    }

    // -------- 物品管线转发 --------

    public void translateItemLoreTemplates(List<Component> originalLines, String itemId,
                                            String itemDisplayName, ItemStack stack, boolean force,
                                            java.util.function.Consumer<ItemTranslationOutcome> completion) {
        itemPipeline.translateItemLoreTemplates(originalLines, itemId, itemDisplayName, stack, force, completion);
    }

    // -------- Screen 管线转发 --------

    public long beginScreenTranslation(Screen screen) {
        return screenPipeline.beginScreen(screen);
    }

    public void scanScreenTranslation(Screen screen, long epoch) {
        screenPipeline.scan(screen, epoch);
    }

    public Component resolveRenderedScreenText(Screen screen, Component original) {
        return screenPipeline.resolveRenderedText(screen, original);
    }

    public void closeScreenTranslation(Screen screen) {
        screenPipeline.closeScreen(screen);
    }

    // -------- 书本阅读界面管线转发 --------

    public void translateBook(BookViewScreen screen, boolean force) {
        bookPipeline.translate(screen, force);
    }

    public void closeBookTranslation(BookViewScreen screen) {
        bookPipeline.close(screen);
    }

    // -------- BossBar 管线转发 --------

    public Component resolveBossBarText(java.util.UUID id, Component original) {
        return bossBarPipeline.resolve(id, original);
    }

    public Component resolveRenderedBossBarText(java.util.UUID id, Component original) {
        return bossBarPipeline.resolveVisible(id, original);
    }

    public void clearBossBarTranslations() {
        bossBarPipeline.clear();
    }

    // -------- Entity 名称管线转发 --------

    public Component resolveEntityText(java.util.UUID id, Component original) {
        return entityPipeline.resolve(id, original);
    }

    public Component resolveRenderedEntityText(java.util.UUID id, Component original) {
        return entityPipeline.resolveVisible(id, original);
    }

    public void clearEntityTranslations() {
        entityPipeline.clear();
    }

    // -------- Ravengard 专用管线 --------

    public void translateNpcDialogue(NpcDialogue dialogue) {
        dialoguePipeline.resolve(dialogue);
    }

    public void translateNpcDialogue(NpcDialogue dialogue, Runnable onFailure) {
        dialoguePipeline.resolve(dialogue, onFailure);
    }

    public void onDisconnect() {
        sharedService.whileDispatchPaused(() -> {
            clearBossBarTranslations();
            clearEntityTranslations();
            chatPipeline.disconnect();
            dialoguePipeline.invalidateSession();
            itemPipeline.invalidateSession();
            ravengardTooltipPipeline.clear();
            screenPipeline.disconnect();
            bookPipeline.disconnect();
            clearBackgroundFailures();
        });
    }

    /** Re-check failures immediately after a connection configuration reload. */
    public void clearBackgroundFailures() {
        entityPipeline.clearFailures();
        screenPipeline.clearFailures();
        bossBarPipeline.clearFailures();
        ravengardTooltipPipeline.clearFailures();
    }

    public void translateDynamicTooltip(ItemStack stack, List<Component> originalLines, boolean force,
                                        java.util.function.Consumer<ItemTranslationOutcome> completion) {
        ravengardTooltipPipeline.translate(stack, originalLines, force, completion);
    }

    public void warmRavengardTooltip(ItemStack stack, List<Component> originalLines) {
        ravengardTooltipPipeline.warm(stack, originalLines);
    }

    public List<String> lookupRavengardTooltip(
            ItemStack stack, List<Component> originalLines) {
        return ravengardTooltipPipeline.lookupPersistent(stack, originalLines);
    }

    // -------- 共享组件访问（命令 / ClientStateManager 依赖） --------

    public ItemPresetLibrary getPresetLibrary() { return itemPipeline.getPresetLibrary(); }
    public TranslationCacheManager getCacheManager() { return sharedService.cacheManager(); }
    public tsp.RecoveryStats getRecoveryStats() { return recoveryStats; }

    public void shutdown() {
        sharedService.whileDispatchPaused(() -> {
            chatPipeline.shutdown();
            itemPipeline.shutdown();
            screenPipeline.shutdown();
            bookPipeline.shutdown();
            bossBarPipeline.shutdown();
            entityPipeline.shutdown();
            dialoguePipeline.shutdown();
            ravengardTooltipPipeline.shutdown();
            sharedService.shutdown();
        });
    }

    /** 使物品翻译会话失效：进行中的异步回调将被丢弃，不写入新会话的缓存。 */
    public void invalidateItemSession() {
        itemPipeline.invalidateSession();
    }
}
