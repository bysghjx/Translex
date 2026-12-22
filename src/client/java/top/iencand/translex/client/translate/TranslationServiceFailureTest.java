package top.iencand.translex.client.translate;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** Offline regressions for failures shared by multiple request subscribers. */
public final class TranslationServiceFailureTest {
    public static void main(String[] args) {
        callbackIsolation();
        startupFailureReleasesSubscribers();
        completedRequestIsNotFailedAgain();
        System.out.println("TranslationServiceFailureTest passed (callbacks, startup failure, duplicate completion)");
    }

    private static void callbackIsolation() {
        FakeRequester requester = new FakeRequester();
        TranslationService service = new TranslationService(requester);
        try {
            List<TranslationResult> results = new ArrayList<>();
            service.request(request("bad"), result -> { throw new IllegalStateException("private callback data"); });
            service.request(request("good"), results::add);
            equal(1, requester.calls, "requests share one transport");
            TranslationCallback transport = requester.callback;
            transport.onTranslationComplete("ignored", "§eRetrying", "ignored", null);
            equal(1, results.size(), "one failing progress callback cannot block another");
            transport.onTranslationComplete("ignored", "translated", "ignored", "raw");
            equal(2, results.size(), "one failing final callback cannot block another");
            equal("good", results.getLast().cacheKey(), "subscriber identity preserved");
            transport.onTranslationComplete("ignored", "duplicate", "ignored", "raw");
            transport.onTranslationComplete("ignored", "§eLate progress", "ignored", null);
            equal(2, results.size(), "terminal completion and late progress are ignored");
            service.request(request("new"), results::add);
            equal(2, requester.calls, "completed request releases deduplication key");
        } finally {
            service.shutdown();
        }
    }

    private static void startupFailureReleasesSubscribers() {
        FakeRequester requester = new FakeRequester();
        TranslationService service = new TranslationService(requester);
        try {
            List<TranslationResult> results = new ArrayList<>();
            // Subscribe during startup, before the transport throws. Both callers must finish.
            requester.onStart = () -> {
                service.request(request("second"), results::add);
                throw new IllegalArgumentException("private-api-key-and-url");
            };
            service.request(request("first"), result -> {
                results.add(result);
                throw new IllegalStateException("subscriber exception");
            });
            equal(2, results.size(), "startup failure completes all subscribers");
            for (TranslationResult result : results) {
                equal(true, result.isError(), "startup failure uses existing error protocol");
                equal(false, result.translatedText().contains("private-api-key"), "exception details stay private");
            }
            requester.onStart = () -> {};
            service.request(request("retry"), results::add);
            equal(2, requester.calls, "startup failure cannot poison future deduplication");
            requester.callback.onTranslationComplete("ignored", "success", "ignored", "raw");
            equal(3, results.size(), "retry completes normally");
        } finally {
            service.shutdown();
        }
    }

    private static void completedRequestIsNotFailedAgain() {
        FakeRequester requester = new FakeRequester();
        TranslationService service = new TranslationService(requester);
        try {
            List<TranslationResult> results = new ArrayList<>();
            requester.onStart = () -> {
                requester.callback.onTranslationComplete("ignored", "success", "ignored", "raw");
                throw new IllegalStateException("failure after synchronous completion");
            };
            service.request(request("one"), results::add);
            equal(1, results.size(), "startup exception after completion cannot send a second final result");
            equal("success", results.getFirst().translatedText(), "first completion wins");
        } finally {
            service.shutdown();
        }
    }

    private static TranslationRequest request(String identity) {
        return new TranslationRequest("key", "https://unused.invalid", "model", "openai",
                128, "2023-06-01", "system", null, "content", identity, identity);
    }

    private static final class FakeRequester extends TranslationRequester {
        int calls;
        TranslationCallback callback;
        Runnable onStart = () -> {};

        FakeRequester() { super(Runnable::run); }

        @Override
        public RequestHandle requestTranslationCancellable(String apiKey, String apiUrl, String model, String providerId,
                int maxTokens, String anthropicVersion, String systemPrompt, String optionalUserPrompt,
                String userContent, String cacheKey, String displayIdentifier, double temperature,
                boolean structuredOutput, boolean debugMode, TranslationCallback callback) {
            calls++;
            this.callback = callback;
            onStart.run();
            return RequestHandle.NONE;
        }
    }

    private static void equal(Object expected, Object actual, String message) {
        if (!Objects.equals(expected, actual)) throw new AssertionError(message + ": " + expected + " != " + actual);
    }
}
