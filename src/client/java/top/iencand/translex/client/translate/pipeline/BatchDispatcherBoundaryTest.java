package top.iencand.translex.client.translate.pipeline;

import java.util.ArrayDeque;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import top.iencand.translex.client.translate.RequestHandle;
import top.iencand.translex.client.translate.TranslationRequestContext;
import top.iencand.translex.client.translate.TranslationCallback;
import top.iencand.translex.client.translate.TranslationRequester;
import top.iencand.translex.client.translate.TranslationService;

/** Offline checks for dispatcher activity balancing and queued client/progress boundaries. */
public final class BatchDispatcherBoundaryTest {
    private BatchDispatcherBoundaryTest() {
    }

    public static void main(String[] args) throws Exception {
        verifySuccessAndFailureBalanceActivities();
        verifyQueuedProgressOrder();
        verifySubmissionDuringWindowFlushStartsNewWindow();
        verifyCancellationAndShutdownBalanceActivities();
        verifyCancelledResponseAndRejectedExecutor();
        verifyBatchSubscriberCancellationAndMissingRetry();
        verifyMissingRowsAreDistinctFromUnchangedTranslations();
        verifyInvalidateAndShutdownCancelFlights();
        verifyHandleInstallRaceAndRepeatedPermitRelease();
        System.out.println("BatchDispatcherBoundaryTest passed");
    }

    private static void verifySuccessAndFailureBalanceActivities() throws Exception {
        verifyResponse("{\"0\":\"你好\"}", "你好", false);
        verifyResponse("§cnetwork failed", "§cnetwork failed", true);
    }

    private static void verifyResponse(String result, String expected, boolean failure) throws Exception {
        QueuedExecutor clientExecutor = new QueuedExecutor();
        QueuedExecutor progressExecutor = new QueuedExecutor();
        FakeService service = new FakeService();
        AtomicInteger active = new AtomicInteger();
        AtomicInteger beginCount = new AtomicInteger();
        AtomicInteger endCount = new AtomicInteger();
        BatchDispatcher dispatcher = dispatcher(service.service(), clientExecutor, progressExecutor,
                active, beginCount, endCount);
        try {
            var future = dispatcher.submitWithContext("Hello", "SN", null, null, context());
            assertEquals(1, active.get(), "submission starts one activity");
            dispatcher.flushNow();
            service.awaitRequest();
            int queuedBeforeResponse = progressExecutor.size();
            service.respond(result);
            assertTrue(clientExecutor.awaitSize(1), "service response is queued for the client executor");
            clientExecutor.runNext();

            assertEquals(expected, future.join(), "response result is preserved");
            assertEquals(0, active.get(), "completed response ends its activity");
            assertEquals(1, beginCount.get(), "one activity begin per request");
            assertEquals(1, endCount.get(), "one activity end per request");
            assertTrue(progressExecutor.size() > queuedBeforeResponse,
                    "response schedules a later progress update after the earlier queued update");
            assertEquals(failure, future.join().startsWith("§c"), "response success or failure is preserved");
        } finally {
            dispatcher.shutdown();
            service.service().shutdown();
        }
    }

    private static void verifyQueuedProgressOrder() throws Exception {
        QueuedExecutor clientExecutor = new QueuedExecutor();
        QueuedExecutor progressExecutor = new QueuedExecutor();
        FakeService service = new FakeService();
        AtomicInteger active = new AtomicInteger();
        BatchDispatcher dispatcher = dispatcher(service.service(), clientExecutor, progressExecutor,
                active, new AtomicInteger(), new AtomicInteger());
        try {
            dispatcher.submitWithContext("Hello", "SN", null, null, context());
            dispatcher.flushNow();
            service.awaitRequest();
            int firstProgressCount = progressExecutor.size();
            assertTrue(firstProgressCount > 0, "flush queues a progress update");

            service.respond("{\"0\":\"你好\"}");
            assertTrue(clientExecutor.awaitSize(1), "response is queued in order on the client executor");
            clientExecutor.runNext();
            assertTrue(progressExecutor.size() > firstProgressCount,
                    "completion queues its progress update after the flush update");
            assertEquals(0, active.get(), "successful completion releases activity");
        } finally {
            dispatcher.shutdown();
            service.service().shutdown();
        }
    }

    private static void verifyCancellationAndShutdownBalanceActivities() throws Exception {
        AtomicInteger active = new AtomicInteger();
        AtomicInteger beginCount = new AtomicInteger();
        AtomicInteger endCount = new AtomicInteger();
        FakeService service = new FakeService();
        QueuedExecutor clientExecutor = new QueuedExecutor();
        BatchDispatcher dispatcher = dispatcher(service.service(), clientExecutor, new QueuedExecutor(),
                active, beginCount, endCount);
        var cancelled = dispatcher.submitWithContext("cancel me", "SN", null, null, context());
        assertTrue(cancelled.cancel(false), "queued request can be cancelled");
        assertEquals(0, active.get(), "cancelling before dispatch releases activity");
        assertEquals(1, endCount.get(), "queued cancellation ends activity once");
        dispatcher.flushNow();
        assertEquals(0, service.requestCount(), "cancelled queued entry is not sent");

        var inFlight = dispatcher.submitWithContext("close me", "SN", null, null, context());
        dispatcher.flushNow();
        service.awaitRequest();
        assertEquals(1, active.get(), "in-flight request keeps activity until response or shutdown");
        assertTrue(inFlight.cancel(false), "in-flight result can be cancelled by its caller");
        assertEquals(0, active.get(), "in-flight cancellation immediately releases activity");
        service.awaitCancelCount(1);
        assertEquals(1, service.cancelCount(), "cancelling the only in-flight entry cancels its service request");
        dispatcher.shutdown();
        assertEquals(0, active.get(), "shutdown releases in-flight activity");
        assertEquals(2, endCount.get(), "shutdown ends the second activity exactly once");
        assertEquals("after close", dispatcher.submitWithContext(
                "after close", "SN", null, null, context()).join(),
                "submit after shutdown returns the original text");
        assertEquals(2, beginCount.get(), "submit after shutdown does not begin an activity");
        service.respond("{\"0\":\"late\"}");
        assertEquals(0, clientExecutor.size(), "late cancelled response never reaches the client executor");
        assertEquals(2, endCount.get(), "late response after shutdown does not end activity twice");
        service.service().shutdown();
    }

    private static void verifySubmissionDuringWindowFlushStartsNewWindow() throws Exception {
        FakeService service = new FakeService();
        QueuedExecutor clientExecutor = new QueuedExecutor();
        CountDownLatch firstQueueDrained = new CountDownLatch(1);
        CountDownLatch releaseFirstFlush = new CountDownLatch(1);
        AtomicInteger active = new AtomicInteger();
        PipelineConfig config = new PipelineConfig("TEST", 100, ignored -> "system", ignored -> null, "test-window");
        BatchDispatcher dispatcher = new BatchDispatcher(config, service.service(), clientExecutor, action -> {
            if (firstQueueDrained.getCount() == 0) return;
            // Pause after the timed flush drains its queue, independently of preparation progress.
            boolean flushing = StackWalker.getInstance().walk(frames -> frames.anyMatch(frame ->
                    frame.getClassName().equals(BatchDispatcher.class.getName()) && frame.getMethodName().equals("flush")));
            if (!flushing) return;
            firstQueueDrained.countDown();
            try {
                assertTrue(releaseFirstFlush.await(5, TimeUnit.SECONDS), "test releases first flush");
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new AssertionError(interrupted);
            }
        }, active::incrementAndGet, active::decrementAndGet);
        try {
            var first = dispatcher.submitWithContext("first", "SN", null, null, context());
            assertTrue(firstQueueDrained.await(5, TimeUnit.SECONDS), "first timed flush drains its queue");
            var second = dispatcher.submitWithContext("second", "SN", null, null, context());
            releaseFirstFlush.countDown();

            service.awaitRequestCount(2);
            service.respond(0, "{\"0\":\"first translation\"}");
            service.respond(1, "{\"0\":\"second translation\"}");
            assertTrue(clientExecutor.awaitSize(2), "both windows deliver their responses without another submission");
            clientExecutor.runNext();
            clientExecutor.runNext();
            assertEquals("first translation", first.get(5, TimeUnit.SECONDS), "first window completes");
            assertEquals("second translation", second.get(5, TimeUnit.SECONDS), "new window completes");
            assertEquals(0, active.get(), "both windows release activity");
        } finally {
            releaseFirstFlush.countDown();
            dispatcher.shutdown();
            service.service().shutdown();
        }
    }

    private static void verifyBatchSubscriberCancellationAndMissingRetry() throws Exception {
        QueuedExecutor clientExecutor = new QueuedExecutor();
        FakeService service = new FakeService();
        AtomicInteger active = new AtomicInteger();
        BatchDispatcher dispatcher = dispatcher(service.service(), clientExecutor, new QueuedExecutor(),
                active, new AtomicInteger(), new AtomicInteger());
        try {
            var cancelled = dispatcher.submitWithContext("cancelled row", "SN", null, null, context());
            var remaining = dispatcher.submitWithContext("remaining row", "SN", null, null, context());
            dispatcher.flushNow();
            service.awaitRequestCount(1);

            assertTrue(cancelled.cancel(false), "one row can be cancelled independently");
            assertEquals(0, service.cancelCount(), "remaining row keeps the shared batch request alive");
            service.respond(0, "{\"1\":\"translated remaining\"}");
            assertTrue(clientExecutor.awaitSize(1), "shared batch response is dispatched to the client");
            clientExecutor.runNext();

            assertTrue(cancelled.isCancelled(), "cancelled row stays cancelled");
            assertEquals("translated remaining", remaining.join(), "other row receives its translation");
            assertEquals(1, service.requestCount(), "cancelled row is excluded from missing-entry retries");
            assertEquals(0, service.cancelCount(), "partial cancellation never cancels the shared request");
            assertEquals(0, active.get(), "completed batch releases every activity");

            var allFirst = dispatcher.submitWithContext("all cancel first", "SN", null, null, context());
            var allSecond = dispatcher.submitWithContext("all cancel second", "SN", null, null, context());
            dispatcher.flushNow();
            service.awaitRequestCount(2);
            assertTrue(allFirst.cancel(false), "first row in a second batch can be cancelled");
            assertEquals(0, service.cancelCount(), "second row keeps the second shared request alive");
            assertTrue(allSecond.cancel(false), "last row in the batch can be cancelled");
            service.awaitCancelCount(1);
            assertEquals(1, service.cancelCount(), "all cancelled rows cancel one underlying batch request once");
            service.respond(1, "{\"0\":\"late all-cancel result\"}");
            assertEquals(0, clientExecutor.size(), "late all-cancel response never reaches the client");
            assertEquals(0, active.get(), "all-cancel batch releases both row activities");
        } finally {
            dispatcher.shutdown();
            service.service().shutdown();
        }
    }

    private static void verifyInvalidateAndShutdownCancelFlights() throws Exception {
        QueuedExecutor clientExecutor = new QueuedExecutor();
        FakeService service = new FakeService();
        AtomicInteger active = new AtomicInteger();
        BatchDispatcher dispatcher = dispatcher(service.service(), clientExecutor, new QueuedExecutor(),
                active, new AtomicInteger(), new AtomicInteger());
        try {
            var inFlight = dispatcher.submitWithContext("old flight", "SN", null, null, context());
            dispatcher.flushNow();
            service.awaitRequestCount(1);
            var queued = dispatcher.submitWithContext("queued old entry", "SN", null, null, context());

            dispatcher.invalidateSession();
            assertEquals("old flight", inFlight.join(), "in-flight entry falls back to original on invalidation");
            assertEquals("queued old entry", queued.join(), "queued entry falls back to original on invalidation");
            assertEquals(0, active.get(), "invalidation closes all old-session activities immediately");
            service.awaitCancelCount(1);
            assertEquals(1, service.cancelCount(), "invalidation cancels the active service request");
            service.respond(0, "{\"0\":\"late old translation\"}");
            assertEquals(0, clientExecutor.size(), "late old-session response is discarded before client dispatch");

            var fresh = dispatcher.submitWithContext("fresh session", "SN", null, null, context());
            dispatcher.flushNow();
            service.awaitRequestCount(2);
            service.respond(1, "{\"0\":\"fresh translation\"}");
            assertTrue(clientExecutor.awaitSize(1), "new session response reaches the client");
            clientExecutor.runNext();
            assertEquals("fresh translation", fresh.join(), "new session can dispatch after invalidation");
        } finally {
            dispatcher.shutdown();
            service.service().shutdown();
        }

        FakeService shutdownService = new FakeService();
        AtomicInteger shutdownActive = new AtomicInteger();
        BatchDispatcher shutdownDispatcher = dispatcher(shutdownService.service(),
                new QueuedExecutor(), new QueuedExecutor(), shutdownActive,
                new AtomicInteger(), new AtomicInteger());
        var closing = shutdownDispatcher.submitWithContext("close flight", "SN", null, null, context());
        shutdownDispatcher.flushNow();
        shutdownService.awaitRequestCount(1);
        shutdownDispatcher.shutdown();
        assertEquals("close flight", closing.join(), "shutdown completes active future with original text");
        assertEquals(0, shutdownActive.get(), "shutdown immediately releases activity");
        shutdownService.awaitCancelCount(1);
        assertEquals(1, shutdownService.cancelCount(), "shutdown cancels the active service request");
        shutdownService.service().shutdown();
    }

    private static void verifyMissingRowsAreDistinctFromUnchangedTranslations() throws Exception {
        FakeService service = new FakeService();
        QueuedExecutor clientExecutor = new QueuedExecutor();
        AtomicInteger active = new AtomicInteger();
        BatchDispatcher dispatcher = dispatcher(service.service(), clientExecutor, new QueuedExecutor(),
                active, new AtomicInteger(), new AtomicInteger());
        try {
            var legacy = dispatcher.submitWithContext("missing", "SN", null, null, context());
            var missing = dispatcher.submitForTranslation("missing", "SN", null, context());
            var unchanged = dispatcher.submitForTranslation("unchanged", "SN", null, context());
            var item = dispatcher.submitForItem("missing", "SN", null, null, context());
            dispatcher.flushNow();
            service.awaitRequestCount(1);
            service.respond(0, "{\"2\":\"unchanged\"}");
            assertTrue(clientExecutor.awaitSize(1), "initial response reaches client");
            clientExecutor.runNext();
            assertEquals("unchanged", unchanged.get(5, TimeUnit.SECONDS), "actual model result may equal the source");
            assertTrue(!legacy.isDone() && !missing.isDone(), "missing rows stay pending for the retry");

            service.awaitRequestCount(2);
            service.respond(1, "{}");
            assertTrue(clientExecutor.awaitSize(1), "retry response reaches client");
            clientExecutor.runNext();
            assertEquals("missing", legacy.get(5, TimeUnit.SECONDS), "legacy callers retain original-text fallback");
            assertTrue(missing.isDone() && missing.join() == null, "translation caller receives no result for a missing row");
            assertTrue(item.isDone() && item.join() == null, "missing item row cannot poison the cache");
            var limited = dispatcher.submitForItem("limit", "SN", null, null, context());
            dispatcher.flushNow();
            service.awaitRequestCount(3);
            service.respond(2, "§cHTTP 429");
            assertTrue(clientExecutor.awaitSize(1), "provider error reaches client");
            clientExecutor.runNext();
            assertEquals("§cHTTP 429", limited.handle((value, failure) -> failure.getMessage()).join(), "item errors remain available for tooltip feedback");
            assertEquals(0, active.get(), "exhausted retry releases remaining activities");
        } finally {
            dispatcher.shutdown();
            service.service().shutdown();
        }
    }

    private static void verifyHandleInstallRaceAndRepeatedPermitRelease() throws Exception {
        FakeService racingService = new FakeService();
        racingService.blockHandleReturn();
        AtomicInteger active = new AtomicInteger();
        QueuedExecutor racingClient = new QueuedExecutor();
        BatchDispatcher racingDispatcher = dispatcher(racingService.service(), racingClient,
                new QueuedExecutor(), active, new AtomicInteger(), new AtomicInteger());
        try {
            var racing = racingDispatcher.submitWithContext("race install", "SN", null, null, context());
            racingDispatcher.flushNow();
            racingService.awaitRequestCount(1);
            assertTrue(racing.cancel(false), "future cancels while service handle is being installed");
            assertEquals(0, active.get(), "cancel-before-install releases the flight permit immediately");
            racingService.releaseHandleReturn();
            racingService.awaitCancelCount(1);
            assertEquals(1, racingService.cancelCount(), "late-installed service handle is cancelled once");
            racingService.respond(0, "{\"0\":\"too late\"}");
            assertEquals(0, racingClient.size(), "late result after handle installation race is ignored");
        } finally {
            racingService.releaseHandleReturn();
            racingDispatcher.shutdown();
            racingService.service().shutdown();
        }

        FakeService repeatedService = new FakeService();
        AtomicInteger repeatedActive = new AtomicInteger();
        QueuedExecutor repeatedClient = new QueuedExecutor();
        BatchDispatcher repeated = dispatcher(repeatedService.service(), repeatedClient,
                new QueuedExecutor(), repeatedActive, new AtomicInteger(), new AtomicInteger());
        try {
            for (int i = 0; i < 5; i++) {
                var future = repeated.submitWithContext("cancel " + i, "SN", null, null, context());
                repeated.flushNow();
                repeatedService.awaitRequestCount(i + 1);
                assertTrue(future.cancel(false), "each request can be cancelled before the next one");
                assertEquals(0, repeatedActive.get(), "each cancellation releases its permit");
                repeatedService.awaitCancelCount(i + 1);
            }
            var afterRepeatedCancels = repeated.submitWithContext("after five cancels", "SN", null, null, context());
            repeated.flushNow();
            repeatedService.awaitRequestCount(6);
            repeatedService.respond(5, "{\"0\":\"permit survived\"}");
            assertTrue(repeatedClient.awaitSize(1), "post-cancellation response is dispatched");
            repeatedClient.runNext();
            assertEquals("permit survived", afterRepeatedCancels.get(5, TimeUnit.SECONDS),
                    "request after repeated cancellation proves no permit leaked");
        } finally {
            repeated.shutdown();
            repeatedService.service().shutdown();
        }
    }

    private static void verifyCancelledResponseAndRejectedExecutor() throws Exception {
        FakeService service = new FakeService();
        QueuedExecutor executor = new QueuedExecutor();
        AtomicInteger active = new AtomicInteger();
        AtomicInteger ended = new AtomicInteger();
        BatchDispatcher dispatcher = dispatcher(service.service(), executor, new QueuedExecutor(),
                active, new AtomicInteger(), ended);
        try {
            var future = dispatcher.submitWithContext("Hello", "SN", null, null, context());
            dispatcher.flushNow();
            service.awaitRequest();
            future.cancel(false);
            assertEquals(0, active.get(), "canceled in-flight request immediately releases activity");
            service.awaitCancelCount(1);
            assertEquals(1, service.cancelCount(), "in-flight cancellation cancels its service request");
            service.respond("{\"0\":\"你好\"}");
            assertEquals(0, executor.size(), "late response after cancellation never reaches client executor");
            assertEquals(0, active.get(), "late response does not alter activity count");
            assertEquals(1, ended.get(), "canceled response ends exactly once");
        } finally {
            dispatcher.shutdown();
            service.service().shutdown();
        }

        FakeService rejectedService = new FakeService();
        PipelineConfig config = new PipelineConfig("TEST", 60_000, ignored -> "system", ignored -> null, "test-reject");
        BatchDispatcher rejected = new BatchDispatcher(config, rejectedService.service(),
                command -> { throw new java.util.concurrent.RejectedExecutionException("closed client"); },
                command -> {}, active::incrementAndGet, active::decrementAndGet);
        try {
            var future = rejected.submitWithContext("Hello", "SN", null, null, context());
            rejected.flushNow();
            rejectedService.awaitRequest();
            rejectedService.respond("{\"0\":\"你好\"}");
            assertEquals("Hello", future.get(5, TimeUnit.SECONDS), "rejected executor completes original");
            assertEquals(0, active.get(), "rejected executor releases activity");
        } finally {
            rejected.shutdown();
            rejectedService.service().shutdown();
        }
    }

    private static BatchDispatcher dispatcher(TranslationService service, QueuedExecutor clientExecutor,
            QueuedExecutor progressExecutor, AtomicInteger active,
            AtomicInteger beginCount, AtomicInteger endCount) {
        PipelineConfig config = new PipelineConfig("TEST", 60_000, ignored -> "system", ignored -> null, "test-batch");
        return new BatchDispatcher(config, service, clientExecutor, progressExecutor::execute,
                () -> { beginCount.incrementAndGet(); active.incrementAndGet(); },
                () -> { endCount.incrementAndGet(); active.decrementAndGet(); });
    }

    private static TranslationRequestContext context() {
        return new TranslationRequestContext(
                "key", "https://unused.invalid", "model", "openai", 128, "2023-06-01",
                0.7, false, false, "SN", false, "", "zh_cn", "system", null);
    }

    private static final class FakeService {
        private final FakeRequester requester = new FakeRequester();
        private final TranslationService service = createService(requester);

        TranslationService service() {
            return service;
        }

        private static TranslationService createService(FakeRequester requester) {
            try {
                var constructor = TranslationService.class.getDeclaredConstructor(TranslationRequester.class);
                constructor.setAccessible(true);
                return constructor.newInstance(requester);
            } catch (ReflectiveOperationException e) {
                throw new AssertionError("Could not create offline translation service", e);
            }
        }

        int requestCount() {
            return requester.requestCount.get();
        }

        int cancelCount() {
            return requester.cancelCount.get();
        }

        void awaitRequest() throws InterruptedException {
            requester.awaitRequestCount(1);
        }

        void awaitRequestCount(int count) throws InterruptedException {
            requester.awaitRequestCount(count);
        }

        void blockHandleReturn() {
            requester.blockHandleReturn();
        }

        void releaseHandleReturn() {
            requester.releaseHandleReturn();
        }

        void awaitCancelCount(int expected) throws InterruptedException {
            requester.awaitCancelCount(expected);
        }

        void respond(String translatedText) {
            requester.respond(requester.requestCount.get() - 1, translatedText);
        }

        void respond(int index, String translatedText) {
            requester.respond(index, translatedText);
        }
    }

    private static final class FakeRequester extends TranslationRequester {
        private final AtomicInteger requestCount = new AtomicInteger();
        private final AtomicInteger cancelCount = new AtomicInteger();
        private final List<TranslationCallback> callbacks = new java.util.concurrent.CopyOnWriteArrayList<>();
        private final Object requestMonitor = new Object();
        private final Object cancelMonitor = new Object();
        private volatile CountDownLatch handleReturnRelease = new CountDownLatch(0);

        @Override
        public RequestHandle requestTranslationCancellable(String apiKey, String apiUrl, String model, String providerId,
                int maxTokens, String anthropicVersion, String systemPrompt, String optionalUserPrompt,
                String userContent, String cacheKey, String displayIdentifier,
                double temperature, boolean structuredOutput, boolean debugMode,
                TranslationCallback callback) {
            callbacks.add(callback);
            requestCount.incrementAndGet();
            synchronized (requestMonitor) { requestMonitor.notifyAll(); }
            CountDownLatch release = handleReturnRelease;
            try {
                if (release.getCount() != 0) release.await();
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new AssertionError(interrupted);
            }
            AtomicBoolean cancelled = new AtomicBoolean();
            return () -> {
                if (!cancelled.compareAndSet(false, true)) return false;
                cancelCount.incrementAndGet();
                synchronized (cancelMonitor) { cancelMonitor.notifyAll(); }
                return true;
            };
        }

        void awaitRequestCount(int expected) throws InterruptedException {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            synchronized (requestMonitor) {
                while (requestCount.get() < expected) {
                    long remaining = deadline - System.nanoTime();
                    if (remaining <= 0) throw new AssertionError("Timed out waiting for fake service request " + expected);
                    TimeUnit.NANOSECONDS.timedWait(requestMonitor, remaining);
                }
            }
        }

        void blockHandleReturn() {
            handleReturnRelease = new CountDownLatch(1);
        }

        void releaseHandleReturn() { handleReturnRelease.countDown(); }

        void awaitCancelCount(int expected) throws InterruptedException {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            synchronized (cancelMonitor) {
                while (cancelCount.get() < expected) {
                    long remaining = deadline - System.nanoTime();
                    if (remaining <= 0) throw new AssertionError("Timed out waiting for cancellation " + expected);
                    TimeUnit.NANOSECONDS.timedWait(cancelMonitor, remaining);
                }
            }
        }

        void respond(int index, String translatedText) {
            if (index < 0 || index >= callbacks.size()) throw new AssertionError("No fake request " + index);
            TranslationCallback savedCallback = callbacks.get(index);
            savedCallback.onTranslationComplete("batch", translatedText, "batch",
                    translatedText.startsWith("§c") ? translatedText : null);
        }
    }

    private static final class QueuedExecutor implements java.util.concurrent.Executor {
        private final Queue<Runnable> tasks = new ArrayDeque<>();

        @Override
        public synchronized void execute(Runnable command) {
            tasks.add(command);
            notifyAll();
        }

        synchronized int size() {
            return tasks.size();
        }

        synchronized boolean awaitSize(int expected) throws InterruptedException {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (tasks.size() < expected) {
                long remaining = deadline - System.nanoTime();
                if (remaining <= 0) return false;
                TimeUnit.NANOSECONDS.timedWait(this, remaining);
            }
            return true;
        }

        void runNext() {
            Runnable task;
            synchronized (this) {
                task = tasks.poll();
            }
            if (task == null) throw new AssertionError("Expected a queued task");
            task.run();
        }
    }

    private static void assertTrue(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }

    private static void assertEquals(Object expected, Object actual, String message) {
        if (!java.util.Objects.equals(expected, actual)) {
            throw new AssertionError(message + ": expected " + expected + ", got " + actual);
        }
    }
}
