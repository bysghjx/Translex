package top.iencand.translex.client.translate.pipeline;

import top.iencand.translex.client.translate.RequestPriority;

import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.MultiLineEditBox;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.network.chat.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import top.iencand.translex.client.config.ModConfig;
import top.iencand.translex.client.translate.TranslationPrompts;
import top.iencand.translex.client.translate.TranslationRequestContext;
import top.iencand.translex.client.translate.TranslationService;
import top.iencand.translex.client.translate.model.StyledText;
import top.iencand.translex.client.translate.model.TranslationCacheEntry;
import top.iencand.translex.client.translate.cache.TranslationCacheKey;
import top.iencand.translex.client.translate.cache.TranslationRecord;
import top.iencand.translex.client.translate.cache.TranslationSource;
import top.iencand.translex.client.translate.model.TranslationFormat;
import top.iencand.translex.client.translate.screen.ScreenTextGate;
import top.iencand.translex.client.translate.screen.ScreenRenderCache;

import java.util.Map;
import java.util.WeakHashMap;

/**
 * 常规 Screen 控件文本翻译管线。
 *
 * <p>控件层处理 {@link AbstractWidget}，绘制层由
 * {@code GuiGraphicsExtractor} 的 Mixin 转发到 {@link #resolveRenderedText}，
 * 因此第三方 Screen 的自绘 Component 文本也可以进入同一条管线。纹理文字、
 * 位图文字和真正的 OpenGL 自定义绘制仍无法从 Minecraft 文本层捕获。</p>
 */
public final class ScreenTranslationPipeline {

    private static final Logger LOGGER = LoggerFactory.getLogger("Translex/ScreenPipeline");

    private final BatchDispatcher dispatcher;
    private final TranslationService translationService;
    private final ScreenTextGate gate = new ScreenTextGate();
    private final Map<Screen, Long> screenEpochs = new WeakHashMap<>();
    private final Map<Screen, ScreenRenderCache> renderedResults = new WeakHashMap<>();
    private final tsp.RecoveryStats recoveryStats;

    public ScreenTranslationPipeline(TranslationService sharedService) {
        this.translationService = sharedService;
        this.recoveryStats = tsp.RecoveryStats.getInstance();
        PipelineConfig config = new PipelineConfig(
                "TL_SCREEN",
                800,
                cfg -> sharedService.usesTspSyntax(cfg.styleProtocol)
                        ? TranslationPrompts.screenSystemPromptTsp(cfg.targetLanguage, cfg.properNounMode)
                        : TranslationPrompts.screenSystemPrompt(cfg.targetLanguage, cfg.properNounMode),
                cfg -> cfg.userChatPrompt,
                "Translex-Dispatcher-Screen", RequestPriority.VISIBLE
        );
        this.dispatcher = new BatchDispatcher(config, sharedService);
    }

    /**
     * 注册一个 Screen 会话并返回其 epoch。
     */
    public synchronized long beginScreen(Screen screen) {
        if (screen == null || screen instanceof ChatScreen
                || ScreenTextGate.isExcludedScreenClass(screen.getClass().getName())) return -1L;
        if (!screenEpochs.isEmpty()) dispatcher.invalidateSession();
        long epoch = gate.beginScreen();
        screenEpochs.clear();
        renderedResults.clear();
        screenEpochs.put(screen, epoch);
        renderedResults.put(screen, new ScreenRenderCache(512));
        return epoch;
    }

    /**
     * 扫描 Screen 当前已注册的常规按钮控件。
     */
    public void scan(Screen screen, long epoch) {
        if (screen == null || epoch < 0 || screen instanceof ChatScreen
                || ScreenTextGate.isExcludedScreenClass(screen.getClass().getName())
                || !gate.isCurrent(epoch)) {
            return;
        }

        for (GuiEventListener child : screen.children()) {
            if (child instanceof AbstractWidget widget && widget.visible
                    && !(widget instanceof EditBox) && !(widget instanceof MultiLineEditBox)) {
                // Widgets own their labels (including accessibility and cycle state).
                // Only the extraction hook substitutes text on screen.
                resolveRenderedText(screen, widget.getMessage());
            }
        }
    }

    /**
     * 供 GuiGraphicsExtractor Mixin 使用的绘制层入口。
     *
     * <p>缓存命中时同步返回译文；缓存未命中时只提交一次异步任务，当前帧
     * 保持原文，后续帧从本 Screen 的结果表显示译文。</p>
     */
    public Component resolveRenderedText(Screen screen, Component original) {
        if (screen == null || screen instanceof ChatScreen
                || !ModConfig.screenTranslationActive()
                || ScreenTextGate.isEditableTextExtracting()
                || original == null || original.getString().isBlank()
                || ScreenTextGate.isExcludedScreenClass(screen.getClass().getName())
                || !ScreenTextGate.containsEnglish(original.getString())) {
            return original;
        }

        final long epoch;
        final ScreenRenderCache results;
        synchronized (this) {
            Long tracked = screenEpochs.get(screen);
            if (tracked == null) return original;
            epoch = tracked;
            results = renderedResults.get(screen);
            if (results == null || !gate.isCurrent(epoch)) return original;
        }

        String text = original.getString();
        if (results.isTranslation(text)) return original;
        TranslationRequestContext context = dispatcher.captureContext();
        String formatId = effectiveFormat(context);
        TranslationFormat format = translationService.formatFor(formatId, context.tspChecksum());
        StyledText styled = StyledText.ofDynamicTooltip(original);
        TranslationFormat.Encoded encoded = format.encode(styled);
        TranslationCacheKey requestKey = TranslationCacheKey.fromRequest(
                TranslationSource.SCREEN_TEXT, encoded.template(), format.id(), context);
        String cacheKey = requestKey.storageKey();
        String renderKey = cacheKey + "\u0000registry=" + encoded.registryHash()
                + "\u0000numbers=" + styled.numericValues();
        ScreenRenderCache.Result previous = results.get(cacheKey);
        if (previous != null) {
            if (previous.renderKey().equals(renderKey)) return previous.component();
            Component rerendered = format.decodeStrict(previous.template(), styled, false, null, recoveryStats);
            if (rerendered != null) {
                results.put(cacheKey, renderKey, previous.template(), rerendered);
                return rerendered;
            }
        }
        String textKey = "render:" + cacheKey;
        String gateText = encoded.template();
        if (gate.waiting(epoch, textKey, gateText)) return original;
        TranslationService.CacheLookup cached = translationService.findDynamicCached(requestKey, context, styled, recoveryStats);
        if (cached.hit()) {
            results.put(cacheKey, renderKey, cached.template(), cached.component());
            return cached.component();
        }

        if (!context.canAutoRequest()) return original;
        if (gate.claim(epoch, textKey, gateText) == ScreenTextGate.Claim.SUBMIT) {
            Object requestToken = gate.requestToken(textKey, gateText);
            dispatcher.submitForTranslation(encoded.template(), format.id(), text, context,
                    () -> gate.isCurrent(epoch) && ModConfig.screenTranslationActive()).whenComplete((translated, error) -> {
                if (!gate.isCurrent(epoch) || !ModConfig.screenTranslationActive()) return;
                if (error != null || translated == null || translated.isBlank()) {
                    gate.fail(requestToken, epoch, textKey, gateText);
                    if (error != null) {
                        LOGGER.debug("Screen render text translation failed for {}", text, error);
                    }
                    return;
                }
                TranslationService.DecodeResult decoded = translationService.decodeStrictOrFallback(
                        format.id(), context.tspChecksum(), translated, styled, false,
                        encoded.registryHash(), recoveryStats);
                if (!decoded.decoded() || !TranslationRecord.hasSameNumericPlaceholders(
                        encoded.template(), translated)) {
                    gate.fail(requestToken, epoch, textKey, gateText);
                    return;
                }
                synchronized (this) {
                    if (!gate.complete(requestToken, epoch, textKey, gateText)) return;
                    // Never recreate a closed screen's table from a late callback.
                    if (renderedResults.get(screen) != results) return;
                    results.put(cacheKey, renderKey, translated, decoded.component());
                    gate.releaseCompleted(epoch, textKey, gateText);
                }
                translationService.putCached(requestKey, new TranslationCacheEntry(
                        format.id(), translated, null, requestKey.tspChecksum()));
            });
        }

        return original;
    }

    /**
     * 关闭 Screen 并清理其会话状态。
     */
    public synchronized void closeScreen(Screen screen) {
        if (screen == null) return;
        Long epoch = screenEpochs.remove(screen);
        renderedResults.remove(screen);
        if (epoch != null) {
            gate.closeScreen(epoch);
            dispatcher.invalidateSession();
        }
    }

    public synchronized boolean isTracked(Screen screen) {
        return screenEpochs.containsKey(screen);
    }

    public void clearFailures() { gate.clearFailures(); }

    private synchronized void forgetScreens() {
        screenEpochs.clear();
        renderedResults.clear();
        gate.beginScreen();
    }

    public void disconnect() {
        forgetScreens();
        dispatcher.invalidateSession();
    }

    public void shutdown() {
        forgetScreens();
        dispatcher.shutdown();
    }

    private String effectiveFormat(TranslationRequestContext context) {
        String configured = translationService.resolveProtocolId(context.protocolId());
        return translationService.isSupportedProtocol(configured) ? configured : "HYBRID";
    }
}
