package top.iencand.translex.client.translate;

import java.util.ArrayDeque;
import java.util.Queue;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicReference;

/** Offline check that TranslationRequester routes scheduled results through its injected executor. */
public final class TranslationRequesterExecutorTest {
    private TranslationRequesterExecutorTest() {
    }

    public static void main(String[] args) {
        QueuedExecutor callbackExecutor = new QueuedExecutor();
        TranslationRequester requester = new TranslationRequester(callbackExecutor);
        AtomicReference<String> result = new AtomicReference<>();

        requester.requestTranslation(
                "", "", "", "openai", 128, "2023-06-01", "", null,
                "{\"0\":\"Hello\"}", "cache-key", "display",
                0.7, false, true,
                (cacheKey, translated, displayIdentifier, rawBody) -> {
                    assertEquals("cache-key", cacheKey, "cache key is preserved");
                    assertEquals("display", displayIdentifier, "display identifier is preserved");
                    result.set(translated);
                });

        assertTrue(result.get() == null, "callback waits for the injected executor");
        assertEquals(1, callbackExecutor.size(), "request queues one callback");
        callbackExecutor.runNext();
        assertTrue(result.get() != null && result.get().contains("[DEBUG]"),
                "debug result is delivered by the injected executor");

        requester.shutdown();
        System.out.println("All TranslationRequester executor tests passed.");
    }

    private static final class QueuedExecutor implements Executor {
        private final Queue<Runnable> tasks = new ArrayDeque<>();

        @Override
        public void execute(Runnable command) {
            tasks.add(command);
        }

        int size() {
            return tasks.size();
        }

        void runNext() {
            Runnable task = tasks.poll();
            if (task == null) {
                throw new AssertionError("Expected a queued callback");
            }
            task.run();
        }
    }

    private static void assertTrue(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }

    private static void assertEquals(Object expected, Object actual, String message) {
        if (!java.util.Objects.equals(expected, actual)) {
            throw new AssertionError(message + ": expected " + expected + ", got " + actual);
        }
    }
}
