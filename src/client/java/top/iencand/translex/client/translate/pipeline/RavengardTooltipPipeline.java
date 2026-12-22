package top.iencand.translex.client.translate.pipeline;

import top.iencand.translex.client.translate.RequestPriority;

import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import top.iencand.translex.client.translate.TranslationPrompts;
import top.iencand.translex.client.translate.TranslationRequestContext;
import top.iencand.translex.client.translate.TranslationService;
import top.iencand.translex.client.translate.cache.TemporaryTooltipCache;
import top.iencand.translex.client.translate.cache.TooltipTranslationContext;
import top.iencand.translex.client.translate.cache.TranslationCacheKey;
import top.iencand.translex.client.translate.cache.TranslationSource;
import top.iencand.translex.client.translate.cache.TranslationRecord;
import top.iencand.translex.client.translate.cache.TranslationCacheManager;
import top.iencand.translex.client.translate.model.ItemPresetLibrary;
import top.iencand.translex.client.translate.model.StyledText;
import top.iencand.translex.client.translate.model.TranslationCacheEntry;
import top.iencand.translex.client.translate.model.TranslationFormat;
import top.iencand.translex.client.translate.ravengard.RavengardMode;
import top.iencand.translex.client.translate.ravengard.RavengardTextGate;
import top.iencand.translex.client.translate.ravengard.RavengardTranslationGate;
import top.iencand.translex.client.util.TooltipKeyUtil;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import top.iencand.translex.client.translate.ItemTranslationOutcome;

/**
 * Ravengard 自动 Tooltip 管线。
 *
 * <p>Ravengard 模式开启后，容器预热器和 Tooltip 回调都会调用本管线。每次调用只做
 * 轻量识别、缓存查询和缺失行提交；多个缺失行共用一个
 * BatchDispatcher 请求。数字在编码前变成占位符，颜色不进入动态键，完成后使用当前
 * Tooltip Component 解码，因此倒计时和数值变化不会产生重复请求。</p>
 */
public final class RavengardTooltipPipeline {

    private static final Logger LOGGER = LoggerFactory.getLogger("Translex/RavengardTooltip");

    private final TranslationService translationService;
    private final BatchDispatcher dispatcher;
    private final RavengardTranslationGate gate = new RavengardTranslationGate();
    private final tsp.RecoveryStats recoveryStats;
    private final ItemPresetLibrary presets;

    public RavengardTooltipPipeline(
            TranslationService sharedService, tsp.RecoveryStats recoveryStats, ItemPresetLibrary presets) {
        this.presets = Objects.requireNonNull(presets, "presets");
        this.translationService = Objects.requireNonNull(sharedService, "sharedService");
        this.recoveryStats = recoveryStats;
        PipelineConfig config = new PipelineConfig(
                "TL_RAVENGARD_TOOLTIP",
                350,
                cfg -> translationService.usesTspSyntax(
                        translationService.resolveProtocolId(cfg.styleProtocol))
                        ? TranslationPrompts.itemSystemPromptTsp(
                                cfg.targetLanguage, cfg.properNounMode)
                        : TranslationPrompts.itemSystemPrompt(
                                cfg.targetLanguage, cfg.properNounMode),
                cfg -> cfg.userItemPrompt,
                "Translex-Dispatcher-RavengardTooltip", RequestPriority.BACKGROUND);
        this.dispatcher = BatchDispatcher.quiet(config, sharedService);
    }

    /** 在 ItemTooltipCallback 中调用；不依赖全局 outputMode，也不依赖按 P 激活。 */
    public void warm(ItemStack stack, List<Component> originalLines) {
        if (stack == null || stack.isEmpty()
                || !RavengardMode.isEnabled()
                || !RavengardMode.matchesTooltip(originalLines)) {
            return;
        }

        translate(stack, originalLines, false, null);
    }

    /** Manual and background work must use the same numeric templates and display cache. */
    public void translate(ItemStack stack, List<Component> originalLines, boolean force,
                          Consumer<ItemTranslationOutcome> completion) {
        String itemId = TooltipKeyUtil.itemId(stack);
        long resetAt = presets.resetAt(itemId);
        List<Component> lines = List.copyOf(originalLines);
        List<String> dynamicCached = force ? null : TemporaryTooltipCache.peekDynamic(stack, lines);
        TranslationRequestContext context = dispatcher.captureContext();
        TemporaryTooltipCache.Session displaySession = TemporaryTooltipCache.capture(
                TooltipTranslationContext.fromRequest(context), context.outputMode());
        String formatId = effectiveFormat(context);
        TranslationFormat format = translationService.formatFor(
                formatId, context.tspChecksum());
        List<String> entries = Collections.synchronizedList(
                new ArrayList<>(Collections.nCopies(lines.size(), "")));
        List<PendingLine> pending = new ArrayList<>();
        Consumer<ItemTranslationOutcome> finish = outcome -> {
            if (completion == null) return;
            if (outcome == ItemTranslationOutcome.SUCCESS && !"chat".equals(context.outputMode())) {
                boolean published = presets.publishIfCurrent(itemId, resetAt,
                        () -> saveManualDisplay(stack, lines, entries, context, displaySession, format));
                if (!published) outcome = ItemTranslationOutcome.FAILED;
            }
            completion.accept(outcome);
        };

        for (int i = 0; i < lines.size(); i++) {
            Component line = lines.get(i);
            if (line == null || line.getString().isBlank()
                    || !needsTranslation(line.getString())) {
                continue;
            }

            StyledText styled = StyledText.ofDynamicTooltip(line);
            if (dynamicCached != null && dynamicCached.size() == lines.size()) {
                String previous = dynamicCached.get(i);
                if (canReuse(styled, previous, context.tspChecksum())) {
                    entries.set(i, previous);
                    continue;
                }
            }
            TranslationFormat.Encoded encoded = format.encode(styled);
            TranslationCacheKey cacheKey = TranslationCacheKey.fromRequest(
                    TranslationSource.RAVENGARD_TOOLTIP, encoded.template(), format.id(), context);
            if (completion == null && gate.waiting(cacheKey.storageKey())) continue;
            if (!force) {
                TranslationService.CacheLookup cached = lookup(cacheKey, context, styled, itemId, i, resetAt);
                if (cached.hit()) {
                    entries.set(i, cached.entry().toJson());
                    continue;
                }

                String glossed = TranslationPrompts.usesChineseTerms(context.targetLanguage())
                        ? TranslationCacheManager.applyGlossaryToTemplate(encoded.template(), format.id())
                        : encoded.template();
                if (!TranslationCacheManager.templateStillHasEnglish(glossed, format.id())) {
                    if (format.decodeStrict(glossed, styled, false, null, recoveryStats) != null) {
                        var entry = new TranslationCacheEntry(format.id(), glossed, null, context.tspChecksum());
                        entries.set(i, entry.toJson());
                        presets.publishIfCurrent(itemId, resetAt, () -> translationService.putCached(cacheKey, entry));
                        continue;
                    }
                }
            }

            if (!context.canAutoRequest() || (completion == null && !force && dispatcher.backgroundPaused())) continue;
            String key = cacheKey.storageKey();
            RavengardTranslationGate.Claim claim = force ? gate.refresh(key) : gate.claimMissing(key);
            if (claim == RavengardTranslationGate.Claim.SUBMIT
                    || (completion != null && claim == RavengardTranslationGate.Claim.IN_FLIGHT)) {
                pending.add(new PendingLine(i, line, styled, encoded, cacheKey, gate.requestToken(key)));
            }
        }

        if (containsEntry(entries) && !entries.equals(dynamicCached)) {
            presets.publishIfCurrent(itemId, resetAt,
                    () -> TemporaryTooltipCache.putDynamic(stack, lines, entries, displaySession));
        }
        if (pending.isEmpty()) {
            if (completion != null) finish.accept(hasAllEntries(lines, entries) ? ItemTranslationOutcome.SUCCESS
                    : !context.canAutoRequest() ? ItemTranslationOutcome.MISSING_KEY : ItemTranslationOutcome.FAILED);
            return;
        }

        List<CompletableFuture<ItemTranslationOutcome>> work = new ArrayList<>();
        for (PendingLine task : pending) {
            var submitted = dispatcher.submitForItem(task.encoded().template(), format.id(),
                    task.original().getString(), null, context, completion != null || force);
            work.add(submitted.handle((translated, error) -> {
                String key = task.cacheKey().storageKey();
                if (error instanceof java.util.concurrent.CancellationException) {
                    gate.discard(task.requestToken(), key);
                    return ItemTranslationOutcome.FAILED;
                }
                boolean valid = error == null && translated != null && !translated.isBlank()
                        && TranslationRecord.hasSameNumericPlaceholders(task.encoded().template(), translated);
                if (valid) {
                    valid = translationService.decodeStrictOrFallback(format.id(), context.tspChecksum(),
                            translated, task.styled(), false, null, recoveryStats).decoded();
                }
                if (!valid) {
                    gate.fail(task.requestToken(), key);
                    return error instanceof BatchFailure reason ? ItemTranslationOutcome.fromStatus(reason.status)
                            : ItemTranslationOutcome.FAILED;
                }
                var entry = new TranslationCacheEntry(format.id(), translated, null, context.tspChecksum());
                boolean current = presets.publishIfCurrent(itemId, resetAt, () -> {
                    // A manual request may have joined a background request for this exact row.
                    if (gate.complete(task.requestToken(), key)) {
                        translationService.putCached(task.cacheKey(), entry);
                    } else if (!gate.isCompleted(key)) return;
                    entries.set(task.index(), entry.toJson());
                    TemporaryTooltipCache.putDynamic(stack, lines, List.copyOf(entries), displaySession);
                });
                if (!current) gate.discard(task.requestToken(), key);
                return current && !entries.get(task.index()).isEmpty()
                        ? ItemTranslationOutcome.SUCCESS : ItemTranslationOutcome.FAILED;
            }));
        }
        // One collection window covers every item in the scan. User actions can flush immediately.
        if (completion != null) {
            CompletableFuture.allOf(work.toArray(CompletableFuture[]::new)).whenComplete((done, failure) -> {
                ItemTranslationOutcome outcome = ItemTranslationOutcome.FAILED;
                if (failure == null) {
                    outcome = work.stream().map(CompletableFuture::join)
                            .filter(v -> v != ItemTranslationOutcome.SUCCESS).findFirst()
                            .orElse(ItemTranslationOutcome.SUCCESS);
                    if (outcome == ItemTranslationOutcome.FAILED && containsEntry(entries)) {
                        outcome = ItemTranslationOutcome.PARTIAL;
                    }
                }
                finish.accept(outcome);
            });
            dispatcher.flushNow();
        }
    }

    // A manual request should still be available through the chosen output mode after leaving
    // Ravengard. Preserve its numeric encoding rather than decoding it as a regular item line.
    private void saveManualDisplay(ItemStack stack, List<Component> lines, List<String> entries,
                                   TranslationRequestContext context, TemporaryTooltipCache.Session session,
                                   TranslationFormat format) {
        List<String> snapshot = new ArrayList<>(lines.size());
        for (int i = 0; i < lines.size(); i++) {
            var source = StyledText.ofDynamicTooltip(lines.get(i));
            String original = format.encode(source).template();
            TranslationCacheEntry row = TranslationCacheEntry.parse(entries.get(i));
            String text = row == null ? original : row.template();
            snapshot.add(original.isBlank() ? "" : new TranslationCacheEntry(
                    format.id(), text, null, context.tspChecksum(), original, true).toJson());
        }
        if ("temporary".equals(context.outputMode())) {
            TemporaryTooltipCache.put(stack, lines, snapshot, session);
        } else if ("permanent".equals(context.outputMode())) {
            presets.putTooltip(TooltipKeyUtil.buildKey(stack, lines), snapshot,
                    TooltipTranslationContext.fromRequest(context));
        }
    }

    static boolean canReuse(StyledText line, String entry, boolean checksum) {
        return entry != null && !entry.isEmpty() && TranslationService.restoreCachedStrict(
                TranslationCacheEntry.parse(entry), line, false, checksum) != null;
    }

    public List<String> lookupPersistent(ItemStack stack, List<Component> originalLines) {
        if (stack == null || stack.isEmpty() || originalLines == null
                || originalLines.size() < 2
                || !RavengardMode.isEnabled()
                || !RavengardMode.matchesTooltip(originalLines)) {
            return null;
        }

        String itemId = TooltipKeyUtil.itemId(stack);
        long resetAt = presets.resetAt(itemId);
        List<Component> lines = List.copyOf(originalLines);
        TranslationRequestContext context = dispatcher.captureContext();
        String formatId = effectiveFormat(context);
        TranslationFormat format = translationService.formatFor(
                formatId, context.tspChecksum());
        List<String> entries = new ArrayList<>(
                java.util.Collections.nCopies(lines.size(), ""));
        boolean hasTranslatedLine = false;

        for (int i = 0; i < lines.size(); i++) {
            Component line = lines.get(i);
            if (line == null || line.getString().isBlank()
                    || !needsTranslation(line.getString())) {
                continue;
            }

            StyledText styled = StyledText.ofDynamicTooltip(line);
            TranslationCacheKey cacheKey = TranslationCacheKey.fromRequest(
                    TranslationSource.RAVENGARD_TOOLTIP, format.encode(styled).template(), format.id(), context);
            if (gate.waiting(cacheKey.storageKey())) continue;
            TranslationService.CacheLookup cached = lookup(cacheKey, context, styled, itemId, i, resetAt);
            if (!cached.hit()) continue;
            entries.set(i, cached.entry().toJson());
            hasTranslatedLine = true;
        }

        return hasTranslatedLine ? entries : null;
    }

    private TranslationService.CacheLookup lookup(TranslationCacheKey key, TranslationRequestContext context,
                                                  StyledText styled, String itemId, int line, long resetAt) {
        // Older per-slot keys have no creation time. Once reset they must not be migrated back.
        if (resetAt > 0) return translationService.findItemCached(key, context, styled, recoveryStats, resetAt);
        return translationService.findRavengardTooltipCached(key, context, styled, itemId, line, recoveryStats);
    }

    public void clear() {
        gate.clear();
        dispatcher.invalidateSession();
    }

    public void clearFailures() { gate.clearFailures(); }

    public void shutdown() {
        dispatcher.shutdown();
        gate.clear();
    }

    private String effectiveFormat(TranslationRequestContext context) {
        String configured = translationService.resolveProtocolId(context.protocolId());
        return translationService.usesTspSyntax(configured) ? configured : "HYBRID";
    }

    private static boolean needsTranslation(String text) {
        if (text == null) return false;
        String normalized = text.replaceAll("§[0-9a-fk-or]", "").trim();
        // Ravengard uses compact machine-readable tags such as mKNIGHT for
        // class/item metadata. They are not player-facing prose.
        if (normalized.matches("^m[A-Z0-9_]+$")) {
            return false;
        }
        for (int i = 0; i < normalized.length(); i++) {
            char c = normalized.charAt(i);
            if ((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z')) return true;
        }
        return false;
    }

    private static boolean containsEntry(List<String> entries) {
        for (int i = 0; i < entries.size(); i++) {
            if (entries.get(i) != null && !entries.get(i).isEmpty()) return true;
        }
        return false;
    }

    public static boolean hasAllEntries(
            List<Component> lines, List<String> entries) {
        if (entries == null || entries.size() != lines.size()) {
            return false;
        }
        for (int i = 0; i < entries.size(); i++) {
            Component line = lines.get(i);
            if (line != null && needsTranslation(line.getString())
                    && (entries.get(i) == null || entries.get(i).isEmpty())) {
                return false;
            }
        }
        return true;
    }

    private record PendingLine(
            int index,
            Component original,
            StyledText styled,
            TranslationFormat.Encoded encoded,
            TranslationCacheKey cacheKey, Object requestToken) {}
}
