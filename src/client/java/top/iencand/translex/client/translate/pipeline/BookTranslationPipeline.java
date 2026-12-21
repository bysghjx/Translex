package top.iencand.translex.client.translate.pipeline;

import top.iencand.translex.client.translate.RequestPriority;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.BookViewScreen;
import net.minecraft.network.chat.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import top.iencand.translex.client.mixin.BookViewScreenAccessor;
import top.iencand.translex.client.translate.TranslationPrompts;
import top.iencand.translex.client.translate.TranslationRequestContext;
import top.iencand.translex.client.translate.TranslationService;
import top.iencand.translex.client.translate.book.BookPagePlan;
import top.iencand.translex.client.translate.book.BookTranslationGate;
import top.iencand.translex.client.translate.model.StyledText;
import top.iencand.translex.client.translate.model.TranslationCacheEntry;
import top.iencand.translex.client.translate.model.TranslationFormat;

import top.iencand.translex.client.translate.cache.TranslationCacheKey;
import top.iencand.translex.client.translate.cache.TranslationSource;
import top.iencand.translex.client.translate.cache.TranslationRecord;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.CompletableFuture;

/**
 * 书本阅读界面翻译管线。
 *
 * <p>书本不是普通容器 tooltip：它按整页编码和翻译，完成后把当前
 * {@link BookViewScreen} 的 BookAccess 替换成译文页面，不修改服务端物品。</p>
 */
public final class BookTranslationPipeline {

    private static final Logger LOGGER = LoggerFactory.getLogger("Translex/BookPipeline");

    private final TranslationService translationService;
    private final BatchDispatcher dispatcher;
    private final tsp.RecoveryStats recoveryStats;
    private final BookTranslationGate gate = new BookTranslationGate();
    private record DisplayContext(String language, String protocol, boolean checksum, String prompt, String extra) {
        static DisplayContext of(TranslationRequestContext context) {
            return new DisplayContext(context.targetLanguage(), context.protocolId(), context.tspChecksum(),
                    context.systemPrompt(), context.optionalUserPrompt());
        }
    }

    private final Map<BookViewScreen, DisplayContext> displayed = new WeakHashMap<>();
    private final Map<BookViewScreen, List<Component>> originalPagesByScreen =
            new WeakHashMap<>();

    public BookTranslationPipeline(
            TranslationService sharedService,
            tsp.RecoveryStats recoveryStats) {
        this.translationService = Objects.requireNonNull(sharedService, "sharedService");
        this.recoveryStats = Objects.requireNonNull(recoveryStats, "recoveryStats");
        PipelineConfig config = new PipelineConfig(
                "TL_BOOK",
                800,
                cfg -> sharedService.usesTspSyntax(cfg.styleProtocol)
                        ? TranslationPrompts.bookSystemPromptTsp(
                                cfg.targetLanguage, cfg.properNounMode)
                        : TranslationPrompts.bookSystemPrompt(
                                cfg.targetLanguage, cfg.properNounMode),
                cfg -> cfg.userChatPrompt,
                "Translex-Dispatcher-Book", RequestPriority.BOOK
        );
        this.dispatcher = new BatchDispatcher(config, sharedService);
    }

    public void translate(BookViewScreen screen, boolean force) {
        if (screen == null) return;

        BookViewScreen.BookAccess access = ((BookViewScreenAccessor) screen)
                .translex$getBookAccess();
        if (access == null || access.pages().isEmpty()) {
            return;
        }

        List<Component> originalPages;
        synchronized (this) {
            originalPages = originalPagesByScreen.get(screen);
            if (originalPages == null) {
                originalPages = List.copyOf(access.pages());
                originalPagesByScreen.put(screen, originalPages);
            }
        }
        BookPagePlan plan = BookPagePlan.from(
                originalPages.stream().map(Component::getString).toList());
        TranslationRequestContext context = dispatcher.captureContext();
        long epoch = gate.begin(screen);
        DisplayContext display = DisplayContext.of(context);
        List<Component> translatedPages;
        synchronized (this) {
            boolean reusable = display.equals(displayed.get(screen)) && access.pages().size() == originalPages.size();
            translatedPages = new ArrayList<>(reusable ? access.pages() : originalPages);
        }
        List<PendingPage> pending = new ArrayList<>();

        for (BookPagePlan.Page page : plan.pages()) {
            Component original = originalPages.get(page.index());
            if (page.isBlank()) {
                continue;
            }

            String protocolId = translationService.resolveProtocolId(context.protocolId());
            TranslationFormat format = translationService.formatFor(
                    protocolId, context.tspChecksum());
            StyledText styled = StyledText.of(original);
            TranslationFormat.Encoded encoded = format.encode(styled);
            TranslationCacheKey cacheKey = TranslationCacheKey.fromRequest(
                    TranslationSource.BOOK_PAGE, encoded.template(), format.id(), context);

            if (!force) {
                TranslationService.CacheLookup cached = translationService.findCached(cacheKey, context, styled, recoveryStats);
                if (cached.hit()) {
                    translatedPages.set(page.index(), cached.component());
                    continue;
                }
            }

            CompletableFuture<String> future = dispatcher.submitForTranslation(
                    encoded.template(),
                    format.id(),
                    original.getString(),
                    context, force ? RequestPriority.MANUAL : RequestPriority.BOOK);
            pending.add(new PendingPage(
                    page.index(), styled, encoded, format.id(),
                    cacheKey, context.tspChecksum(), future));
        }

        if (pending.isEmpty()) {
            applyIfCurrent(screen, epoch, display, translatedPages);
            return;
        }

        try {
            dispatcher.flushNow();
        } catch (RuntimeException exception) {
            LOGGER.warn("Book translation dispatch failed", exception);
            return;
        }

        CompletableFuture<?>[] futures = pending.stream()
                .map(PendingPage::future)
                .toArray(CompletableFuture[]::new);
        CompletableFuture.allOf(futures).whenComplete((ignored, error) ->
                Minecraft.getInstance().execute(() -> {
                    if (error != null) {
                        LOGGER.warn("Book translation completion failed", error);
                        return;
                    }
                    if (!gate.isCurrent(screen, epoch)
                            || Minecraft.getInstance().gui.screen() != screen) {
                        return;
                    }

                    for (PendingPage task : pending) {
                        String result = task.future().join();
                        if (result == null || result.isBlank()) continue;
                        TranslationService.DecodeResult decoded =
                                translationService.decodeStrictOrFallback(
                                        task.formatId(),
                                        task.tspChecksum(),
                                        result,
                                        task.original(),
                                        false,
                                        task.encoded().registryHash(),
                                        recoveryStats);
                        if (!decoded.decoded() || !TranslationRecord.hasSameNumericPlaceholders(
                                task.encoded().template(), result)) continue;
                        translatedPages.set(task.index(), decoded.component());
                        if (!context.simulated()) {
                            translationService.putCached(
                                    task.cacheKey(),
                                    new TranslationCacheEntry(
                                            task.formatId(),
                                            result,
                                            task.encoded().registryHash(),
                                            task.tspChecksum()));
                        }
                    }
                    applyIfCurrent(screen, epoch, display, translatedPages);
                }));
    }

    public void close(BookViewScreen screen) {
        if (screen == null) return;
        boolean current = gate.close(screen);
        synchronized (this) {
            originalPagesByScreen.remove(screen);
            displayed.remove(screen);
        }
        if (current) dispatcher.invalidateSession();
    }

    private synchronized void forgetBooks() {
        gate.clear();
        originalPagesByScreen.clear();
        displayed.clear();
    }

    public void disconnect() {
        forgetBooks();
        dispatcher.invalidateSession();
    }

    public void shutdown() {
        forgetBooks();
        dispatcher.shutdown();
    }

    private synchronized void applyIfCurrent(
            BookViewScreen screen, long epoch, DisplayContext display, List<Component> translatedPages) {
        if (!gate.isCurrent(screen, epoch)
                || Minecraft.getInstance().gui.screen() != screen) {
            return;
        }
        screen.setBookAccess(new BookViewScreen.BookAccess(List.copyOf(translatedPages)));
        displayed.put(screen, display);
    }

    private record PendingPage(
            int index,
            StyledText original,
            TranslationFormat.Encoded encoded,
            String formatId,
            TranslationCacheKey cacheKey,
            boolean tspChecksum,
            CompletableFuture<String> future) {

        private PendingPage {
            Objects.requireNonNull(original, "original");
            Objects.requireNonNull(encoded, "encoded");
            Objects.requireNonNull(future, "future");
        }
    }
}
