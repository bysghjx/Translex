package top.iencand.translex.client.translate.pipeline;

import top.iencand.translex.client.translate.RequestPriority;
import top.iencand.translex.client.translate.RequestUsage;
import top.iencand.translex.client.web.CacheDiagnostics;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.minecraft.client.Minecraft;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import top.iencand.translex.client.config.ModConfig;
import top.iencand.translex.client.translate.TranslationResult;
import top.iencand.translex.client.translate.TranslationRequestContext;
import top.iencand.translex.client.translate.TranslationService;
import top.iencand.translex.client.translate.RequestHandle;
import top.iencand.translex.client.translate.RequestRows;
import top.iencand.translex.client.util.I18nHelper;
import top.iencand.translex.client.web.ConsoleBroadcaster;
import top.iencand.translex.client.translate.cache.TranslationSource;

import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;

/**
 * 可复用的网络批处理器：有界批处理、请求去重、字典格式载荷、防御性响应清理、缺失条目小批重试。
 *
 * <p>由原 {@code TranslationDispatcher} 改造而来，通过注入的 {@link PipelineConfig}
 * 区分各管线的 system prompt、批处理窗口、进度行 displayId、调度线程名。
 * 聊天管线与物品管线各持有一个独立实例，去重表 {@code pendingRequests} 天然按实例隔离，
 * 因此不会跨管线去重（彻底分离）。</p>
 *
 * <p>多个实例共享同一个 {@link TranslationService}（底层复用 OkHttp 连接池）。</p>
 */
public class BatchDispatcher {

    private static final Logger LOGGER = LoggerFactory.getLogger("Translex/BatchDispatcher");
    private static final int MAX_BATCH_ENTRIES = 50;
    private static final int MAX_BATCH_CHARS = 6500;
    private static final int RETRY_BATCH_ENTRIES = 8;
    private static final int RETRY_BATCH_CHARS = 1400;
    private static final int MAX_MISSING_RETRIES = 1;

    // -------- 管线配置 --------
    private final PipelineConfig config;
    private final RequestUsage.Source source;

    // -------- 请求去重（按实例隔离） --------
    private final ConcurrentHashMap<BatchKey, BatchEntry> pendingRequests =
            new ConcurrentHashMap<>();

    // -------- 批处理队列 --------
    private final List<BatchEntry> batchQueue = Collections.synchronizedList(new ArrayList<>());
    private final ScheduledExecutorService windowScheduler;
    private final BatchProgress progress;
    private ScheduledFuture<?> windowFuture;
    private long windowGeneration;
    private final LabelBatchWindow labelWindow;

    // -------- 组件（requester 共享注入） --------
    private final TranslationService translationService;
    private final Executor clientExecutor;
    private final Runnable beginActivity;
    private final Runnable endActivity;
    private final Set<ActivityLease> activeActivities = ConcurrentHashMap.newKeySet();
    private final Set<BatchEntry> outstandingEntries = ConcurrentHashMap.newKeySet();
    private final Set<BatchFlight> activeFlights = ConcurrentHashMap.newKeySet();

    // -------- 批处理状态 --------
    private final java.util.concurrent.atomic.AtomicInteger batchSeq =
            new java.util.concurrent.atomic.AtomicInteger();
    private final Object lifecycleLock = new Object();
    private volatile boolean shutdown;

    /** 会话纪元：关 GUI/切会话时递增，用于丢弃旧异步回调，防止写入新会话。 */
    private final java.util.concurrent.atomic.AtomicLong sessionEpoch = new java.util.concurrent.atomic.AtomicLong(0);

    /** End the old session, cancel its service subscriptions and complete queued results with originals. */
    public void invalidateSession() {
        List<BatchEntry> entries;
        List<BatchFlight> flights;
        synchronized (lifecycleLock) {
            sessionEpoch.incrementAndGet();
            if (windowFuture != null) windowFuture.cancel(false);
            windowFuture = null;
            windowGeneration++;
            if (labelWindow != null) labelWindow.reset();
            batchQueue.clear();
            entries = List.copyOf(outstandingEntries);
            flights = List.copyOf(activeFlights);
        }
        for (BatchFlight flight : flights) flight.cancel();
        completeOriginal(entries);
        progress.changed();
    }

    /** 立即 flush 当前队列（取消待触发的窗口定时器）。物品管线在所有行 submit 后调用，
     *  行到齐即发，不等固定窗口。 */
    public void flushNow() {
        flush(0);
    }

    private enum FailurePolicy { ORIGINAL, TRANSLATION_ONLY, REPORT_ERROR }

    private record BatchKey(String text, String processingFormat,
                            TranslationRequestContext context, FailurePolicy failurePolicy) {}

    private record BatchGroupKey(
            TranslationRequestContext context,
            String processingFormat) {}

    private record BatchEntry(int index, String text, CompletableFuture<String> future,
                              String debugOrig, String debugGlossed,
                              TranslationRequestContext context,
                              String processingFormat,
                              FailurePolicy failurePolicy,
                              ActivityLease activity) {}

    private static final class ActivityLease {
        private final java.util.function.BooleanSupplier needed;
        private final Runnable endActivity;
        private volatile RequestPriority priority;
        private final Set<ActivityLease> registry;
        private final java.util.concurrent.atomic.AtomicBoolean ended =
                new java.util.concurrent.atomic.AtomicBoolean();

        private ActivityLease(Runnable endActivity, Set<ActivityLease> registry, java.util.function.BooleanSupplier needed, RequestPriority priority) {
            this.priority = priority;
            this.needed = needed;
            this.endActivity = endActivity;
            this.registry = registry;
        }

        private boolean needed() {
            return !ended.get() && needed.getAsBoolean();
        }

        private void finish() {
            if (ended.compareAndSet(false, true)) {
                registry.remove(this);
                endActivity.run();
            }
        }
    }

    /** Own one service subscription, including races during handle installation. */
    private final class BatchFlight {
        private final List<BatchEntry> entries;
        private RequestHandle handle;
        private boolean finished;
        private boolean cancelled;

        private BatchFlight(List<BatchEntry> entries) { this.entries = entries; }

        private synchronized boolean isFinished() { return finished; }

        private void install(RequestHandle value) {
            boolean cancelNow;
            synchronized (this) {
                cancelNow = cancelled;
                if (!finished) handle = value;
            }
            if (cancelNow) value.cancel();
        }

        private void cancelIfUnneeded() {
            if (entries.stream().allMatch(entry -> entry.future().isDone())) cancel();
        }

        private void cancel() { finish(true); }
        private boolean complete() { return finish(false); }

        private boolean finish(boolean cancel) {
            RequestHandle current;
            synchronized (this) {
                if (finished) return false;
                finished = true;
                cancelled = cancel;
                current = handle;
                handle = null;
            }
            activeFlights.remove(this);
            if (cancel && current != null) current.cancel();
            return true;
        }
    }

    public BatchDispatcher(PipelineConfig config, TranslationService sharedService) {
        this(config, sharedService, command -> Minecraft.getInstance().execute(command),
                ModConfig::beginTranslationActivity, ModConfig::endTranslationActivity);
    }

    /** In-place or automatic translations do not need batch progress messages in chat. */
    static BatchDispatcher quiet(PipelineConfig config, TranslationService service) {
        return new BatchDispatcher(config, service, command -> Minecraft.getInstance().execute(command),
                BatchProgress.QUIET, ModConfig::beginTranslationActivity, ModConfig::endTranslationActivity);
    }

    /** Only the two continuously rendered label sources use an adaptive batching window. */
    static BatchDispatcher labels(PipelineConfig config, TranslationService service,
                                  TranslationSource source,
                                  java.util.function.BooleanSupplier enabled) {
        return new BatchDispatcher(config, service, command -> Minecraft.getInstance().execute(command),
                BatchProgress.QUIET, ModConfig::beginTranslationActivity, ModConfig::endTranslationActivity,
                new LabelBatchWindow(config.windowMs(), source, enabled));
    }

    /** Injects the client-thread boundary and translation-activity lifecycle hooks. */
    public BatchDispatcher(PipelineConfig config, TranslationService sharedService,
            Executor clientExecutor, Runnable beginActivity, Runnable endActivity) {
        this(config, sharedService, clientExecutor, clientExecutor::execute, beginActivity, endActivity);
    }

    BatchDispatcher(PipelineConfig config, TranslationService sharedService,
            Executor clientExecutor, Consumer<Runnable> progressDispatcher,
            Runnable beginActivity, Runnable endActivity) {
        this(config, sharedService, clientExecutor, progressDispatcher, beginActivity, endActivity, null);
    }

    BatchDispatcher(PipelineConfig config, TranslationService sharedService,
                            Executor clientExecutor, Consumer<Runnable> progressDispatcher,
                            Runnable beginActivity, Runnable endActivity, LabelBatchWindow labelWindow) {
        this.labelWindow = labelWindow;
        this.config = config;
        this.translationService = sharedService;
        this.source = RequestUsage.Source.pipeline(config.displayIdPrefix());
        this.clientExecutor = Objects.requireNonNull(clientExecutor, "clientExecutor");
        this.beginActivity = Objects.requireNonNull(beginActivity, "beginActivity");
        this.endActivity = Objects.requireNonNull(endActivity, "endActivity");
        this.windowScheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, config.threadName());
            t.setDaemon(true);
            return t;
        });
        this.progress = new BatchProgress(config.displayIdPrefix() + "_BATCH", windowScheduler,
                progressDispatcher, pendingRequests::size, this::queuedCount);
    }

    private int queuedCount() {
        synchronized (batchQueue) {
            return (int) batchQueue.stream().filter(entry -> !entry.future().isDone()).count();
        }
    }

    // ===============================================================
    // 公开 API
    // ===============================================================

    boolean backgroundPaused() { return translationService.backgroundPaused(source); }

    /** 捕获当前管线配置，供需要跨多个 submit 复用同一快照的调用方使用。 */
    public TranslationRequestContext captureContext() {
        return config.captureContext();
    }

    /**
     * 提交文本进行翻译。如果相同文本已在本管线队列中等待，则返回已存在的 Future（管线内去重）。
     */
    public CompletableFuture<String> submit(String text) {
        return submit(text, null, null);
    }

    /**
     * 提交文本 + 处理信息（原文 / 词典过滤后）。
     * 这些字段会随抓包记录保存；Web Debug 只控制是否在页面展示以及是否输出详细日志。
     */
    public CompletableFuture<String> submit(String text, String debugOrig, String debugGlossed) {
        return submitWithFormat(text, "SN", debugOrig, debugGlossed);
    }

    /**
     * 提交一条已编码的翻译模板，并显式携带它使用的协议。
     *
     * <p>不能通过扫描 payload 猜协议：HYBRID 在某些文本上可能完全不生成
     * {@code [[...]]} token，但它仍然是 TSP 管线。抓包记录必须使用编码阶段
     * 已确定的 format。</p>
     */
    public CompletableFuture<String> submitWithFormat(
            String text, String processingFormat,
            String debugOrig, String debugGlossed) {
        return submitWithContext(
                text, processingFormat, debugOrig, debugGlossed, config.captureContext());
    }

    /**
     * 提交一条使用调用方已保存的请求上下文的模板。
     *
     * <p>物品管线会在一次 tooltip 翻译开始时捕获上下文，然后所有段落和行
     * 都复用这份快照，避免批处理窗口内配置热更新造成协议、prompt 或连接参数串台。</p>
     */
    public CompletableFuture<String> submitWithContext(
            String text, String processingFormat,
            String debugOrig, String debugGlossed,
            TranslationRequestContext context) {
        return submit(text, processingFormat, debugOrig, debugGlossed, context, FailurePolicy.ORIGINAL);
    }

    /** Returns null on failure or fallback, and the model's text on success. */
    public CompletableFuture<String> submitForTranslation(
            String text, String processingFormat, String original, TranslationRequestContext context) {
        return submit(text, processingFormat, original, null, context, FailurePolicy.TRANSLATION_ONLY);
    }

    public CompletableFuture<String> submitForTranslation(String text, String format,
            String original, TranslationRequestContext context, java.util.function.BooleanSupplier needed) {
        return submit(text, format, original, null, context, FailurePolicy.TRANSLATION_ONLY, needed);
    }

    CompletableFuture<String> submitForTranslation(String text, String format, String original,
            TranslationRequestContext context, RequestPriority priority) {
        return submit(text, format, original, null, context, FailurePolicy.TRANSLATION_ONLY, () -> true, priority);
    }

    CompletableFuture<String> submitForItem(String text, String format, String original, String glossed,
            TranslationRequestContext context, boolean manual) {
        return submit(text, format, original, glossed, context, FailurePolicy.REPORT_ERROR, () -> true,
                manual ? RequestPriority.MANUAL : config.priority());
    }

    CompletableFuture<String> submitForChat(String line, TranslationRequestContext context) {
        return submit(line, "SN", line, null, context, FailurePolicy.REPORT_ERROR);
    }

    /** Preserve a provider error for local feedback, but never pass a missing result off as a translation. */
    public CompletableFuture<String> submitForItem(String text, String processingFormat,
            String original, String glossed, TranslationRequestContext context) {
        return submit(text, processingFormat, original, glossed, context, FailurePolicy.REPORT_ERROR);
    }

    private CompletableFuture<String> submit(String text, String processingFormat,
            String debugOrig, String debugGlossed, TranslationRequestContext context, FailurePolicy policy) {
        return submit(text, processingFormat, debugOrig, debugGlossed, context, policy, () -> true);
    }

    private CompletableFuture<String> submit(String text, String processingFormat, String debugOrig, String debugGlossed,
            TranslationRequestContext context, FailurePolicy policy, java.util.function.BooleanSupplier needed) {
        return submit(text, processingFormat, debugOrig, debugGlossed, context, policy, needed, config.priority());
    }

    private CompletableFuture<String> submit(String text, String processingFormat, String debugOrig, String debugGlossed,
            TranslationRequestContext context, FailurePolicy policy, java.util.function.BooleanSupplier needed,
            RequestPriority priority) {
        if (text == null || text.isBlank()) {
            return CompletableFuture.completedFuture(policy == FailurePolicy.ORIGINAL ? text : null);
        }

        Objects.requireNonNull(context, "context");
        String normalizedFormat = normalizeProcessingFormat(processingFormat);
        BatchKey key = new BatchKey(text, normalizedFormat, context, policy);
        BatchEntry existing;
        CompletableFuture<String> future = new CompletableFuture<>();
        synchronized (lifecycleLock) {
            if (shutdown) return CompletableFuture.completedFuture(policy == FailurePolicy.ORIGINAL ? text : null);
            existing = pendingRequests.get(key);
            if (existing != null) {
                ActivityLease activity = existing.activity();
                activity.priority = RequestPriority.higher(activity.priority, priority);
            } else {
                ActivityLease activity = new ActivityLease(endActivity, activeActivities, needed, priority);
                beginActivity.run();
                activeActivities.add(activity);
                BatchEntry entry = new BatchEntry(0, text, future, debugOrig, debugGlossed,
                        context, normalizedFormat, policy, activity);
                pendingRequests.put(key, entry);
                outstandingEntries.add(entry);
                future.whenComplete((result, ex) -> {
                    pendingRequests.remove(key, entry);
                    outstandingEntries.remove(entry);
                    activity.finish();
                    if (future.isCancelled()) progress.changed();
                });
                synchronized (batchQueue) { batchQueue.add(entry); }
            }
        }
        if (existing != null) {
            translationService.refreshPriority();
            return existing.future();
        }

        if (labelWindow == null) progress.preparing();
        scheduleWindow();

        return future;
    }

    // ===============================================================
    // 窗口定时器
    // ===============================================================

    private void scheduleWindow() {
        synchronized (lifecycleLock) {
            if (shutdown || batchQueue.isEmpty()) return;
            long now = System.nanoTime();
            if (labelWindow != null) labelWindow.enqueue(now);
            if (windowFuture != null) return;
            long delay = labelWindow != null ? labelWindow.remaining(now)
                    : TimeUnit.MILLISECONDS.toNanos(config.windowMs());
            scheduleFlush(++windowGeneration, delay);
        }
    }

    private void scheduleFlush(long generation, long nanos) {
        try {
            windowFuture = windowScheduler.schedule(() -> flush(generation), nanos, TimeUnit.NANOSECONDS);
        } catch (RejectedExecutionException ignored) {
            // Shutdown already completes the registered entries.
        }
    }

    // ===============================================================
    // 刷出
    // ===============================================================

    private void flush(long scheduledGeneration) {
        List<BatchEntry> queued;
        long batchEpoch;
        synchronized (lifecycleLock) {
            if (shutdown || (scheduledGeneration != 0
                    && (windowFuture == null || scheduledGeneration != windowGeneration))) {
                return;
            }
            if (scheduledGeneration == 0 && windowFuture != null) windowFuture.cancel(false);
            if (labelWindow != null && scheduledGeneration != 0) {
                long delay = labelWindow.remaining(System.nanoTime());
                if (delay > 0) {
                    scheduleFlush(scheduledGeneration, delay);
                    return;
                }
            }
            // Release the window as part of draining its queue, before a new submission can arrive.
            windowFuture = null;
            batchEpoch = sessionEpoch.get();
            synchronized (batchQueue) {
                if (batchQueue.isEmpty()) return;
                queued = new ArrayList<>(batchQueue);
                batchQueue.clear();
                if (labelWindow != null) labelWindow.dispatched(System.nanoTime());
            }
        }

        queued.removeIf(entry -> entry.future().isDone());

        if (queued.isEmpty()) return;

        progress.changed();

        /*
         * 一个窗口内可能正好跨过配置修改。不同上下文不能共用一个 AI
         * 字典请求，否则同一批会混用旧/新 prompt 或连接参数。
         */
        Map<BatchGroupKey, List<BatchEntry>> batches = new LinkedHashMap<>();
        for (BatchEntry entry : queued) {
            BatchGroupKey groupKey = new BatchGroupKey(
                    entry.context(), entry.processingFormat());
            batches.computeIfAbsent(groupKey, ignored -> new ArrayList<>()).add(entry);
        }
        for (List<BatchEntry> batch : batches.values()) {
            for (List<BatchEntry> chunk : BatchChunker.split(
                    batch, entry -> entry.text().length(),
                    MAX_BATCH_ENTRIES, MAX_BATCH_CHARS)) {
                flushBatch(reindexBatch(chunk), batchSeq.incrementAndGet(), batchEpoch, 0);
            }
        }
    }

    /** 分组后重新使用本组连续索引，避免原队列索引造成字典响应误判。 */
    private static List<BatchEntry> reindexBatch(List<BatchEntry> batch) {
        List<BatchEntry> reindexed = new ArrayList<>(batch.size());
        for (int i = 0; i < batch.size(); i++) {
            BatchEntry entry = batch.get(i);
            reindexed.add(new BatchEntry(i, entry.text(), entry.future(),
                    entry.debugOrig(), entry.debugGlossed(), entry.context(),
                    entry.processingFormat(), entry.failurePolicy(), entry.activity()));
        }
        return reindexed;
    }

    private BatchFlight registerFlight(List<BatchEntry> batch, long batchEpoch) {
        BatchFlight flight = new BatchFlight(batch);
        boolean invalid;
        synchronized (lifecycleLock) {
            invalid = shutdown || sessionEpoch.get() != batchEpoch;
            if (!invalid) activeFlights.add(flight);
        }
        if (invalid) {
            completeOriginal(batch);
            return null;
        }
        for (BatchEntry entry : batch) {
            entry.future().whenComplete((result, error) -> flight.cancelIfUnneeded());
        }
        return flight;
    }

    /** Avoid building the initial dictionary for labels that disappeared during collection. */
    private List<BatchEntry> currentLabels(List<BatchEntry> queued) {
        if (labelWindow == null) return queued;
        List<BatchEntry> keep = new ArrayList<>(queued.size());
        for (BatchEntry entry : queued) {
            if (entry.future().isDone()) continue;
            if (entry.activity().needed()) keep.add(entry);
            else expire(entry);
        }
        return keep.size() == queued.size() ? queued : reindexBatch(keep);
    }

    private void expire(BatchEntry entry) {
        if (!entry.future().isDone() && entry.future().cancel(false)) {
            CacheDiagnostics.get().recordSkipped(source, 1, false);
        }
    }

    private void flushBatch(List<BatchEntry> inputBatch, int seq, long batchEpoch, int missingRetries) {
        final List<BatchEntry> queued = reindexBatch(inputBatch.stream()
                .filter(entry -> !entry.future().isDone()).toList());
        if (queued.isEmpty()) return;
        BatchFlight flight = registerFlight(queued, batchEpoch);
        if (flight == null) return;
        final TranslationRequestContext requestContext = queued.get(0).context();

        try {
            windowScheduler.execute(() -> {
                if (flight.isFinished()) return;
                if (shutdown || sessionEpoch.get() != batchEpoch
                        || (labelWindow != null && !labelWindow.enabled())) {
                    flight.cancel();
                    completeOriginal(queued);
                    progress.changed();
                    return;
                }
                final List<BatchEntry> batch = currentLabels(queued);
                try {
                    if (batch.isEmpty() || flight.isFinished()) {
                        flight.cancel();
                        progress.changed();
                        return;
                    }
                    BatchPayload wire = BatchPayload.encode(batch.stream().map(BatchEntry::text).toList(), requestContext,
                            labelWindow == null || missingRetries != 0 ? null : labelWindow.source());
                    final String payload = wire.json();
                    final String systemPrompt = wire.prompt();
                    final String userPrompt   = requestContext.optionalUserPrompt();
                    if (requestContext.debugMode()) {
                        ConsoleBroadcaster.broadcast("DEBUG",
                                "Batch #" + seq + " request detail: systemPrompt=" + preview(systemPrompt)
                                        + ", userPrompt=" + preview(userPrompt)
                                        + ", payload=" + preview(payload));
                    }
                    java.util.function.BooleanSupplier live = () -> !shutdown && !flight.isFinished()
                            && sessionEpoch.get() == batchEpoch
                            && (labelWindow == null || labelWindow.enabled())
                            && batch.stream().anyMatch(e -> !e.future().isDone() && e.activity().needed());
                    if (!live.getAsBoolean()) {
                        completeOriginal(batch);
                        progress.changed();
                        flight.cancel();
                        return;
                    }
                    RequestRows rows = labelWindow == null ? null : new RequestRows(batch.size(),
                            i -> !batch.get(i).future().isDone() && batch.get(i).activity().needed(),
                            i -> expire(batch.get(i)));
                    var policy = new TranslationService.RequestPolicy(live, retry -> {
                        if (rows != null) labelWindow.recordSend(rows.size(), retry > 0 || missingRetries > 0);
                    }, detectFormat(batch), buildDebugLines(batch), rows, () -> {
                        RequestPriority priority = RequestPriority.BACKGROUND;
                        for (var entry : batch) {
                            if (!entry.future().isDone()) priority = RequestPriority.higher(priority, entry.activity().priority);
                        }
                        return priority;
                    }, new RequestUsage(source, batch.size(), missingRetries > 0));
                    final long startTime = System.nanoTime();
                    flight.install(translationService.requestTracked(
                            requestContext.toRequest(payload, "BATCH_" + seq, "批_" + seq, systemPrompt), policy,
                            response -> {
                                String rawResult = response.translatedText();
                                String rawBody = response.rawResponseBody();
                                if (response.isRetryNotice()) return;
                                if (!flight.complete()) return;
                                if (response.status() == TranslationResult.Status.BUDGET_PAUSED
                                        || response.status() == TranslationResult.Status.CANCELLED) {
                                    for (var entry : batch) entry.future().cancel(false);
                                    progress.changed();
                                    return;
                                }
                                long duration = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startTime);
                                LOGGER.info("Batch #{} response received: translatedChars={}, rawChars={}",
                                        seq, rawResult == null ? 0 : rawResult.length(),
                                        rawBody == null ? 0 : rawBody.length());
                                if (requestContext.debugMode()) {
                                    String detail = "Batch #" + seq + " response detail: translatedText="
                                            + preview(rawResult) + ", rawResponseBody=" + preview(rawBody);
                                    LOGGER.info(detail);
                                    ConsoleBroadcaster.broadcast("DEBUG", detail);
                                }
                                if (response.isError()) {
                                    ConsoleBroadcaster.broadcast("ERROR",
                                            "AI batch #" + seq + " FAILED after " + duration + "ms — " + rawResult);
                                } else {
                                    ConsoleBroadcaster.broadcast("INFO",
                                            "AI batch #" + seq + " completed in " + duration + "ms");
                                }
                                var retained = rows == null ? batch : rows.select(batch);
                                var selectedPlan = wire.selectedLabels(rows);
                                handleBatchResponse(response, retained == batch ? batch : reindexBatch(retained),
                                        seq, batchEpoch, missingRetries, selectedPlan);
                            }));
                } catch (RuntimeException e) {
                    LOGGER.warn("Batch #{} request failed before dispatch", seq, e);
                    if (flight.complete()) {
                        handleBatchResponse(new TranslationResult(null, "§cRequest dispatch failed", null, null,
                                TranslationResult.Status.FAILED, -1), batch, seq, batchEpoch, missingRetries, null);
                    }
                }
            });
        } catch (RejectedExecutionException e) {
            flight.cancel();
            completeOriginal(queued);
            progress.changed();
        }
    }

    private void handleBatchResponse(
            TranslationResult response, List<BatchEntry> batch, int seq, long batchEpoch, int missingRetries,
            LabelWirePlan plan) {
        if (shutdown) return;
        try {
            clientExecutor.execute(() -> {
            if (shutdown) return;
            try {
                // session-epoch 守卫：会话失效（关 GUI/切会话）后丢弃旧回调，complete 原文不写缓存
                if (sessionEpoch.get() != batchEpoch) {
                    ConsoleBroadcaster.broadcast("WARN",
                            "Batch #" + seq + " discarded — session invalidated (epoch mismatch)");
                    completeOriginal(batch);
                    return;
                }

                String rawResult = response.translatedText();
                if (response.isError()) {
                    for (BatchEntry entry : batch) {
                        completeFailure(entry, response);
                    }
                    return;
                }

                Map<Integer, String> parsed = BatchPayload.decode(rawResult, batch.size(), plan);
                LOGGER.info("Batch #{} parsed response: expected={}, keys={}",
                        seq, batch.size(), parsed.keySet());
                if (batch.get(0).context().debugMode()) {
                    String detail = "Batch #" + seq + " parsed response detail: preview="
                            + previewMap(parsed);
                    LOGGER.info(detail);
                    ConsoleBroadcaster.broadcast("DEBUG", detail);
                }

                List<BatchEntry> missing = new ArrayList<>();
                for (BatchEntry entry : batch) {
                    if (entry.future().isDone()) continue;
                    String translated = parsed.get(entry.index());
                    if (translated != null && !translated.isBlank()) {
                        // Never cache a bare name or a reply that introduced its own formatting.
                        String restored = BatchPayload.restore(plan, entry.index(), translated);
                        completeEntry(entry, restored);
                    } else {
                        missing.add(entry);
                    }
                }
                if (!missing.isEmpty()) {
                    LOGGER.warn("Batch #{} missing response entries: {}",
                            seq, missing.stream().map(BatchEntry::index).toList());
                    if (missingRetries < MAX_MISSING_RETRIES) {
                        List<List<BatchEntry>> retries = BatchChunker.split(
                                missing, entry -> entry.text().length(),
                                RETRY_BATCH_ENTRIES, RETRY_BATCH_CHARS);
                        ConsoleBroadcaster.broadcast("WARN",
                                "Batch #" + seq + " missing " + missing.size()
                                        + " entries — retrying as " + retries.size() + " small batches");
                        for (List<BatchEntry> retry : retries) {
                            BatchFlight delay = registerFlight(retry, batchEpoch);
                            if (delay == null) continue;
                            try {
                                ScheduledFuture<?> scheduled = windowScheduler.schedule(() -> {
                                    if (delay.complete()) flushBatch(
                                                reindexBatch(retry), batchSeq.incrementAndGet(),
                                                batchEpoch, missingRetries + 1);
                                    },
                                        1, TimeUnit.SECONDS);
                                delay.install(() -> scheduled.cancel(false));
                            } catch (RejectedExecutionException e) {
                                delay.cancel();
                                completeOriginal(retry);
                                progress.changed();
                            }
                        }
                    } else {
                        ConsoleBroadcaster.broadcast("WARN",
                                "Batch #" + seq + " still missing " + missing.size()
                                        + " entries after small-batch retry; keeping original text");
                        completeOriginal(missing);
                    }
                }

            } catch (Exception e) {
                String errorMsg = "§c" + I18nHelper.translate("translex.error.parse.json");
                for (BatchEntry entry : batch) {
                    completeFailure(entry, new TranslationResult(null, errorMsg, null, null,
                            TranslationResult.Status.FAILED, -1));
                }
            } finally {
                progress.changed();
            }
            });
        } catch (RejectedExecutionException e) {
            completeOriginal(batch);
            progress.changed();
        }
    }

    // ===============================================================
    // Diagnostic previews
    // ===============================================================

    private static String previewMap(Map<Integer, String> values) {
        StringBuilder result = new StringBuilder("{");
        int count = 0;
        for (Map.Entry<Integer, String> entry : values.entrySet()) {
            if (count++ > 0) result.append(", ");
            result.append(entry.getKey()).append('=').append(preview(entry.getValue()));
            if (count >= 6 && values.size() > count) {
                result.append(", ...");
                break;
            }
        }
        return result.append('}').toString();
    }

    private static String preview(String value) {
        if (value == null) return "<null>";
        String compact = value.replace('\n', ' ').replace('\r', ' ');
        return compact.length() <= 240 ? compact : compact.substring(0, 240) + "...";
    }

    /**
     * 构建 per-line 处理信息（原文 / 词典过滤后 / encoded template），用于抓包页面对照。
     * 无论 Web Debug 是否开启都保存；字段为空时仍至少保留编码模板。
     */
    private static String buildDebugLines(List<BatchEntry> batch) {
        JsonArray arr = new JsonArray();
        for (BatchEntry e : batch) {
            JsonObject o = new JsonObject();
            o.addProperty("idx", e.index());
            o.addProperty("format", e.processingFormat());
            if (e.debugOrig() != null) o.addProperty("orig", e.debugOrig());
            if (e.debugGlossed() != null) o.addProperty("glossed", e.debugGlossed());
            o.addProperty("encoded", e.text());
            arr.add(o);
        }
        return arr.size() > 0 ? arr.toString() : null;
    }

    static String detectFormat(List<BatchEntry> batch) {
        return batch.isEmpty() ? "SN" : batch.get(0).processingFormat();
    }

    String normalizeProcessingFormat(String format) {
        return normalizeProcessingFormat(format, translationService);
    }

    public static String normalizeProcessingFormat(String format, TranslationService service) {
        return service.resolveProtocolId(format);
    }

    // ===============================================================
    // Completion fallback for entries still missing after a bounded batch retry.
    private void completeOriginal(List<BatchEntry> entries) {
        for (BatchEntry entry : entries) {
            completeEntry(entry, entry.failurePolicy() == FailurePolicy.ORIGINAL ? entry.text() : null);
        }
    }

    private static void completeFailure(BatchEntry entry, TranslationResult response) {
        if (entry.failurePolicy() == FailurePolicy.REPORT_ERROR) {
            entry.future().completeExceptionally(new BatchFailure(response));
            entry.activity().finish();
        } else {
            completeEntry(entry, entry.failurePolicy() == FailurePolicy.TRANSLATION_ONLY ? null : response.translatedText());
        }
    }

    private static void completeEntry(BatchEntry entry, String result) {
        entry.future().complete(result);
        entry.activity().finish();
    }

    public void shutdown() {
        List<BatchFlight> flights;
        List<BatchEntry> entries;
        synchronized (lifecycleLock) {
            if (shutdown) return;
            shutdown = true;
            if (windowFuture != null) windowFuture.cancel(false);
            windowFuture = null;
            flights = List.copyOf(activeFlights);
            entries = List.copyOf(outstandingEntries);
        }
        for (BatchFlight flight : flights) flight.cancel();
        completeOriginal(entries);
        synchronized (batchQueue) {
            for (BatchEntry entry : batchQueue) {
                completeEntry(entry, entry.failurePolicy() == FailurePolicy.ORIGINAL ? entry.text() : null);
            }
            batchQueue.clear();
        }
        pendingRequests.forEach((key, entry) -> entry.future().complete(
                key.failurePolicy() == FailurePolicy.ORIGINAL ? key.text() : null));
        pendingRequests.clear();
        progress.clear();
        for (ActivityLease activity : activeActivities) activity.finish();
        windowScheduler.shutdown();
        try {
            if (!windowScheduler.awaitTermination(1, TimeUnit.SECONDS)) {
                windowScheduler.shutdownNow();
            }
        } catch (InterruptedException ignored) {
            windowScheduler.shutdownNow();
        }
    }
}
