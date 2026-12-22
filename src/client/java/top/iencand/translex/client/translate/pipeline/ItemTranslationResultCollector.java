package top.iencand.translex.client.translate.pipeline;

import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import top.iencand.translex.client.config.ModConfig;
import top.iencand.translex.client.translate.TranslationService;
import top.iencand.translex.client.translate.TranslationPrompts;
import top.iencand.translex.client.translate.ItemTranslationOutcome;
import top.iencand.translex.client.translate.cache.TemporaryTooltipCache;
import top.iencand.translex.client.translate.cache.TooltipTranslationContext;
import top.iencand.translex.client.translate.cache.TranslationRecord;
import top.iencand.translex.client.translate.model.ItemPresetLibrary;
import top.iencand.translex.client.translate.model.TranslationCacheEntry;
import top.iencand.translex.client.translate.render.ChatRenderer;
import top.iencand.translex.client.util.TooltipKeyUtil;
import top.iencand.translex.client.web.ConsoleBroadcaster;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Completes submitted item translation tasks and owns all output side effects.
 *
 * <p>The pipeline plans work; this collector validates responses, updates caches,
 * rebuilds styled components, de-duplicates errors, renders the completed batch,
 * and persists the selected output mode.</p>
 */
final class ItemTranslationResultCollector {

    private static final Logger LOGGER = LoggerFactory.getLogger("Translex/ItemPipeline");
    private final List<Component> originalLines;
    private final String itemId;
    private final ItemStack stack;
    private final Component[] results;
    private final String[] storedTemplates;
    private final String displayId;
    private final Set<Integer> aiIndices;
    private final boolean debug;
    private final boolean simulated;
    private final long resetAt;
    private final String outputMode;
    private final ChatRenderer renderer;
    private final TranslationService translationService;
    private final ItemPresetLibrary presetLibrary;
    private final tsp.RecoveryStats recoveryStats;
    private final boolean ownsPipelineActivity;
    private final TooltipTranslationContext displayContext;
    private final TemporaryTooltipCache.Session displaySession;
    private final Set<Integer> completed = ConcurrentHashMap.newKeySet();
    private final AtomicBoolean errorReported = new AtomicBoolean(false);
    private final AtomicBoolean finished = new AtomicBoolean(false);
    private final java.util.function.Consumer<ItemTranslationOutcome> completion;
    private volatile ItemTranslationOutcome failure = ItemTranslationOutcome.FAILED;
    private final AtomicBoolean failed = new AtomicBoolean(false);

    ItemTranslationResultCollector(
            List<Component> originalLines,
            String itemId,
            ItemStack stack,
            Component[] results,
            String[] storedTemplates,
            String displayId,
            Set<Integer> aiIndices,
            boolean debug,
            String outputMode,
            ChatRenderer renderer,
            TranslationService translationService,
            ItemPresetLibrary presetLibrary,
            tsp.RecoveryStats recoveryStats,
            boolean ownsPipelineActivity,
            TooltipTranslationContext displayContext,
            TemporaryTooltipCache.Session displaySession,
            long resetAt, boolean simulated, java.util.function.Consumer<ItemTranslationOutcome> completion) {
        this.completion = completion;
        this.resetAt = resetAt;
        this.simulated = simulated;
        this.originalLines = originalLines;
        this.itemId = itemId;
        this.stack = stack;
        this.results = results;
        this.storedTemplates = storedTemplates;
        this.displayId = displayId;
        this.aiIndices = aiIndices;
        this.debug = debug;
        this.outputMode = outputMode;
        this.renderer = renderer;
        this.translationService = translationService;
        this.presetLibrary = presetLibrary;
        this.recoveryStats = recoveryStats;
        this.ownsPipelineActivity = ownsPipelineActivity;
        this.displayContext = displayContext;
        this.displaySession = displaySession;
    }

    private boolean wasReset() {
        return presetLibrary != null && presetLibrary.resetAt(itemId) != resetAt;
    }

    void finishImmediately() {
        finish();
    }

    void attach(List<ItemTranslationTask> tasks) {
        for (ItemTranslationTask task : tasks) {
            task.future().whenComplete((translated, error) -> {
                try {
                    if (!wasReset() && error instanceof BatchFailure reason) reportErrorOnce(reason);
                    if (wasReset() || error != null || translated == null || translated.isBlank()) {
                        fallbackParagraph(task);
                    } else if (task.isParagraph()) {
                        completeParagraph(task, translated);
                    } else {
                        completeLine(task, translated);
                    }
                } catch (RuntimeException e) {
                    LOGGER.warn("Item translation could not be displayed", e);
                    fallbackParagraph(task);
                } finally {
                    maybeFinish();
                }
            });
        }
    }

    private void completeLine(ItemTranslationTask task, String translated) {
        int index = task.startLine();
        Component original = task.original().component();

        String validated = translationService.usesTspSyntax(task.formatId())
                ? translated
                : ItemTranslationValidator.validateTranslation(task.template(), translated, index);
        if (validated != null) {
            TranslationService.DecodeResult decode = translationService.decodeStrictOrFallback(
                    task.formatId(), task.tspChecksum(), validated, task.original(), false,
                    task.registryHash(), recoveryStats);
            if (decode.decoded() && TranslationRecord.hasSameNumericPlaceholders(task.template(), validated)) {
                storeResult(task, validated);
                results[index] = decode.component();
                storedTemplates[index] = cacheEntry(task, validated);
                debug(index, task, validated, "decoded");
            } else {
                results[index] = original;
                storedTemplates[index] = "";
                debug(index, task, validated, "decode-null-fallback-original");
            }
        } else {
            results[index] = original;
            storedTemplates[index] = "";
            debug(index, task, translated, "validation-rejected");
        }
        if (storedTemplates[index] == null || storedTemplates[index].isEmpty()) {
            failed.set(true);
            storedTemplates[index] = null;
        }
        completed.add(index);
    }

    private void completeParagraph(ItemTranslationTask task, String translated) {
        int start = task.startLine();
        try {
            TranslationService.DecodeResult decode = translationService.decodeStrictOrFallback(
                    task.formatId(), task.tspChecksum(), translated, task.original(), true,
                    task.registryHash(), recoveryStats);
            Component translatedParagraph = decode.component();
            if (!decode.decoded() || !TranslationRecord.hasSameNumericPlaceholders(task.template(), translated)) {
                debug(start, task, translated, "paragraph-decode-null-fallback-original");
                fallbackParagraph(task);
                return;
            } else {
                storeResult(task, translated);
                storedTemplates[start] = cacheEntry(task, translated.replace("\n", " "));
                debug(start, task, translated, "paragraph-decoded");
            }

            results[start] = translatedParagraph;
            for (int line = start + 1; line < task.endLineExclusive(); line++) {
                results[line] = null;
                storedTemplates[line] = "";
            }
            markParagraphCompleted(task);
        } catch (Exception exception) {
            LOGGER.warn("Paragraph render failed at lines {}-{}, fallback to original: {}",
                    start, task.endLineExclusive() - 1, exception.getMessage());
            debug(start, task, translated, "paragraph-exception");
            fallbackParagraph(task);
        }
    }

    private void fallbackParagraph(ItemTranslationTask task) {
        failed.set(true);
        for (int line = task.startLine(); line < task.endLineExclusive(); line++) {
            results[line] = task.isParagraph() ? originalLines.get(line) : task.original().component();
            storedTemplates[line] = null;
            completed.add(line);
        }
    }

    private void markParagraphCompleted(ItemTranslationTask task) {
        for (int line = task.startLine(); line < task.endLineExclusive(); line++) {
            completed.add(line);
        }
    }

    private void maybeFinish() {
        if (completed.size() == aiIndices.size()) {
            finish();
        }
    }

    private void finish() {
        if (!finished.compareAndSet(false, true)) {
            return;
        }
        if (debug) {
            LOGGER.info("StyleDump END - item={}", itemId);
        }
        ItemTranslationOutcome outcome = failure;
        try {
            if (wasReset()) return;
            if ("chat".equals(outputMode) || simulated) {
                renderer.renderResult(joinTexts(originalLines), joinTextsSafe(results), displayId);
            }
            // A failed refresh must not overwrite an existing good tooltip with fallback lines.
            if (!failed.get()) {
                if (!simulated && !publish(() -> handleOutputMode(storedTemplates))) return;
                outcome = ItemTranslationOutcome.SUCCESS;
            } else if (!simulated && !"chat".equals(outputMode) && stack != null && !stack.isEmpty()) {
                String key = TooltipKeyUtil.buildKey(stack, originalLines);
                if (!publish(() -> TemporaryTooltipCache.putPartial(
                        key, java.util.Arrays.asList(storedTemplates), displaySession))) return;
                if (outcome == ItemTranslationOutcome.FAILED && TemporaryTooltipCache.partial(key) != null) {
                    outcome = ItemTranslationOutcome.PARTIAL;
                }
            }
        } finally {
            try {
                completion.accept(outcome);
            } finally {
                if (ownsPipelineActivity) ModConfig.endTranslationActivity();
            }
        }
    }

    private void reportErrorOnce(BatchFailure reason) {
        if (errorReported.compareAndSet(false, true)) {
            failure = ItemTranslationOutcome.fromStatus(reason.status);
            if ("chat".equals(outputMode)) renderer.renderError(reason.getMessage(), displayId);
        }
    }

    private boolean publish(Runnable action) {
        if (presetLibrary != null) return presetLibrary.publishIfCurrent(itemId, resetAt, action);
        action.run();
        return true;
    }

    private void storeResult(ItemTranslationTask task, String translated) {
        if (simulated) return;
        publish(() -> {
            translationService.putCached(task.cacheKey(), translationEntry(task, translated));
            if (TranslationPrompts.usesChineseTerms(task.cacheKey().targetLanguage())) {
                ItemTranslationValidator.learnFromTranslation(task.template(), translated, task.formatId());
            }
        });
    }

    private String cacheEntry(ItemTranslationTask task, String template) {
        return translationEntry(task, template).forDisplay(task.template());
    }

    private TranslationCacheEntry translationEntry(ItemTranslationTask task, String template) {
        return new TranslationCacheEntry(task.formatId(), template, task.registryHash(), task.tspChecksum());
    }

    private void debug(int index, ItemTranslationTask task, String translated, String outcome) {
        LOGGER.info("Item translation result: line={} format={} checksum={} outcome={}",
                index, task.formatId(), task.tspChecksum(), outcome);
        if (debug) {
            String detail = "Item translation result detail: line=" + index
                    + " format=" + task.formatId()
                    + " checksum=" + task.tspChecksum()
                    + " outcome=" + outcome
                    + " translated=" + preview(translated);
            LOGGER.info(detail);
            ConsoleBroadcaster.broadcast("DEBUG", detail);
        }
    }

    private static String preview(String value) {
        if (value == null) return "<null>";
        String compact = value.replace('\n', ' ').replace('\r', ' ');
        return compact.length() <= 240 ? compact : compact.substring(0, 240) + "...";
    }

    /**
     * Cache entries are already one item per original tooltip Component.
     * Do not serialize them through a newline-delimited string: a single
     * Component may legitimately contain an embedded newline (key14 in the
     * Withered Gemstone Gauntlet tooltip is such a case), and splitting that
     * string corrupts the JSON entry and shifts every following line.
     */
    private void handleOutputMode(String[] templates) {
        List<String> lines = copyTemplateEntries(templates);
        switch (outputMode) {
            case "permanent" -> {
                if (stack != null && !stack.isEmpty()) {
                    String key = TooltipKeyUtil.buildKey(stack, originalLines);
                    if (key != null) {
                        presetLibrary.putTooltip(key, lines, displayContext);
                        TemporaryTooltipCache.discardPartial(key, displaySession);
                    }
                }
            }
            case "temporary" -> {
                if (stack != null && !stack.isEmpty()) {
                    TemporaryTooltipCache.put(stack, originalLines, lines, displaySession);
                }
            }
        }
    }

    /**
     * Preserve the one-entry-per-original-tooltip-component boundary.
     *
     * <p>A serialized cache entry is JSON and may contain a real embedded newline
     * inside its {@code template} value. Joining entries with {@code "\n"} and
     * splitting them later would corrupt that JSON and shift all following
     * tooltip indexes.</p>
     */
    static List<String> copyTemplateEntries(String[] templates) {
        if (templates == null || templates.length == 0) {
            return List.of();
        }
        List<String> lines = new ArrayList<>(templates.length);
        for (String template : templates) {
            lines.add(template == null ? "" : template);
        }
        return lines;
    }

    private static String joinTexts(List<Component> lines) {
        StringBuilder joined = new StringBuilder();
        for (int i = 0; i < lines.size(); i++) {
            joined.append(lines.get(i).getString());
            if (i < lines.size() - 1) {
                joined.append("\n");
            }
        }
        return joined.toString();
    }

    private static String joinTextsSafe(Component[] lines) {
        StringBuilder joined = new StringBuilder();
        boolean first = true;
        for (Component line : lines) {
            if (line == null) {
                continue;
            }
            if (!first) {
                joined.append("\n");
            }
            joined.append(line.getString());
            first = false;
        }
        return joined.toString();
    }
}
