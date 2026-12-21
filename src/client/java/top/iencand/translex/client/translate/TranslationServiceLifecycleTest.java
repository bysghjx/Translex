package top.iencand.translex.client.translate;

import java.util.List;
import java.util.ArrayList;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/** Deterministic service lifecycle tests; no sleeps or real HTTP requests. */
public final class TranslationServiceLifecycleTest {
    public static void main(String[] args) throws Exception {
        parallelProgressAndTerminalAreOrdered();
        reentrantCallbacksAreQueued();
        shutdownCompletesSubscribers();
        System.out.println("TranslationServiceLifecycleTest passed (ordering, reentrancy, shutdown)");
    }

    private static void parallelProgressAndTerminalAreOrdered() throws Exception {
        FakeRequester requester = new FakeRequester();
        TranslationService service = new TranslationService(requester);
        CountDownLatch progressEntered = new CountDownLatch(1);
        CountDownLatch releaseProgress = new CountDownLatch(1);
        AtomicReference<Throwable> threadFailure = new AtomicReference<>();
        List<String> first = new CopyOnWriteArrayList<>();
        List<String> second = new CopyOnWriteArrayList<>();
        service.request(request("first"), result -> {
            if (result.isRetryNotice()) {
                progressEntered.countDown();
                await(releaseProgress);
            }
            first.add(result.translatedText());
        });
        service.request(request("second"), result -> second.add(result.translatedText()));
        Thread progress = new Thread(() -> {
            try { requester.emit("§eRetrying", null); }
            catch (Throwable failure) { threadFailure.set(failure); }
        });
        try {
            progress.start();
            await(progressEntered);
            // The terminal event is accepted on another thread while progress is still being delivered.
            requester.emit("translated", "raw");
            requester.emit("§eToo late", null);
            equal(List.of(), first, "terminal cannot overtake a progress callback");
            equal(List.of(), second, "subscribers observe the same event order");
        } finally {
            releaseProgress.countDown();
            progress.join(5000);
            service.shutdown();
        }
        equal(false, progress.isAlive(), "callback drain finishes");
        if (threadFailure.get() != null) throw new AssertionError(threadFailure.get());
        equal(List.of("§eRetrying", "translated"), first, "first receives ordered events exactly once");
        equal(first, second, "second receives ordered events exactly once");
    }

    private static void reentrantCallbacksAreQueued() {
        FakeRequester requester = new FakeRequester();
        TranslationService service = new TranslationService(requester);
        List<String> events = new ArrayList<>();
        try {
            service.request(request("first"), result -> {
                events.add("first:" + result.translatedText());
                if (result.isRetryNotice()) requester.emit("done", "raw");
            });
            service.request(request("second"), result -> events.add("second:" + result.translatedText()));
            requester.emit("§eRetrying", null);
            equal(List.of("first:§eRetrying", "second:§eRetrying", "first:done", "second:done"),
                    events, "reentrant terminal delivery waits for the current event");
        } finally { service.shutdown(); }
    }

    private static void shutdownCompletesSubscribers() {
        FakeRequester requester = new FakeRequester();
        TranslationService service = new TranslationService(requester);
        List<TranslationResult> results = new ArrayList<>();
        service.request(request("first"), results::add);
        service.request(request("second"), results::add);
        service.shutdown();
        service.shutdown();
        equal(2, results.size(), "shutdown completes every deduplicated subscriber");
        equal(true, results.stream().allMatch(TranslationResult::isError), "shutdown returns terminal error results");
        equal(List.of("first", "second"), results.stream().map(TranslationResult::cacheKey).toList(),
                "shutdown retains subscriber identities");
        equal(1, requester.closes, "shutdown is idempotent");
        requester.emit("late result", "raw");
        requester.emit("§eLate retry", null);
        equal(2, results.size(), "late transport callbacks cannot revive closed subscriptions");
        service.request(request("closed"), results::add);
        equal(1, requester.calls, "request after close never enters transport");
        equal(3, results.size(), "request after close completes immediately");
        equal(true, results.getLast().isError(), "closed request receives cancellation error");
    }

    private static TranslationRequest request(String identity) {
        return new TranslationRequest("key", "https://unused.invalid", "model", "openai",
                128, "2023-06-01", "system", null, "same content", identity, identity);
    }

    private static final class FakeRequester extends TranslationRequester {
        int calls;
        int closes;
        TranslationCallback callback;
        FakeRequester() { super(Runnable::run); }
        @Override
        public RequestHandle requestTranslationCancellable(String apiKey, String apiUrl, String model, String providerId,
                int maxTokens, String anthropicVersion, String systemPrompt, String optionalUserPrompt,
                String userContent, String cacheKey, String displayIdentifier, double temperature,
                boolean structuredOutput, boolean debugMode, TranslationCallback callback) {
            calls++;
            this.callback = callback;
            return RequestHandle.NONE;
        }
        void emit(String text, String raw) { callback.onTranslationComplete("ignored", text, "ignored", raw); }
        @Override public void shutdown() { closes++; super.shutdown(); }
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(5, TimeUnit.SECONDS)) throw new AssertionError("Timed out waiting for controlled callback");
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new AssertionError(interrupted);
        }
    }

    private static void equal(Object expected, Object actual, String message) {
        if (!Objects.equals(expected, actual)) throw new AssertionError(message + ": " + expected + " != " + actual);
    }
}
