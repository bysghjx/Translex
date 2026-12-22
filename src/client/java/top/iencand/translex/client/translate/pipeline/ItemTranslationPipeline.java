package top.iencand.translex.client.translate.pipeline;

import net.minecraft.world.item.ItemStack;
import net.minecraft.network.chat.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import top.iencand.translex.client.config.ModConfig;
import top.iencand.translex.client.translate.TranslationPrompts;
import top.iencand.translex.client.translate.TranslationRequestContext;
import top.iencand.translex.client.translate.TranslationService;
import top.iencand.translex.client.translate.ItemTranslationOutcome;
import top.iencand.translex.client.translate.cache.TemporaryTooltipCache;
import top.iencand.translex.client.translate.cache.TooltipTranslationContext;
import top.iencand.translex.client.translate.cache.TranslationCacheManager;
import top.iencand.translex.client.translate.model.ItemPresetLibrary;
import top.iencand.translex.client.translate.model.StyledText;
import top.iencand.translex.client.translate.cache.TranslationCacheKey;
import top.iencand.translex.client.translate.cache.TranslationSource;
import top.iencand.translex.client.translate.model.StyleCodec;
import top.iencand.translex.client.translate.model.TranslationCacheEntry;
import top.iencand.translex.client.translate.model.TranslationFormat;
import top.iencand.translex.client.translate.render.ChatRenderer;
import top.iencand.translex.client.util.TooltipKeyUtil;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * 物品说明（lore）翻译管线 facade。
 *
 * <p>独立的 {@link BatchDispatcher}（item 配置，使用 itemTranslationPrompt）+ 行级 shard 缓存
 * （{@link TranslationCacheManager}，保留）+ {@link ItemPresetLibrary}（permanent）
 * + {@link TemporaryTooltipCache}（temporary）。段落合并翻译（跨行描述行整段送 AI），
 * 全部完成后统一渲染并按输出模式存储。</p>
 *
 * <p>存储缓存键统一经 {@link TooltipKeyUtil}（{@code itemId#v2:titleHash:loreHash}），与替换查找一致，避免串台。</p>
 */
public class ItemTranslationPipeline {

    private static final Logger LOGGER = LoggerFactory.getLogger("Translex/ItemPipeline");
    private final ChatRenderer renderer = new ChatRenderer();
    private final TranslationService translationService;
    private final ItemPresetLibrary presetLibrary = new ItemPresetLibrary();
    private final BatchDispatcher dispatcher;

    private final tsp.RecoveryStats recoveryStats;

    public ItemTranslationPipeline(TranslationService sharedService, tsp.RecoveryStats recoveryStats) {
        this.translationService = sharedService;
        PipelineConfig config = new PipelineConfig(
                "TL_ITEM",
                1500,
                cfg -> {
                    // TSP / HYBRID 都用 [[ID||]] 格式，用 TSP 强 prompt；sN 用 <sN> prompt
                    return sharedService.usesTspSyntax(cfg.styleProtocol)
                            ? TranslationPrompts.itemSystemPromptTsp(cfg.targetLanguage, cfg.properNounMode)
                            : TranslationPrompts.itemSystemPrompt(cfg.targetLanguage, cfg.properNounMode);
                },
                cfg -> cfg.userItemPrompt,
                "Translex-Dispatcher-Item"
        );
        this.dispatcher = BatchDispatcher.quiet(config, sharedService);
        this.recoveryStats = recoveryStats;
        presetLibrary.load();
    }

    public void initializePersistence(File file) {
        translationService.initializeCache(file);
    }

    public ItemPresetLibrary getPresetLibrary() { return presetLibrary; }
    /** 保留旧接口，实际缓存生命周期由共享 TranslationService 管理。 */
    public TranslationCacheManager getCacheManager() { return translationService.cacheManager(); }

    /**
     * 翻译物品说明。先按段落分组（连续无冒号描述行合并），段落整段翻译给 AI 跨行上下文；
     * 独立行（stat/标题/Bazaar）走逐行逻辑。各行/段落并行，全部完成后统一渲染并按输出模式存储。
     */
    public void translateItemLoreTemplates(List<Component> originalLines, String itemId,
                                            String itemDisplayName, ItemStack stack, boolean force,
                                            java.util.function.Consumer<ItemTranslationOutcome> completion) {
        if (originalLines == null || originalLines.isEmpty()) {
            completion.accept(ItemTranslationOutcome.FAILED);
            return;
        }
        int n = originalLines.size();
        String actualId = stack == null || stack.isEmpty() ? itemId : TooltipKeyUtil.itemId(stack);
        long resetAt = presetLibrary.resetAt(actualId);
        TranslationRequestContext requestContextSnapshot = dispatcher.captureContext();
        TooltipTranslationContext displayContext = TooltipTranslationContext.fromRequest(requestContextSnapshot);
        boolean useDictionary = !force && TranslationPrompts.usesChineseTerms(requestContextSnapshot.targetLanguage());
        TemporaryTooltipCache.Session displaySession = TemporaryTooltipCache.capture(
                displayContext, requestContextSnapshot.outputMode());
        String protocolIdSnapshot = translationService.resolveProtocolId(
                requestContextSnapshot.protocolId());
        boolean tspChecksumSnapshot = requestContextSnapshot.tspChecksum();

        Component[] result = new Component[n];
        String[] storedTemplates = new String[n];
        String displayId = "IL_" + System.currentTimeMillis();

        List<ItemTranslationTask> tasks = new ArrayList<>();
        java.util.Set<Integer> aiIndices = new java.util.LinkedHashSet<>();

        boolean debug = requestContextSnapshot.debugMode();
        String[] originalTemplates = debug ? new String[n] : null;
        if (debug) {
            LOGGER.info("══════ StyleDump START - item={} ══════", itemId);
        }

        // 段落分组：连续无冒号描述行合并成段落整段翻译，给 AI 跨行上下文，避免逐行脑补
        List<ParagraphGrouper.Group> groups = ParagraphGrouper.group(originalLines);
        for (ParagraphGrouper.Group g : groups) {
            if (g.isParagraph()) {
                // ── 段落路径：合并多行整段翻译 ──
                int start = g.startIndex();
                int cnt = g.lineCount();
                List<Component> paraLines = originalLines.subList(start, g.endIndexExclusive());
                // 合并成一个 Text（\n 分隔）
                net.minecraft.network.chat.MutableComponent combined = net.minecraft.network.chat.Component.literal("");
                for (int j = 0; j < paraLines.size(); j++) {
                    if (j > 0) combined.append(net.minecraft.network.chat.Component.literal("\n"));
                    combined.append(paraLines.get(j));
                }
                StyledText styledParagraph = StyledText.of(combined);
                TranslationFormat format = translationService.formatFor(
                        protocolIdSnapshot, tspChecksumSnapshot);
                TranslationFormat.Encoded encoded = format.encode(styledParagraph);
                TranslationCacheKey paraCacheKey = TranslationCacheKey.fromRequest(TranslationSource.ITEM_PARAGRAPH,
                        encoded.template(), format.id(), requestContextSnapshot);
                if (debug) {
                    for (int j = 0; j < cnt; j++) originalTemplates[start + j] = encoded.template();
                }
                TranslationService.CacheLookup paraCached = force ? null : translationService.findItemCached(
                        paraCacheKey, requestContextSnapshot, styledParagraph, recoveryStats, resetAt);
                boolean cacheHit = paraCached != null && paraCached.hit();
                if (cacheHit) {
                    TranslationCacheEntry entry = paraCached.entry();
                    result[start] = paraCached.component();
                    storedTemplates[start] = new TranslationCacheEntry(entry.format(),
                            entry.template().replace("\n", " "), entry.registryHash(),
                            entry.tspChecksumOr(tspChecksumSnapshot)).forDisplay(encoded.template());
                    for (int j = 1; j < cnt; j++) {
                        result[start + j] = null;
                        storedTemplates[start + j] = "";
                    }
                }
                if (!cacheHit) {
                    // 词库预翻译 short-circuit（全命中不发 AI）
                    String glossedTmpl = useDictionary
                            ? TranslationCacheManager.applyGlossaryToTemplate(encoded.template(), format.id()) : encoded.template();
                    if (!TranslationCacheManager.templateStillHasEnglish(glossedTmpl, format.id())) {
                        Component paraComponent = format.decode(glossedTmpl, styledParagraph, true,
                                encoded.registryHash(), recoveryStats);
                        if (paraComponent != null) {
                            result[start] = paraComponent;
                            storedTemplates[start] = new TranslationCacheEntry(format.id(),
                                    glossedTmpl.replace("\n", " "), encoded.registryHash(),
                                    tspChecksumSnapshot).forDisplay(encoded.template());
                            for (int j = 1; j < cnt; j++) {
                                result[start + j] = null;
                                storedTemplates[start + j] = "";
                            }
                            continue;
                        }
                    }
                    for (int j = 0; j < cnt; j++) {
                        result[start + j] = originalLines.get(start + j);  // 临时原文，future 完成后替换
                        aiIndices.add(start + j);
                    }
                    tasks.add(ItemTranslationTask.ofParagraph(
                            start, cnt,
                            dispatcher.submitForItem(encoded.template(), format.id(),
                                    combined.getString(), null, requestContextSnapshot),
                            styledParagraph, encoded.template(), paraCacheKey,
                            format.id(), encoded.registryHash(), tspChecksumSnapshot));
                }
            } else {
                // ── 单行路径 ──
                int i = g.startIndex();
                Component lineComp = originalLines.get(i);
                String lineText = lineComp.getString();

                // Bazaar 价格行不翻译（保留原文）：价格行每次都因数值变化 miss 缓存
                if (isSkippedPriceLine(lineText)) {
                    result[i] = lineComp;
                    TranslationFormat priceFmt = translationService.formatFor(
                            protocolIdSnapshot, tspChecksumSnapshot);
                    TranslationFormat.Encoded priceEnc = priceFmt.encode(lineComp);
                    storedTemplates[i] = new TranslationCacheEntry(
                            priceFmt.id(), priceEnc.template(), priceEnc.registryHash(),
                            tspChecksumSnapshot).forDisplay(priceEnc.template());
                    if (debug) originalTemplates[i] = priceEnc.template();
                    continue;
                }

                String glossed = useDictionary ? TranslationCacheManager.applyGlossaryStatic(lineText) : lineText;  // 纯文本版（回退用）
                StyledText styledLine = StyledText.of(lineComp);
                TranslationFormat format = translationService.formatFor(
                        protocolIdSnapshot, tspChecksumSnapshot);
                TranslationFormat.Encoded encoded = format.encode(styledLine);

                // 调试：sN 输出样式信息（直接复用 StyledText 的一次提取结果）
                if (debug && "SN".equals(format.id())) {
                    String type = (i == 0) ? "NAME" : "LORE";
                    LOGGER.info(StyleCodec.dumpExtraction(
                            String.format("%s#%d", type, i),
                            styledLine.extractionResult().styleMap(),
                            styledLine.snTemplate()));
                }
                if (encoded.template().isBlank()) {
                    result[i] = lineComp;
                    storedTemplates[i] = "";
                    continue;
                }
                TranslationCacheKey ck = TranslationCacheKey.fromRequest(TranslationSource.ITEM_LINE,
                        encoded.template(), format.id(), requestContextSnapshot);
                // Ctrl+P bypasses ordinary records; presets and output storage remain separate.
                TranslationService.CacheLookup cached = force ? null : translationService.findItemCached(
                        ck, requestContextSnapshot, styledLine, recoveryStats, resetAt);
                if (cached != null && cached.hit()) {
                    result[i] = cached.component();
                    storedTemplates[i] = cached.entry().forDisplay(encoded.template());
                    if (debug) originalTemplates[i] = encoded.template();
                    continue;
                }

                // 词库预翻译：SN + TSP/HYBRID 都支持。全命中（无英文剩余）-> 短路不发 AI。
                // TSP 的 hash 是原文 text 的 sha4，词典只改 text 不改 hash 字段，checksum 校验仍通过。
                String glossedTmpl = useDictionary
                        ? TranslationCacheManager.applyGlossaryToTemplate(encoded.template(), format.id()) : encoded.template();
                if (!TranslationCacheManager.templateStillHasEnglish(glossedTmpl, format.id())) {
                    Component decoded = format.decode(glossedTmpl, styledLine, false,
                            encoded.registryHash(), recoveryStats);
                    if (decoded != null) {
                        result[i] = decoded;
                        storedTemplates[i] = new TranslationCacheEntry(
                                format.id(), glossedTmpl, encoded.registryHash(),
                                tspChecksumSnapshot).forDisplay(encoded.template());
                        if (debug) originalTemplates[i] = encoded.template();
                        continue;
                    }
                }
                // 发 AI
                result[i] = lineComp;  // 临时原文，future 完成后替换
                storedTemplates[i] = glossed;
                aiIndices.add(i);
                tasks.add(ItemTranslationTask.ofLine(
                        i,
                        dispatcher.submitForItem(encoded.template(), format.id(),
                                lineText, glossed, requestContextSnapshot),
                        styledLine, encoded.template(), ck,
                        format.id(), encoded.registryHash(), tspChecksumSnapshot));
                if (debug) originalTemplates[i] = encoded.template();
            }
        }

        // 所有行已 submit 到 dispatcher。额外持有一份“整条管线”的活动引用，
        // 防止每个 Future 完成后 reload 抢在结果收集器/缓存写入之前执行。
        boolean ownsPipelineActivity = !aiIndices.isEmpty();
        if (ownsPipelineActivity) {
            ModConfig.beginTranslationActivity();
        }

        // 同一物品的待翻译行已收齐，立即提交。
        try {
            dispatcher.flushNow();
        } catch (RuntimeException e) {
            if (ownsPipelineActivity) {
                ModConfig.endTranslationActivity();
            }
            throw e;
        }

        ItemTranslationResultCollector collector = new ItemTranslationResultCollector(
                originalLines, actualId, stack, result, storedTemplates, displayId,
                aiIndices, debug, requestContextSnapshot.outputMode(), renderer,
                translationService, presetLibrary,
                recoveryStats, ownsPipelineActivity, displayContext, displaySession,
                resetAt, requestContextSnapshot.simulated(), completion);
        if (aiIndices.isEmpty()) {
            collector.finishImmediately();
            return;
        }
        collector.attach(tasks);
    }

    /** 价格行跳过翻译（保留原文）：Bazaar 买/卖均价、合成价格。数值常变且翻译价值低。 */
    private static boolean isSkippedPriceLine(String text) {
        if (text == null) return false;
        return text.contains("Bazaar Buy-Avg") || text.contains("Bazaar Sell-Avg")
                || text.contains("Crafting Price")
                || text.contains("Auction Lowest BIN")
                || text.contains("Est. Item Value");
    }

    public void shutdown() {
        dispatcher.shutdown();
        presetLibrary.shutdown();
    }

    /** 使当前物品翻译会话失效（关 GUI 时调用），丢弃进行中的异步回调。 */
    public void invalidateSession() {
        dispatcher.invalidateSession();
    }
}
