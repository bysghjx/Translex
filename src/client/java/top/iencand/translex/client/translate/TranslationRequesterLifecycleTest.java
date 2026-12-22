package top.iencand.translex.client.translate;

import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.MediaType;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;
import okio.Buffer;
import okio.BufferedSource;
import okio.Okio;
import okio.Source;
import okio.Timeout;

import java.io.IOException;
import java.net.SocketTimeoutException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.Delayed;
import java.util.concurrent.FutureTask;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.Executor;

/** Offline lifecycle regressions using fake OkHttp calls and a manually advanced retry scheduler. */
public final class TranslationRequesterLifecycleTest {
    private static final MediaType JSON = MediaType.get("application/json");
    private static final String SUCCESS = "{\"choices\":[{\"message\":{\"content\":\"translated\"}}]}";

    public static void main(String[] args) {
        httpRetryHasNoEarlyTerminal();
        outOfOrderUsageStaysWithItsAttempt();
        uncertainTimeoutDoesNotReplay();
        connectRetryAndDuplicateLateCallbacks();
        staleAttemptCannotAffectRetry();
        shutdownCancelsActiveCallAndRetry();
        shutdownDuringBodyReadCancelsCall();
        schedulerAndExecutorRejectionFinish();
        requesterInstancesAreIsolated();
        connectionTestCancelsOnShutdown();
        synchronousCallCallbackRunsOutsideLifecycleLocks();
        System.out.println("TranslationRequesterLifecycleTest passed");
    }

    private static void httpRetryHasNoEarlyTerminal() {
        FakeFactory factory = new FakeFactory();
        ManualScheduler scheduler = new ManualScheduler();
        TranslationRequester requester = new TranslationRequester(factory, scheduler, Runnable::run);
        List<String> results = new ArrayList<>();
        request(requester, (key, text, id, raw) -> results.add(text));
        FakeCall first = factory.calls.getFirst();
        check(first.request().body().isOneShot(), "prevent transparent POST replay outside retry accounting");
        first.respond(429, "rate limited", "0");
        equal(0, results.size(), "retryable HTTP response does not finish the logical request");
        equal(1, scheduler.pendingCount(), "one HTTP retry scheduled");
        scheduler.runNext();
        equal(2, factory.calls.size(), "retry starts one second HTTP call");
        check(factory.calls.getLast().request().body().isOneShot(), "retry remains a single send");
        factory.calls.getLast().respond(200, SUCCESS, null);
        equal(List.of("translated"), results, "only successful retry is terminal");
        requester.shutdown();
    }

    private static void outOfOrderUsageStaysWithItsAttempt() {
        var factory = new FakeFactory();
        var requester = new TranslationRequester(factory, new ManualScheduler(), Runnable::run);
        var metrics = top.iencand.translex.client.web.MetricsCollector.get();
        long sends = metrics.getAiRequests();
        long tokens = metrics.getTotalActualPromptTokens();
        List<String> completed = new ArrayList<>();
        try {
            for (String content : List.of("first-payload", "second-payload")) {
                requester.requestTranslation("key", "https://example.invalid/v1/chat/completions",
                        "model", "openai", 128, "", "system", null, content, content, "test",
                        0.0, false, false, (key, text, id, raw) -> completed.add(key));
            }
            equal(2, factory.calls.size(), "both requests are in flight together");
            for (int index : List.of(1, 0)) {
                int usage = (index + 1) * 111;
                String response = SUCCESS.substring(0, SUCCESS.length() - 1)
                        + ",\"usage\":{\"prompt_tokens\":" + usage + ",\"total_tokens\":" + usage + "}}";
                factory.calls.get(index).respond(200, response, null);
            }
            equal(List.of("second-payload", "first-payload"), completed, "replies finished in reverse order");
            equal(2L, metrics.getAiRequests() - sends, "each transport counted once");
            equal(333L, metrics.getTotalActualPromptTokens() - tokens, "correct total across both replies");
            var traces = metrics.getTraces();
            for (int index : List.of(0, 1)) {
                var trace = traces.get(index);
                check(trace.requestBody.contains(completed.get(1-index)), "trace belongs to its own payload");
                equal((index + 1) * 111L, trace.promptTokens, "usage stays with its own request");
            }
        } finally {
            requester.shutdown();
        }
    }

    private static void uncertainTimeoutDoesNotReplay() {
        FakeFactory factory = new FakeFactory();
        ManualScheduler scheduler = new ManualScheduler();
        TranslationRequester requester = new TranslationRequester(factory, scheduler, Runnable::run);
        List<String> results = new ArrayList<>();
        request(requester, (key, text, id, raw) -> results.add(text));
        factory.calls.getFirst().fail(new SocketTimeoutException("read timeout"));
        equal(1, results.size(), "timeout is terminal");
        check(results.getFirst().startsWith("§c"), "read timeout has no retry notice");
        equal(0, scheduler.pendingCount(), "do not replay an ambiguous submission");
        request(requester, (key, text, id, raw) -> results.add(text));
        factory.calls.getLast().respond(429, "very long wait", "99999999");
        equal(0, scheduler.pendingCount(), "never pin a request in a long retry window");
        requester.shutdown();
    }

    private static void connectRetryAndDuplicateLateCallbacks() {
        FakeFactory factory = new FakeFactory();
        ManualScheduler scheduler = new ManualScheduler();
        TranslationRequester requester = new TranslationRequester(factory, scheduler, Runnable::run);
        List<String> results = new ArrayList<>();
        request(requester, (key, text, id, raw) -> results.add(text));
        FakeCall first = factory.calls.getFirst();
        first.fail(new java.net.ConnectException("connection refused"));
        equal(1, results.size(), "connection failure emits retry progress");
        check(results.getFirst().startsWith("§e"), "connection failure progress retains existing retry notice");
        scheduler.runNext();
        FakeCall second = factory.calls.getLast();
        second.respond(200, SUCCESS, null);
        equal(2, results.size(), "connection failure retry ends with one final result");
        second.respond(503, "late", "0");
        second.fail(new IOException("late duplicate"));
        equal(2, results.size(), "late duplicate callbacks are ignored");
        equal(0, scheduler.pendingCount(), "late callback cannot schedule another retry");
        requester.shutdown();
    }

    private static void staleAttemptCannotAffectRetry() {
        FakeFactory factory = new FakeFactory();
        ManualScheduler scheduler = new ManualScheduler();
        TranslationRequester requester = new TranslationRequester(factory, scheduler, Runnable::run);
        List<String> results = new ArrayList<>();
        request(requester, (key, text, id, raw) -> results.add(text));
        FakeCall first = factory.calls.getFirst();
        first.fail(new java.net.ConnectException("connection refused"));
        scheduler.runNext();
        FakeCall retry = factory.calls.getLast();
        first.respond(503, "late old attempt", "0");
        equal(1, results.size(), "late response from old attempt does not finish current request");
        equal(0, scheduler.pendingCount(), "late old attempt cannot schedule another retry");
        retry.respond(200, SUCCESS, null);
        equal(2, results.size(), "current attempt still owns the terminal result");
        requester.shutdown();
    }

    private static void shutdownCancelsActiveCallAndRetry() {
        FakeFactory activeFactory = new FakeFactory();
        ManualScheduler activeScheduler = new ManualScheduler();
        TranslationRequester activeRequester = new TranslationRequester(activeFactory, activeScheduler, Runnable::run);
        List<String> activeResults = new ArrayList<>();
        request(activeRequester, (key, text, id, raw) -> activeResults.add(text));
        FakeCall activeCall = activeFactory.calls.getFirst();
        activeRequester.shutdown();
        check(activeCall.cancelled, "shutdown cancels in-flight call");
        equal(1, activeResults.size(), "shutdown completes in-flight request once");
        activeCall.respond(200, SUCCESS, null);
        activeCall.fail(new IOException("late"));
        equal(1, activeResults.size(), "callbacks after shutdown are ignored");
        request(activeRequester, (key, text, id, raw) -> activeResults.add(text));
        equal(2, activeResults.size(), "request submitted after shutdown receives an error result");
        equal(1, activeFactory.calls.size(), "closed requester does not start a new call");

        FakeFactory retryFactory = new FakeFactory();
        ManualScheduler retryScheduler = new ManualScheduler();
        TranslationRequester retryRequester = new TranslationRequester(retryFactory, retryScheduler, Runnable::run);
        List<String> retryResults = new ArrayList<>();
        request(retryRequester, (key, text, id, raw) -> retryResults.add(text));
        retryFactory.calls.getFirst().respond(503, "busy", "0");
        Task<?> pending = retryScheduler.firstTask();
        retryRequester.shutdown();
        check(pending.isCancelled(), "shutdown cancels delayed retry");
        retryScheduler.runNext();
        equal(1, retryFactory.calls.size(), "cancelled retry does not start another call");
        equal(1, retryResults.size(), "shutdown during backoff completes once");
    }

    private static void shutdownDuringBodyReadCancelsCall() {
        FakeFactory factory = new FakeFactory();
        ManualScheduler scheduler = new ManualScheduler();
        TranslationRequester requester = new TranslationRequester(factory, scheduler, Runnable::run);
        List<String> results = new ArrayList<>();
        request(requester, (key, text, id, raw) -> results.add(text));
        FakeCall call = factory.calls.getFirst();
        call.respondBody(200, bodyThatShutsDown(requester, SUCCESS));
        check(call.cancelled, "shutdown during body read can still cancel its active call");
        equal(1, results.size(), "shutdown during body read completes exactly once");
        check(results.getFirst().startsWith("§c"), "shutdown result wins over parsed response");
    }

    private static ResponseBody bodyThatShutsDown(TranslationRequester requester, String body) {
        Buffer content = new Buffer().writeUtf8(body);
        Source source = new Source() {
            private boolean triggered;
            @Override public long read(Buffer sink, long byteCount) throws IOException {
                if (!triggered) {
                    triggered = true;
                    requester.shutdown();
                }
                return content.read(sink, byteCount);
            }
            @Override public Timeout timeout() { return Timeout.NONE; }
            @Override public void close() { content.close(); }
        };
        BufferedSource buffered = Okio.buffer(source);
        return new ResponseBody() {
            @Override public MediaType contentType() { return JSON; }
            @Override public long contentLength() { return body.length(); }
            @Override public BufferedSource source() { return buffered; }
        };
    }

    private static void schedulerAndExecutorRejectionFinish() {
        FakeFactory schedulerFactory = new FakeFactory();
        ManualScheduler rejectingScheduler = new ManualScheduler();
        rejectingScheduler.rejectSchedules = true;
        TranslationRequester schedulerRequester = new TranslationRequester(
                schedulerFactory, rejectingScheduler, Runnable::run);
        List<String> schedulerResults = new ArrayList<>();
        request(schedulerRequester, (key, text, id, raw) -> schedulerResults.add(text));
        schedulerFactory.calls.getFirst().respond(429, "rate limited", null);
        equal(1, schedulerResults.size(), "scheduler rejection finishes request");
        check(schedulerResults.getFirst().startsWith("§c"), "scheduler rejection is an error result");
        schedulerRequester.shutdown();

        FakeFactory executorFactory = new FakeFactory();
        ManualScheduler executorScheduler = new ManualScheduler();
        Executor rejectingExecutor = task -> { throw new RejectedExecutionException("closed"); };
        TranslationRequester executorRequester = new TranslationRequester(
                executorFactory, executorScheduler, rejectingExecutor);
        List<String> executorResults = new ArrayList<>();
        request(executorRequester, (key, text, id, raw) -> executorResults.add(text));
        executorFactory.calls.getFirst().fail(new SocketTimeoutException("timeout"));
        equal(1, executorResults.size(), "executor rejection falls back to one terminal error callback");
        check(executorResults.getFirst().startsWith("§c"), "executor rejection returns an error result");
        equal(0, executorScheduler.pendingCount(), "executor rejection prevents retry scheduling");
        executorRequester.shutdown();
    }

    private static void requesterInstancesAreIsolated() {
        FakeFactory firstFactory = new FakeFactory();
        FakeFactory secondFactory = new FakeFactory();
        ManualScheduler firstScheduler = new ManualScheduler();
        ManualScheduler secondScheduler = new ManualScheduler();
        TranslationRequester first = new TranslationRequester(firstFactory, firstScheduler, Runnable::run);
        TranslationRequester second = new TranslationRequester(secondFactory, secondScheduler, Runnable::run);
        List<String> firstResults = new ArrayList<>();
        List<String> secondResults = new ArrayList<>();
        request(first, (key, text, id, raw) -> firstResults.add(text));
        request(second, (key, text, id, raw) -> secondResults.add(text));
        first.shutdown();
        check(firstFactory.calls.getFirst().cancelled, "shutdown cancels only its own call");
        check(!secondFactory.calls.getFirst().cancelled, "other requester call stays active");
        secondFactory.calls.getFirst().respond(200, SUCCESS, null);
        equal(List.of("translated"), secondResults, "other requester completes normally");
        equal(1, firstResults.size(), "closed requester reports cancellation");
        second.shutdown();
    }

    private static void connectionTestCancelsOnShutdown() {
        FakeFactory factory = new FakeFactory();
        ManualScheduler scheduler = new ManualScheduler();
        TranslationRequester requester = new TranslationRequester(factory, scheduler, Runnable::run);
        List<TranslationRequester.ConnectionTestResult> results = new ArrayList<>();
        requester.testConnection("key", "https://example.invalid", "model", "openai", 64,
                "2023-06-01", results::add);
        FakeCall call = factory.calls.getFirst();
        requester.shutdown();
        check(call.cancelled, "shutdown cancels connection test call");
        equal(1, results.size(), "shutdown completes connection test");
        call.respond(200, SUCCESS, null);
        equal(1, results.size(), "late connection response is ignored");
    }

    private static void synchronousCallCallbackRunsOutsideLifecycleLocks() {
        FakeFactory syncFactory = new FakeFactory();
        ManualScheduler syncScheduler = new ManualScheduler();
        TranslationRequester syncRequester = new TranslationRequester(syncFactory, syncScheduler, Runnable::run);
        syncFactory.nextEnqueueAction = call -> call.respond(200, SUCCESS, null);
        List<String> syncResults = new ArrayList<>();
        request(syncRequester, (key, text, id, raw) -> {
            syncResults.add(text);
            Thread shutdown = new Thread(syncRequester::shutdown);
            shutdown.start();
            try {
                shutdown.join(1000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AssertionError(e);
            }
            check(!shutdown.isAlive(), "synchronous Call.Factory callback is delivered after locks are released");
        });
        equal(List.of("translated"), syncResults, "synchronous fake still delivers one result");
    }

    private static void request(TranslationRequester requester, TranslationCallback callback) {
        requester.requestTranslation("key", "https://example.invalid/v1/chat/completions", "model", "openai",
                128, "2023-06-01", "system", null, "content", "cache", "display",
                0.0, false, false, callback);
    }

    /** Test-only transport for pipeline tests. No HTTP client or real credentials are used. */
    public static final class Harness implements AutoCloseable {
        private final ManualScheduler timer = new ManualScheduler();
        private final java.util.concurrent.BlockingQueue<FakeCall> sent = new java.util.concurrent.LinkedBlockingQueue<>();
        private final TranslationRequester requester = new TranslationRequester(request -> {
                    FakeCall call = new FakeCall(request);
                    call.enqueueAction = sent::add;
                    return call;
                }, timer, Runnable::run);
        public final TranslationService service = new TranslationService(requester);
        public int waiting() { return requester.scheduler().waiting(); }
        public int active() { return requester.scheduler().active(); }
        public int automatic() { return requester.scheduler().automatic(); }

        public FakeCall next() throws InterruptedException {
            FakeCall call = sent.poll(4, TimeUnit.SECONDS);
            if (call == null) throw new AssertionError("Expected a call");
            return call;
        }

        public int queued() { return sent.size(); }
        public int retries() { return timer.pendingCount(); }
        public void retry() { timer.runNext(); }
        @Override public void close() { service.shutdown(); }
    }

    private static final class FakeFactory implements Call.Factory {
        private final List<FakeCall> calls = new ArrayList<>();
        private java.util.function.Consumer<FakeCall> nextEnqueueAction;

        @Override
        public Call newCall(Request request) {
            FakeCall call = new FakeCall(request);
            call.enqueueAction = nextEnqueueAction;
            nextEnqueueAction = null;
            calls.add(call);
            return call;
        }
    }

    public static final class FakeCall implements Call {
        private final Request request;
        private Callback callback;
        private boolean executed;
        private boolean cancelled;
        private java.util.function.Consumer<FakeCall> enqueueAction;

        private FakeCall(Request request) { this.request = request; }

        @Override public Request request() { return request; }
        @Override public Response execute() { throw new UnsupportedOperationException(); }
        @Override public void enqueue(Callback callback) {
            this.callback = callback;
            executed = true;
            if (enqueueAction != null) enqueueAction.accept(this);
        }
        @Override public void cancel() { cancelled = true; }
        @Override public boolean isExecuted() { return executed; }
        @Override public boolean isCanceled() { return cancelled; }
        @Override public okio.Timeout timeout() { return okio.Timeout.NONE; }
        @Override public Call clone() { return new FakeCall(request); }

        public void fail(IOException error) {
            callback.onFailure(this, error);
        }

        public void respond(int code, String body, String retryAfter) {
            respondBody(code, ResponseBody.create(body, JSON), retryAfter);
        }

        private void respondBody(int code, ResponseBody body) {
            respondBody(code, body, null);
        }

        private void respondBody(int code, ResponseBody body, String retryAfter) {
            Response.Builder builder = new Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                    .code(code).message("fake").body(body);
            if (retryAfter != null) builder.header("Retry-After", retryAfter);
            try {
                callback.onResponse(this, builder.build());
            } catch (IOException e) {
                throw new AssertionError(e);
            }
        }
    }

    static final class ManualScheduler extends AbstractExecutorService implements ScheduledExecutorService {
        private final ArrayDeque<Task<?>> tasks = new ArrayDeque<>();
        private boolean shutdown;
        private boolean rejectSchedules;

        int pendingCount() { return (int) tasks.stream().filter(task -> !task.isCancelled()).count(); }
        Task<?> firstTask() { return tasks.getFirst(); }
        void runNext() {
            while (!tasks.isEmpty()) {
                Task<?> task = tasks.removeFirst();
                if (!task.isCancelled()) {
                    task.run();
                    return;
                }
            }
        }

        @Override public ScheduledFuture<?> schedule(Runnable command, long delay, TimeUnit unit) {
            if (rejectSchedules || shutdown) throw new RejectedExecutionException("scheduler closed");
            Task<Void> task = new Task<>(command, null);
            tasks.addLast(task);
            return task;
        }

        @Override public <V> ScheduledFuture<V> schedule(java.util.concurrent.Callable<V> callable,
                                                          long delay, TimeUnit unit) {
            if (rejectSchedules || shutdown) throw new RejectedExecutionException("scheduler closed");
            Task<V> task = new Task<>(callable);
            tasks.addLast(task);
            return task;
        }

        @Override public ScheduledFuture<?> scheduleAtFixedRate(Runnable command, long initialDelay,
                long period, TimeUnit unit) { throw new UnsupportedOperationException(); }
        @Override public ScheduledFuture<?> scheduleWithFixedDelay(Runnable command, long initialDelay,
                long delay, TimeUnit unit) { throw new UnsupportedOperationException(); }
        @Override public void execute(Runnable command) { command.run(); }
        @Override public void shutdown() { shutdown = true; }
        @Override public List<Runnable> shutdownNow() {
            shutdown = true;
            List<Runnable> pending = new ArrayList<>(tasks);
            tasks.forEach(task -> task.cancel(false));
            tasks.clear();
            return pending;
        }
        @Override public boolean isShutdown() { return shutdown; }
        @Override public boolean isTerminated() { return shutdown && tasks.isEmpty(); }
        @Override public boolean awaitTermination(long timeout, TimeUnit unit) { return isTerminated(); }
    }

    private static final class Task<V> extends FutureTask<V> implements ScheduledFuture<V> {
        Task(Runnable runnable, V value) { super(runnable, value); }
        Task(java.util.concurrent.Callable<V> callable) { super(callable); }
        @Override public long getDelay(TimeUnit unit) { return 0; }
        @Override public int compareTo(Delayed other) { return Long.compare(getDelay(TimeUnit.NANOSECONDS), other.getDelay(TimeUnit.NANOSECONDS)); }
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static void equal(Object expected, Object actual, String message) {
        if (!Objects.equals(expected, actual)) throw new AssertionError(message + ": expected=" + expected + ", actual=" + actual);
    }
}
