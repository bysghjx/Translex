package top.iencand.translex.client.translate;

import top.iencand.translex.client.translate.TranslationResult.Status;

import com.google.gson.*;
import okhttp3.*;
import java.io.IOException;
import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import javax.net.ssl.SSLHandshakeException;
import java.util.Map;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import top.iencand.translex.client.translate.provider.AiProvider;
import top.iencand.translex.client.translate.provider.AiProviders;
import top.iencand.translex.client.translate.provider.AiRequest;
import top.iencand.translex.client.translate.provider.AiResponse;
import top.iencand.translex.client.util.I18nHelper;
import top.iencand.translex.client.web.ConsoleBroadcaster;

/**
 * AI API 的底层 HTTP 通信客户端。
 * 使用 OkHttp 发送请求，支持超时设置、错误码分类和重试策略。
 *
 * <p>请求体构造、请求头、响应解析全部委托给 {@link AiProvider} 适配器。
 * Provider 和模型参数由上层 {@link TranslationRequest} 显式传入，
 * 本类不再从活动配置隐式读取请求路由。</p>
 */
public class TranslationRequester {
    public record ConnectionTestResult(boolean success, String message) {}

    /** 禁用 HTML 转义的 Gson：避免 &lt;s0&gt; 被序列化为 \\u003cs0\\u003e，浪费 token。 */
    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();
    private static final MediaType JSON = MediaType.get("application/json; charset=utf-8");

    // OkHttp can follow a 503 with Retry-After: 0 even with retryOnConnectionFailure(false).
    // Only our scheduler can check cancellation, enforce the budget and count each billable POST.
    private static RequestBody singleAttemptBody(String content) {
        byte[] bytes = content.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        return new RequestBody() {
            @Override public MediaType contentType() { return JSON; }
            @Override public long contentLength() { return bytes.length; }
            @Override public boolean isOneShot() { return true; }
            @Override public void writeTo(okio.BufferedSink sink) throws IOException { sink.write(bytes); }
        };
    }

    private static final OkHttpClient CLIENT = new OkHttpClient.Builder()
            .retryOnConnectionFailure(false)
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(180, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .build();

    /**
     * 配置页的连接检查不能沿用翻译请求的长读取超时，否则用户会长时间
     * 只看到“正在测试连接”。单独使用短超时客户端，且不影响正式翻译。
     */
    private static final OkHttpClient CONNECTION_TEST_CLIENT = CLIENT.newBuilder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(10, TimeUnit.SECONDS)
            .build();

    private static final int MAX_RETRIES = 3;
    private static final long[] RETRY_BACKOFF_MS = {1000, 2000, 4000};

    private final Executor callbackExecutor;
    private final Call.Factory requestCallFactory;
    private final Call.Factory connectionCallFactory;
    private final Object lifecycleLock = new Object();
    private final Set<Operation> activeOperations = ConcurrentHashMap.newKeySet();
    private volatile boolean closed;

    /** 重试专用调度器：复用单条 daemon 线程，避免每次重试新建一个 Timer 线程。 */
    private final ScheduledExecutorService retryScheduler;
    private final TranslationScheduler scheduler;
    private final BackgroundTokenBudget budget = new BackgroundTokenBudget(System::nanoTime);

    BackgroundTokenBudget budget() { return budget; }

    TranslationScheduler scheduler() { return scheduler; }

    void refreshPriority() { scheduler.pump(); }

    /** Creates a requester that dispatches callbacks on Minecraft's main thread. */
    public TranslationRequester() {
        this(new MinecraftMainThreadExecutor());
    }

    /** Creates a requester with an explicit callback executor, useful for platform adapters and offline tests. */
    public TranslationRequester(Executor callbackExecutor) {
        this(CLIENT, CONNECTION_TEST_CLIENT, newRetryScheduler(), callbackExecutor);
    }

    TranslationRequester(Call.Factory callFactory, ScheduledExecutorService retryScheduler,
                         Executor callbackExecutor) {
        this(callFactory, callFactory, retryScheduler, callbackExecutor);
    }

    private TranslationRequester(Call.Factory requestCallFactory, Call.Factory connectionCallFactory,
                                 ScheduledExecutorService retryScheduler, Executor callbackExecutor) {
        this.requestCallFactory = java.util.Objects.requireNonNull(requestCallFactory, "requestCallFactory");
        this.connectionCallFactory = java.util.Objects.requireNonNull(connectionCallFactory, "connectionCallFactory");
        this.retryScheduler = java.util.Objects.requireNonNull(retryScheduler, "retryScheduler");
        this.callbackExecutor = java.util.Objects.requireNonNull(callbackExecutor, "callbackExecutor");
        this.scheduler = new TranslationScheduler(retryScheduler, System::nanoTime);
    }

    private static ScheduledExecutorService newRetryScheduler() {
        return Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "translex-retry");
            t.setDaemon(true);
            return t;
        });
    }

    public void requestTranslation(
            String apiKey,
            String apiUrl,
            String model,
            String providerId,
            int maxTokens,
            String anthropicVersion,
            String systemPrompt,
            String optionalUserPrompt,
            String userContent,
            String cacheKey,
            String displayIdentifier,
            double temperature,
            boolean structuredOutput,
            boolean debugMode,
            TranslationCallback callback) {
        requestTranslationCancellable(apiKey, apiUrl, model, providerId, maxTokens, anthropicVersion,
                systemPrompt, optionalUserPrompt, userContent, cacheKey, displayIdentifier,
                temperature, structuredOutput, debugMode, callback);
    }

    /** Starts one cancellable logical request, including all of its retry attempts. */
    public RequestHandle requestTranslationCancellable(
            String apiKey,
            String apiUrl,
            String model,
            String providerId,
            int maxTokens,
            String anthropicVersion,
            String systemPrompt,
            String optionalUserPrompt,
            String userContent,
            String cacheKey,
            String displayIdentifier,
            double temperature,
            boolean structuredOutput,
            boolean debugMode,
            TranslationCallback callback) {
        java.util.Objects.requireNonNull(callback, "callback");
        TranslationOperation operation = new TranslationOperation(new TranslationData(
                apiKey, apiUrl, model, providerId, maxTokens, anthropicVersion,
                systemPrompt, optionalUserPrompt, userContent, cacheKey, displayIdentifier,
                temperature, structuredOutput, debugMode, callback));
        if (!register(operation)) {
            operation.finishCancelled();
            return operation::cancel;
        }
        requestTranslationInternal(operation, 0);
        return operation::cancel;
    }

    /**
     * Sends a minimal provider-native request for the configuration screen.
     * Temporary values are passed explicitly so testing never mutates the
     * active configuration or accidentally uses another preset's key.
     */
    public void testConnection(
            String apiKey,
            String apiUrl,
            String model,
            String providerId,
            int maxTokens,
            String anthropicVersion,
            Consumer<ConnectionTestResult> callback) {
        java.util.Objects.requireNonNull(callback, "callback");
        ConnectionOperation operation = new ConnectionOperation(callback);
        if (!register(operation)) {
            operation.finish(new ConnectionTestResult(false,
                    I18nHelper.translate("translex.error.request_cancelled")));
            return;
        }
        if (apiKey == null || apiKey.isBlank() || apiKey.equals("YOUR_API_KEY_HERE")) {
            operation.finish(new ConnectionTestResult(false,
                    I18nHelper.translate("translex.config.connection.api_key_missing")));
            return;
        }
        if (apiUrl == null || apiUrl.isBlank()) {
            operation.finish(new ConnectionTestResult(false,
                    I18nHelper.translate("translex.config.connection.api_url_empty")));
            return;
        }
        if (model == null || model.isBlank()) {
            operation.finish(new ConnectionTestResult(false,
                    I18nHelper.translate("translex.config.connection.model_empty")));
            return;
        }

        try {
            AiProvider provider = AiProviders.get(providerId);
            Request request = connectionRequest(provider, apiKey, apiUrl, model, maxTokens, anthropicVersion);
            Call call = connectionCallFactory.newCall(request);
            if (!operation.installCall(call)) return;
            operation.enqueueCall(call, null, new Callback() {
                @Override
                public void onFailure(Call call, IOException e) {
                    if (!operation.clearCall(call) || operation.isFinished()) return;
                    String message = e.getMessage();
                    if (message == null || message.isBlank()) message = e.getClass().getSimpleName();
                    String finalMessage = message.length() > 120 ? message.substring(0, 120) : message;
                    operation.finish(new ConnectionTestResult(false, I18nHelper.translate(
                            "translex.config.connection.failed", finalMessage)));
                }

                @Override
                public void onResponse(Call call, Response response) {
                    if (!operation.isCurrentCall(call) || operation.isFinished()) {
                        response.close();
                        return;
                    }
                    try (Response closeable = response) {
                        ResponseBody responseBody = closeable.body();
                        String responseText = responseBody == null ? "" : responseBody.string();
                        if (!closeable.isSuccessful()) {
                            operation.finish(new ConnectionTestResult(false, I18nHelper.translate(
                                    "translex.config.connection.http",
                                    closeable.code(), provider.displayName())));
                            return;
                        }
                        AiResponse parsed = provider.parseResponse(responseText);
                        operation.finish(parsed.success()
                                ? new ConnectionTestResult(true, I18nHelper.translate(
                                        "translex.config.connection.success", provider.displayName()))
                                : new ConnectionTestResult(false,
                                        I18nHelper.translate("translex.config.connection.unreadable")));
                    } catch (Exception e) {
                        operation.finish(new ConnectionTestResult(false,
                                I18nHelper.translate("translex.config.connection.unreadable")));
                    } finally {
                        operation.clearCall(call);
                    }
                }
            });
        } catch (Exception e) {
            String message = e.getMessage();
            if (message == null || message.isBlank()) message = e.getClass().getSimpleName();
            String finalMessage = message.length() > 120 ? message.substring(0, 120) : message;
            operation.finish(new ConnectionTestResult(false, I18nHelper.translate(
                    "translex.config.connection.failed", finalMessage)));
        }
    }

    /** Both settings screens run the same single-attempt probe outside translation accounting. */
    public static Request connectionRequest(AiProvider provider, String apiKey, String apiUrl, String model,
                                            int maxTokens, String anthropicVersion) {
        var probe = new AiRequest(apiKey, apiUrl, model, "Reply with OK only.", "", "OK",
                Math.max(1, maxTokens), anthropicVersion);
        return provider.buildRequest(probe, singleAttemptBody(provider.buildRequestBody(probe)));
    }

    private void requestTranslationInternal(TranslationOperation operation, int retryCount) {
        if (operation.isFinished()) return;
        TranslationData data = operation.data;
        if (!top.iencand.translex.client.config.LocalSecretStore.isConfigured(data.apiKey)) {
            sendAttempt(operation, retryCount);
            return;
        }
        var endpoint = new TranslationScheduler.Endpoint(data.providerId, data.apiUrl, data.apiKey);
        var ticket = scheduler.new Ticket(endpoint, data.callback::priority, data.callback::isStillNeeded,
                () -> sendAttempt(operation, retryCount), operation::finishCancelled,
                () -> operation.finish("§c" + I18nHelper.translate("translex.error.queue_full"),
                        null, Status.BUSY, -1));
        operation.submit(ticket);
    }

    private void sendAttempt(TranslationOperation operation, int retryCount) {
        if (operation.isFinished()) return;
        TranslationData data = operation.data;
        long waited = operation.queueNanos();
        String payload;
        try {
            payload = data.callback.preparePayload(data.userContent);
        } catch (RuntimeException error) {
            operation.finishError("translex.error.request_start");
            return;
        }
        if (payload == null || operation.isFinished()) {
            operation.finishCancelled();
            return;
        }
        if (data.debugMode && !top.iencand.translex.client.config.LocalSecretStore.isConfigured(data.apiKey)) {
            String mockResult = buildDebugMockResponse(payload);
            ConsoleBroadcaster.broadcast("DEBUG",
                    "Debug mock translation — " + data.cacheKey + " (" + data.displayIdentifier + ")");
            operation.finish(mockResult, mockResult, Status.PREVIEW, -1);
            return;
        }
        if (!top.iencand.translex.client.config.LocalSecretStore.isConfigured(data.apiKey)) {
            operation.finish("§c" + I18nHelper.translate("translex.error.api_key_missing"), null, Status.MISSING_KEY, -1);
            return;
        }

        try {
            AiProvider provider = AiProviders.get(data.providerId);
            AiRequest aiReq = new AiRequest(data.apiKey, data.apiUrl, data.model, data.systemPrompt,
                    data.optionalUserPrompt, payload, data.maxTokens, data.anthropicVersion,
                    data.temperature, data.structuredOutput);
            String requestBody = provider.buildRequestBody(aiReq);
            RequestBody body = singleAttemptBody(requestBody);
            Request request = provider.buildRequest(aiReq, body);
            boolean outgoing = "SAY".equals(data.cacheKey);
            TranslationAttempt attempt = new TranslationAttempt(aiReq, requestBody, outgoing, data.callback, waited);
            Call call = requestCallFactory.newCall(request);
            if (!operation.installCall(call)) return;
            var usage = data.callback.usage();
            var reservation = budget.reserve(usage.source(), data.callback.priority(), attempt.estimatedInput());
            if (reservation == null) {
                top.iencand.translex.client.web.CacheDiagnostics.get().recordSkipped(usage.source(), usage.rows(), true);
                operation.finish(null, null, Status.BUDGET_PAUSED, -1);
                return;
            }
            var listener = new Callback() {
                @Override
                public void onFailure(Call call, IOException e) {
                    if (!operation.clearCall(call) || operation.isFinished()) return;
                    operation.releaseSlot(-1);
                    attempt.complete("[network error] " + e.getClass().getSimpleName(), null);
                    // A read timeout may follow a fully processed, billable request.
                    boolean retryable = e instanceof ConnectException;
                    if (retryable && retryCount < MAX_RETRIES) {
                        long delay = RETRY_BACKOFF_MS[retryCount];
                        ConsoleBroadcaster.broadcast("WARN",
                                "Request failed (" + e.getClass().getSimpleName() + "), retry "
                                        + (retryCount + 1) + "/" + MAX_RETRIES + " in " + delay + "ms");
                        operation.progress(() -> operation.data.callback.onResult(new TranslationResult(
                                data.cacheKey, "§e" + I18nHelper.translate("translex.info.retrying"),
                                data.displayIdentifier, null, Status.RETRYING, delay)));
                        scheduleRetry(operation, delay, retryCount + 1);
                        return;
                    }

                    String detail;
                    if (e instanceof UnknownHostException) {
                        detail = I18nHelper.translate("translex.error.io.dns");
                    } else if (e instanceof ConnectException) {
                        detail = I18nHelper.translate("translex.error.io.connect");
                    } else if (e instanceof SocketTimeoutException) {
                        detail = I18nHelper.translate("translex.error.io.timeout");
                    } else if (e instanceof SSLHandshakeException) {
                        detail = I18nHelper.translate("translex.error.io.ssl");
                    } else {
                        detail = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
                    }
                    String errorMsg = "§c" + I18nHelper.translate("translex.error.network.io", detail);
                    ConsoleBroadcaster.broadcast("ERROR", "Network error — " + detail);
                    operation.finish(errorMsg, "[network error] " + detail, retryable ? Status.CONNECTION_FAILED
                            : e instanceof SocketTimeoutException ? Status.TIMEOUT : Status.FAILED, -1);
                }

                @Override
                public void onResponse(Call call, Response response) {
                    if (!operation.isCurrentCall(call) || operation.isFinished()) {
                        response.close();
                        return;
                    }
                    String resultMessage = "§c" + I18nHelper.translate("translex.error.api.processing");
                    String rawBody = "";
                    Status status = Status.FAILED;
                    long cooldown = -1;
                    long retryDelay = -1;
                    AiResponse reply = null;
                    try (Response closeable = response) {
                        ResponseBody responseBody = closeable.body();
                        String bodyString = responseBody == null ? "" : responseBody.string();
                        rawBody = bodyString;
                        int httpCode = closeable.code();
                        status = switch (httpCode) {
                            case 401 -> Status.INVALID_KEY;
                            case 408, 504 -> Status.TIMEOUT;
                            case 429 -> Status.RATE_LIMITED;
                            case 503 -> Status.UNAVAILABLE;
                            default -> Status.FAILED;
                        };
                        long delay = parseRetryAfter(closeable, RETRY_BACKOFF_MS[Math.min(retryCount, MAX_RETRIES - 1)]);
                        if (httpCode == 429) cooldown = delay;
                        if ((httpCode == 429 || httpCode == 503) && retryCount < MAX_RETRIES
                                && delay >= 0 && delay <= 30_000) {
                            ConsoleBroadcaster.broadcast("WARN",
                                    "HTTP " + httpCode + ", retry " + (retryCount + 1) + "/"
                                            + MAX_RETRIES + " in " + delay + "ms");
                            retryDelay = delay;
                        } else if (closeable.isSuccessful() && !bodyString.isEmpty()) {
                            AiResponse parsed = provider.parseResponse(bodyString);
                            reply = parsed;
                            if (operation.isFinished()) return;
                            if (parsed.success()) {
                                status = Status.SUCCESS;
                                resultMessage = parsed.content();
                                if (!outgoing && isUntranslated(payload, parsed.content())) {
                                    String snippet = parsed.content().length() > 120
                                            ? parsed.content().substring(0, 120) + "…" : parsed.content();
                                    ConsoleBroadcaster.broadcast("WARN",
                                            "模型原样返回，可能未翻译 — " + data.displayIdentifier
                                                    + " | content=" + snippet);
                                }
                            } else {
                                String snippet = outgoing ? "[outgoing chat]" : bodyString.substring(0, Math.min(bodyString.length(), 800));
                                ConsoleBroadcaster.broadcast("ERROR",
                                        "Empty/unparseable content from provider '" + provider.id()
                                                + "' (HTTP " + closeable.code() + "). Raw body: " + snippet);
                                resultMessage = "§c" + I18nHelper.translate("translex.error.api.empty_content");
                            }
                        } else {
                            String snippet = outgoing ? "[outgoing chat]" : bodyString.substring(0, Math.min(bodyString.length(), 800));
                            ConsoleBroadcaster.broadcast("ERROR",
                                    "HTTP " + closeable.code() + " from provider '" + provider.id()
                                            + "'. Raw body: " + snippet);
                            resultMessage = "§c" + I18nHelper.translate(
                                    "translex.error.network.http", getHttpErrorDetail(closeable.code()));
                        }
                    } catch (Exception e) {
                        status = Status.FAILED;
                        resultMessage = "§c" + I18nHelper.translate("translex.error.api.json_syntax");
                    } finally {
                        if (operation.clearCall(call)) operation.releaseSlot(cooldown);
                    }
                    attempt.complete(rawBody, reply);
                    if (retryDelay >= 0) scheduleRetry(operation, retryDelay, retryCount + 1);
                    else operation.finish(resultMessage, rawBody, status, -1);
                }
            };
            boolean enqueued = false;
            try {
                enqueued = operation.enqueueCall(call, () -> attempt.sent(retryCount), listener);
            } finally {
                if (!enqueued) budget.refund(reservation);
            }
        } catch (Exception e) {
            operation.finishError("translex.error.request_start");
        }
    }

    private void scheduleRetry(TranslationOperation operation, long delayMs, int retryCount) {
        RetryTicket ticket = operation.reserveRetry();
        if (ticket == null) return;
        try {
            ScheduledFuture<?> future = retryScheduler.schedule(() -> {
                if (operation.consumeRetry(ticket)) requestTranslationInternal(operation, retryCount);
            }, delayMs, TimeUnit.MILLISECONDS);
            operation.attachRetry(ticket, future);
        } catch (RuntimeException exception) {
            operation.finishError("translex.error.request_start");
        }
    }

    private boolean register(Operation operation) {
        synchronized (lifecycleLock) {
            if (closed) return false;
            activeOperations.add(operation);
            return true;
        }
    }

    /** Only the client-wide stop hook owns the transport shared by all requesters. */
    public static void shutdownTransport() {
        CLIENT.dispatcher().cancelAll();
        CLIENT.dispatcher().executorService().shutdown();
        CLIENT.connectionPool().evictAll();
    }

    /** Cancels only this requester’s calls; the shared OkHttp clients remain alive. */
    public void shutdown() {
        List<Operation> snapshot;
        synchronized (lifecycleLock) {
            if (closed) return;
            closed = true;
            snapshot = List.copyOf(activeOperations);
        }
        scheduler.close();
        for (Operation operation : snapshot) operation.finishCancelled();
        retryScheduler.shutdownNow();
    }

    private abstract class Operation {
        private final Object eventLock = new Object();
        private final ArrayDeque<Runnable> events = new ArrayDeque<>();
        private boolean finished;
        private boolean drainScheduled;
        private Call activeCall;
        private RetryTicket retryTicket;
        private TranslationScheduler.Ticket slot;

        final void submit(TranslationScheduler.Ticket ticket) {
            synchronized (eventLock) {
                if (finished) return;
                slot = ticket;
            }
            ticket.submit();
        }

        final long queueNanos() {
            synchronized (eventLock) {
                return slot == null ? 0 : System.nanoTime() - slot.queuedAt;
            }
        }

        final void releaseSlot(long cooldown) {
            TranslationScheduler.Ticket ticket;
            synchronized (eventLock) {
                ticket = slot;
                slot = null;
            }
            if (ticket != null) ticket.release(cooldown);
        }

        final boolean isFinished() {
            synchronized (eventLock) { return finished; }
        }

        final boolean installCall(Call call) {
            synchronized (eventLock) {
                if (finished || closed) {
                    call.cancel();
                    return false;
                }
                activeCall = call;
                return true;
            }
        }

        final boolean enqueueCall(Call call, Runnable onEnqueued, Callback callback) {
            synchronized (lifecycleLock) {
                synchronized (eventLock) {
                    if (finished || closed || activeCall != call) {
                        if (activeCall == call) activeCall = null;
                        call.cancel();
                        return false;
                    }
                }
            }
            call.enqueue(callback);
            if (onEnqueued != null) {
                try {
                    onEnqueued.run();
                } catch (RuntimeException diagnosticsFailure) {
                    // The HTTP call has already started. A diagnostic observer cannot fail it or trigger a retry.
                    ConsoleBroadcaster.broadcast("WARN", "Could not record translation send statistics.");
                }
            }
            return true;
        }

        final boolean clearCall(Call call) {
            synchronized (eventLock) {
                if (activeCall != call) return false;
                activeCall = null;
                return true;
            }
        }

        final boolean isCurrentCall(Call call) {
            synchronized (eventLock) {
                return activeCall == call;
            }
        }

        final RetryTicket reserveRetry() {
            synchronized (eventLock) {
                if (finished) return null;
                RetryTicket ticket = new RetryTicket();
                retryTicket = ticket;
                return ticket;
            }
        }

        final boolean consumeRetry(RetryTicket ticket) {
            synchronized (eventLock) {
                if (finished || retryTicket != ticket) return false;
                retryTicket = null;
                return true;
            }
        }

        final void attachRetry(RetryTicket ticket, ScheduledFuture<?> future) {
            boolean cancel;
            synchronized (eventLock) {
                cancel = finished || retryTicket != ticket;
                if (!cancel) ticket.future = future;
            }
            if (cancel) future.cancel(false);
        }

        final void progress(Runnable event) {
            boolean schedule;
            synchronized (eventLock) {
                if (finished) return;
                events.addLast(event);
                schedule = !drainScheduled;
                if (schedule) drainScheduled = true;
            }
            if (schedule) submitDrain(true);
        }

        final boolean cancel() { return finishCancelled(); }

        final boolean finish(Runnable event) {
            boolean schedule;
            synchronized (eventLock) {
                if (finished) return false;
                finished = true;
                events.addLast(event);
                schedule = !drainScheduled;
                if (schedule) drainScheduled = true;
            }
            cleanup();
            synchronized (lifecycleLock) { activeOperations.remove(this); }
            if (schedule) submitDrain(false);
            return true;
        }

        private void submitDrain(boolean progressOnly) {
            try {
                callbackExecutor.execute(this::drainEvents);
            } catch (RuntimeException rejected) {
                boolean wasFinished;
                synchronized (eventLock) {
                    wasFinished = finished;
                    if (!wasFinished) events.clear();
                }
                if (wasFinished) {
                    drainEvents();
                } else if (progressOnly) {
                    finishExecutorRejected();
                    drainEvents();
                }
            }
        }

        private void drainEvents() {
            while (true) {
                Runnable event;
                synchronized (eventLock) {
                    event = events.pollFirst();
                    if (event == null) {
                        drainScheduled = false;
                        return;
                    }
                }
                try {
                    event.run();
                } catch (RuntimeException ignored) {
                    // A broken subscriber must not prevent terminal delivery to other work.
                }
            }
        }

        private void cleanup() {
            Call call;
            RetryTicket ticket;
            synchronized (eventLock) {
                call = activeCall;
                activeCall = null;
                ticket = retryTicket;
                retryTicket = null;
            }
            if (call != null) call.cancel();
            releaseSlot(-1);
            if (ticket != null && ticket.future != null) ticket.future.cancel(false);
        }

        abstract boolean finishCancelled();
        abstract void finishExecutorRejected();
    }

    private final class TranslationOperation extends Operation {
        private final TranslationData data;

        private TranslationOperation(TranslationData data) { this.data = data; }

        private boolean finish(String translated, String raw, Status status, long retryAfterMillis) {
            TranslationResult result = new TranslationResult(data.cacheKey, translated,
                    data.displayIdentifier, raw, status, retryAfterMillis);
            return finish(() -> data.callback.onResult(result));
        }

        private boolean finishError(String key) {
            return finish("§c" + I18nHelper.translate(key), null, Status.FAILED, -1);
        }

        @Override
        boolean finishCancelled() {
            return finish("§c" + I18nHelper.translate("translex.error.request_cancelled"),
                    null, Status.CANCELLED, -1);
        }

        @Override
        void finishExecutorRejected() { finishError("translex.error.request_start"); }
    }

    private final class ConnectionOperation extends Operation {
        private final Consumer<ConnectionTestResult> callback;

        private ConnectionOperation(Consumer<ConnectionTestResult> callback) { this.callback = callback; }

        private boolean finish(ConnectionTestResult result) { return finish(() -> callback.accept(result)); }

        @Override
        boolean finishCancelled() {
            return finish(new ConnectionTestResult(false,
                    I18nHelper.translate("translex.error.request_cancelled")));
        }

        @Override
        void finishExecutorRejected() {
            finish(new ConnectionTestResult(false, I18nHelper.translate("translex.error.request_start")));
        }
    }

    private record TranslationData(
            String apiKey, String apiUrl, String model, String providerId, int maxTokens,
            String anthropicVersion, String systemPrompt, String optionalUserPrompt,
            String userContent, String cacheKey, String displayIdentifier, double temperature,
            boolean structuredOutput, boolean debugMode, TranslationCallback callback) { }

    private static final class RetryTicket {
        private ScheduledFuture<?> future;
    }

    /** Parse Retry-After header (seconds or HTTP-date). Falls back to defaultDelay. */
    private static long parseRetryAfter(Response response, long defaultDelay) {
        String header = response.header("Retry-After");
        if (header == null) return defaultDelay;
        try {
            return TimeUnit.SECONDS.toMillis(Long.parseLong(header.trim()));
        } catch (NumberFormatException ignored) {
            try {
                var when = java.time.ZonedDateTime.parse(header, java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME);
                return Math.max(0L, when.toInstant().toEpochMilli() - System.currentTimeMillis());
            } catch (RuntimeException invalidDate) {
                return defaultDelay;
            }
        }
    }

    /** 获取 HTTP 错误码对应的本地化描述文本 */
    private String getHttpErrorDetail(int code) {
        return switch (code) {
            case 400 -> I18nHelper.translate("translex.error.http.400");
            case 401 -> I18nHelper.translate("translex.error.http.401");
            case 402 -> I18nHelper.translate("translex.error.http.402");
            case 403 -> I18nHelper.translate("translex.error.http.403");
            case 404 -> I18nHelper.translate("translex.error.http.404");
            case 408 -> I18nHelper.translate("translex.error.http.408");
            case 413 -> I18nHelper.translate("translex.error.http.413");
            case 422 -> I18nHelper.translate("translex.error.http.422");
            case 429 -> I18nHelper.translate("translex.error.http.429");
            case 500 -> I18nHelper.translate("translex.error.http.500");
            case 502 -> I18nHelper.translate("translex.error.http.502");
            case 503 -> I18nHelper.translate("translex.error.http.503");
            case 504 -> I18nHelper.translate("translex.error.http.504");
            default -> String.valueOf(code);
        };
    }

    /**
     * 调试模式：将输入 JSON 字典中的每个值加上调试前缀后原样返回，
     * 模拟 AI 翻译的响应格式，无需 API Key 即可测试翻译流程。
     *
     * @param inputJson 原始请求的 JSON 字典字符串，如 {@code {"0":"Hello","1":"World"}}
     * @return 模拟的翻译结果 JSON，如 {@code {"0":"§e[DEBUG]§r Hello","1":"§e[DEBUG]§r World"}}
     */
    private String buildDebugMockResponse(String inputJson) {
        JsonObject result = new JsonObject();
        try {
            JsonObject input = JsonParser.parseString(inputJson).getAsJsonObject();
            for (Map.Entry<String, JsonElement> entry : input.entrySet()) {
                String original = entry.getValue().getAsString();
                result.addProperty(entry.getKey(), top.iencand.translex.client.translate.model.TranslationCacheEntry.PREVIEW_PREFIX + original);
            }
        } catch (Exception e) {
            // If parsing fails, return a simple debug marker
            result.addProperty("0", top.iencand.translex.client.translate.model.TranslationCacheEntry.PREVIEW_PREFIX + inputJson);
        }
        return result.toString();
    }

    /**
     * 检测 AI 是否原样返回了输入（未翻译）。
     * 解析两边 JSON 对象，若所有 value 与原文逐字相同则判定为未翻译；
     * JSON 解析失败时回退到 trim 后的字符串比较。
     * 用于在模型退化（如 flash 模型复制输入）时标记 warning，而非静默当成成功。
     */
    private static boolean isUntranslated(String userContent, String aiContent) {
        if (userContent == null || aiContent == null) return false;
        if (userContent.isBlank() || aiContent.isBlank()) return false;
        // 快速路径：整体完全相同
        if (userContent.trim().equals(aiContent.trim())) return true;
        // JSON 路径：逐 value 比较（容忍键序差异）
        try {
            JsonObject u = JsonParser.parseString(userContent).getAsJsonObject();
            JsonObject a = JsonParser.parseString(aiContent).getAsJsonObject();
            if (!u.keySet().equals(a.keySet())) return false;
            for (String key : u.keySet()) {
                if (!u.get(key).getAsString().equals(a.get(key).getAsString())) {
                    return false; // 任一 value 不同 → 有翻译
                }
            }
            return true; // 所有 value 都相同 → 未翻译
        } catch (Exception e) {
            return false; // 非 JSON 或解析失败，不判定
        }
    }
}
