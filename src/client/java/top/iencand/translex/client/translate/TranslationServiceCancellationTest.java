package top.iencand.translex.client.translate;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Delayed;
import java.util.concurrent.FutureTask;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.MediaType;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/** Offline regressions for per-subscriber and underlying transport cancellation. */
public final class TranslationServiceCancellationTest {
    private static final MediaType JSON = MediaType.get("application/json");
    private static final String SUCCESS = "{\"choices\":[{\"message\":{\"content\":\"translated\"}}]}";

    public static void main(String[] args) throws Exception {
        oneSubscriberCanCancelIndependently();
        lastSubscriberCancelsAndReleasesKey();
        lastSubscriberCancelsPendingRetry();
        sharedRetryChecksEachSubscriber();
        cancellationRacesCompletionExactlyOnce();
        shutdownCancelsHandleInstalledAfterShutdown();
        System.out.println("TranslationServiceCancellationTest passed");
    }

    private static void oneSubscriberCanCancelIndependently() {
        Harness harness = new Harness();
        try {
            List<TranslationResult> first = new CopyOnWriteArrayList<>();
            List<TranslationResult> second = new CopyOnWriteArrayList<>();
            RequestHandle firstHandle = harness.service.requestCancellable(request("first"), first::add);
            RequestHandle secondHandle = harness.service.requestCancellable(request("second"), second::add);

            equal(1, harness.factory.calls.size(), "identical requests share one HTTP call");
            check(firstHandle.cancel(), "first subscriber cancels once");
            check(!firstHandle.cancel(), "repeated subscriber cancel is a no-op");
            equal(1, first.size(), "cancelled subscriber gets one terminal result");
            check(first.getFirst().isError(), "cancellation uses the existing error result protocol");
            equal(0, second.size(), "other subscriber remains active");
            check(!harness.factory.calls.getFirst().cancelled, "one cancellation does not cancel shared transport");

            harness.factory.calls.getFirst().respond(200, SUCCESS, null);
            equal(1, second.size(), "remaining subscriber receives the shared response");
            equal("translated", second.getFirst().translatedText(), "remaining subscriber gets translated text");
            check(!secondHandle.cancel(), "completed subscription cannot be cancelled retroactively");
        } finally {
            harness.close();
        }
    }

    private static void lastSubscriberCancelsAndReleasesKey() {
        Harness harness = new Harness();
        try {
            List<TranslationResult> results = new CopyOnWriteArrayList<>();
            RequestHandle first = harness.service.requestCancellable(request("first"), results::add);
            RequestHandle second = harness.service.requestCancellable(request("second"), results::add);
            FakeCall abandoned = harness.factory.calls.getFirst();

            check(first.cancel(), "first subscription leaves shared operation");
            check(second.cancel(), "last subscription cancels shared operation");
            check(abandoned.cancelled, "last cancellation cancels the active HTTP call");
            equal(2, results.size(), "each cancelled subscriber gets one result");

            RequestHandle replacement = harness.service.requestCancellable(request("replacement"), results::add);
            equal(2, harness.factory.calls.size(), "released dedup key allows the same request to restart");
            abandoned.respond(200, SUCCESS, null);
            equal(2, results.size(), "late response from cancelled operation is ignored");
            harness.factory.calls.getLast().respond(200, SUCCESS, null);
            equal(3, results.size(), "replacement request completes normally");
            equal("replacement", results.getLast().cacheKey(), "replacement retains its subscriber identity");
            check(!replacement.cancel(), "replacement is already complete");
        } finally {
            harness.close();
        }
    }

    private static void lastSubscriberCancelsPendingRetry() {
        Harness harness = new Harness();
        try {
            List<TranslationResult> results = new CopyOnWriteArrayList<>();
            RequestHandle first = harness.service.requestCancellable(request("first"), results::add);
            RequestHandle second = harness.service.requestCancellable(request("second"), results::add);
            harness.factory.calls.getFirst().respond(503, "busy", "0");
            equal(1, harness.scheduler.pendingCount(), "retry is pending after retryable response");
            Task<?> retry = harness.scheduler.firstTask();

            check(first.cancel(), "first subscriber cancellation is delivered during backoff");
            check(second.cancel(), "last subscriber cancellation terminates request during backoff");
            check(retry.isCancelled(), "last cancellation cancels pending retry task");
            harness.scheduler.runNext();
            equal(1, harness.factory.calls.size(), "cancelled retry does not start another HTTP call");
            equal(2, results.size(), "both subscribers receive their cancellation result");
        } finally {
            harness.close();
        }
    }

    private static void sharedRetryChecksEachSubscriber() {
        var harness = new Harness();
        try {
            var first = new java.util.concurrent.atomic.AtomicBoolean(true);
            var second = new java.util.concurrent.atomic.AtomicBoolean(true);
            List<TranslationResult> results = new CopyOnWriteArrayList<>();
            harness.service.requestTracked(request("first"),
                    new TranslationService.RequestPolicy(first::get, null, null, null), results::add);
            harness.service.requestTracked(request("second"),
                    new TranslationService.RequestPolicy(second::get, null, null, null), results::add);
            harness.factory.calls.getFirst().respond(503, "busy", "0");
            first.set(false);
            harness.scheduler.runNext();
            equal(2, harness.factory.calls.size(), "the second subscriber still needs the retry");
            harness.factory.calls.getLast().respond(429, "rate limited", "0");
            second.set(false);
            harness.scheduler.runNext();
            equal(2, harness.factory.calls.size(), "no further retry when all subscribers have disabled");
            equal(2, results.size(), "release both pending subscribers");
            check(results.stream().allMatch(TranslationResult::isError), "no invented result on cancellation");
        } finally {
            harness.close();
        }
    }

    private static void cancellationRacesCompletionExactlyOnce() throws Exception {
        Harness harness = new Harness();
        try {
            List<TranslationResult> results = new CopyOnWriteArrayList<>();
            RequestHandle handle = harness.service.requestCancellable(request("race"), results::add);
            FakeCall call = harness.factory.calls.getFirst();
            CountDownLatch start = new CountDownLatch(1);
            Thread cancellation = new Thread(() -> {
                await(start);
                handle.cancel();
            });
            Thread completion = new Thread(() -> {
                await(start);
                call.respond(200, SUCCESS, null);
            });
            cancellation.start();
            completion.start();
            start.countDown();
            cancellation.join(5000);
            completion.join(5000);
            check(!cancellation.isAlive() && !completion.isAlive(), "race workers finish");
            equal(1, results.size(), "cancellation and completion have exactly one terminal winner");
            check(!handle.cancel(), "losing or repeated cancellation cannot add another terminal result");
        } finally {
            harness.close();
        }
    }

    private static void shutdownCancelsHandleInstalledAfterShutdown() throws Exception {
        CountDownLatch handleRequested = new CountDownLatch(1);
        CountDownLatch allowHandleReturn = new CountDownLatch(1);
        AtomicInteger transportCancels = new AtomicInteger();
        AtomicReference<TranslationCallback> transportCallback = new AtomicReference<>();
        AtomicReference<RequestHandle> subscriberHandle = new AtomicReference<>();
        AtomicReference<Throwable> starterFailure = new AtomicReference<>();
        List<TranslationResult> results = new CopyOnWriteArrayList<>();
        TranslationRequester requester = new TranslationRequester(Runnable::run) {
            @Override
            public RequestHandle requestTranslationCancellable(
                    String apiKey, String apiUrl, String model, String providerId,
                    int maxTokens, String anthropicVersion, String systemPrompt, String optionalUserPrompt,
                    String userContent, String cacheKey, String displayIdentifier,
                    double temperature, boolean structuredOutput, boolean debugMode,
                    TranslationCallback callback) {
                transportCallback.set(callback);
                handleRequested.countDown();
                try {
                    if (!allowHandleReturn.await(5, TimeUnit.SECONDS)) {
                        throw new AssertionError("timed out waiting to return fake transport handle");
                    }
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new AssertionError("starter interrupted", interrupted);
                }
                return () -> {
                    transportCancels.incrementAndGet();
                    return true;
                };
            }
        };
        TranslationService service = new TranslationService(requester);
        TranslationRequest request = request("handle-install-race");
        Thread starter = new Thread(() -> {
            try {
                subscriberHandle.set(service.requestCancellable(request, results::add));
            } catch (Throwable failure) {
                starterFailure.set(failure);
            }
        }, "translation-service-cancel-test");

        starter.start();
        try {
            check(handleRequested.await(5, TimeUnit.SECONDS),
                    "requester reaches transport handle creation before shutdown");
            service.shutdown();
            equal(1, results.size(), "shutdown completes the registered subscriber once");
            check(results.getFirst().isError(), "shutdown subscriber result is terminal cancellation");
        } finally {
            allowHandleReturn.countDown();
        }

        starter.join(TimeUnit.SECONDS.toMillis(5));
        check(!starter.isAlive(), "request starter exits after handle installation race");
        if (starterFailure.get() != null) {
            throw new AssertionError("request starter failed", starterFailure.get());
        }
        equal(1, transportCancels.get(), "late-installed transport handle is cancelled exactly once");
        check(subscriberHandle.get() != null, "request call returns its subscriber handle");
        check(!subscriberHandle.get().cancel(), "shutdown subscriber handle is already terminal");

        TranslationCallback lateCallback = transportCallback.get();
        check(lateCallback != null, "fake transport retained callback for late-result check");
        lateCallback.onTranslationComplete(request.cacheKey(), "late translation",
                request.displayIdentifier(), SUCCESS);
        equal(1, results.size(), "late transport callback cannot add a result after shutdown");
    }

    private static TranslationRequest request(String identity) {
        return new TranslationRequest("key", "https://example.invalid/v1/chat/completions", "model", "openai",
                128, "2023-06-01", "system", null, "same content", identity, identity);
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new AssertionError(interrupted);
        }
    }

    private static final class Harness {
        private final FakeFactory factory = new FakeFactory();
        private final ManualScheduler scheduler = new ManualScheduler();
        private final TranslationRequester requester = new TranslationRequester(factory, scheduler, Runnable::run);
        private final TranslationService service = new TranslationService(requester);
        private void close() { service.shutdown(); }
    }

    private static final class FakeFactory implements Call.Factory {
        private final List<FakeCall> calls = new ArrayList<>();
        @Override public Call newCall(Request request) {
            FakeCall call = new FakeCall(request);
            calls.add(call);
            return call;
        }
    }

    private static final class FakeCall implements Call {
        private final Request request;
        private Callback callback;
        private boolean cancelled;
        private boolean executed;

        private FakeCall(Request request) { this.request = request; }
        @Override public Request request() { return request; }
        @Override public Response execute() { throw new UnsupportedOperationException(); }
        @Override public void enqueue(Callback callback) { this.callback = callback; executed = true; }
        @Override public void cancel() { cancelled = true; }
        @Override public boolean isExecuted() { return executed; }
        @Override public boolean isCanceled() { return cancelled; }
        @Override public okio.Timeout timeout() { return okio.Timeout.NONE; }
        @Override public Call clone() { return new FakeCall(request); }

        private void respond(int code, String body, String retryAfter) {
            Response.Builder builder = new Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                    .code(code).message("fake").body(ResponseBody.create(body, JSON));
            if (retryAfter != null) builder.header("Retry-After", retryAfter);
            try {
                callback.onResponse(this, builder.build());
            } catch (IOException exception) {
                throw new AssertionError(exception);
            }
        }
    }

    private static final class ManualScheduler extends AbstractExecutorService implements ScheduledExecutorService {
        private final ArrayDeque<Task<?>> tasks = new ArrayDeque<>();
        private boolean shutdown;

        synchronized int pendingCount() { return (int) tasks.stream().filter(task -> !task.isCancelled()).count(); }
        synchronized Task<?> firstTask() { return tasks.getFirst(); }
        synchronized void runNext() {
            while (!tasks.isEmpty()) {
                Task<?> task = tasks.removeFirst();
                if (!task.isCancelled()) { task.run(); return; }
            }
        }
        @Override public synchronized ScheduledFuture<?> schedule(Runnable command, long delay, TimeUnit unit) {
            if (shutdown) throw new java.util.concurrent.RejectedExecutionException();
            Task<Void> task = new Task<>(command);
            tasks.addLast(task);
            return task;
        }
        @Override public <V> ScheduledFuture<V> schedule(java.util.concurrent.Callable<V> callable,
                long delay, TimeUnit unit) { throw new UnsupportedOperationException(); }
        @Override public ScheduledFuture<?> scheduleAtFixedRate(Runnable command, long initialDelay,
                long period, TimeUnit unit) { throw new UnsupportedOperationException(); }
        @Override public ScheduledFuture<?> scheduleWithFixedDelay(Runnable command, long initialDelay,
                long delay, TimeUnit unit) { throw new UnsupportedOperationException(); }
        @Override public void execute(Runnable command) { command.run(); }
        @Override public synchronized void shutdown() { shutdown = true; }
        @Override public synchronized List<Runnable> shutdownNow() {
            shutdown = true;
            List<Runnable> pending = new ArrayList<>(tasks);
            tasks.forEach(task -> task.cancel(false));
            tasks.clear();
            return pending;
        }
        @Override public synchronized boolean isShutdown() { return shutdown; }
        @Override public synchronized boolean isTerminated() { return shutdown && tasks.isEmpty(); }
        @Override public boolean awaitTermination(long timeout, TimeUnit unit) { return isTerminated(); }
    }

    private static final class Task<V> extends FutureTask<V> implements ScheduledFuture<V> {
        private Task(Runnable runnable) { super(runnable, null); }
        @Override public long getDelay(TimeUnit unit) { return 0; }
        @Override public int compareTo(Delayed other) {
            return Long.compare(getDelay(TimeUnit.NANOSECONDS), other.getDelay(TimeUnit.NANOSECONDS));
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static void equal(Object expected, Object actual, String message) {
        if (!Objects.equals(expected, actual)) throw new AssertionError(message + ": " + expected + " != " + actual);
    }
}
