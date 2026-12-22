package top.iencand.translex.client.translate;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import top.iencand.translex.client.config.ModConfig;
import net.minecraft.network.chat.Component;
import top.iencand.translex.client.translate.model.StyledText;
import top.iencand.translex.client.translate.model.SnFormat;
import top.iencand.translex.client.translate.model.TspFormat;
import top.iencand.translex.client.translate.model.TranslationCacheEntry;
import top.iencand.translex.client.translate.pipeline.BatchDispatcher;

/**
 * Pure JVM contract test for the request/result service boundary.
 */
public final class TranslationServiceTest {

    private TranslationServiceTest() {
    }

    public static void main(String[] args) {
        FakeRequester requester = new FakeRequester();
        TranslationService service = new TranslationService(requester, new top.iencand.translex.client.translate.cache.TranslationCacheManager());
        injectModConfig();
        AtomicReference<TranslationResult> received = new AtomicReference<>();

        TranslationRequest request = new TranslationRequest(
                "key",
                "https://example.invalid/v1",
                "model",
                "openai",
                128,
                "2023-06-01",
                "system",
                "user prompt",
                "{\"0\":\"Hello\"}",
                "BATCH_1",
                "批_1");

        service.request(request, received::set);
        TranslationResult result = received.get();

        assertTrue(result != null, "service forwards a result");
        assertEquals("BATCH_1", result.cacheKey(), "cache key preserved");
        assertEquals("批_1", result.displayIdentifier(), "display identifier preserved");
        assertEquals("§cfailed", result.translatedText(), "translated text preserved");
        assertTrue(result.isError(), "error prefix recognized");
        assertEquals(request, requester.received, "request fields forwarded as one object");

        TranslationRequest optionalPromptRequest = new TranslationRequest(
                "key", "https://example.invalid/v1", "model",
                "openai", 128, "2023-06-01", "system",
                null, "content", "SAY", "say");
        assertTrue(optionalPromptRequest.optionalUserPrompt() == null,
                "optional user prompt remains nullable");

        AtomicReference<ConnectionTestResult> connectionResult = new AtomicReference<>();
        service.testConnection(
                "key",
                "https://example.invalid/v1",
                "model",
                "openai",
                64,
                "2023-06-01",
                connectionResult::set);
        assertTrue(connectionResult.get() != null, "connection result forwarded");
        assertTrue(connectionResult.get().success(), "connection success preserved");
        assertEquals("connected", connectionResult.get().message(), "connection message preserved");

        var colored = new TranslationResult("key", "§cVictory", "line", "{}", TranslationResult.Status.SUCCESS, -1);
        assertTrue(!colored.isError(), "red text is valid when the provider returned success");
        assertTrue(!new TranslationResult("key", "§eHello", "line", "{}").isRetryNotice(),
                "legacy yellow response with a body is terminal");
        assertTrue(!new TranslationResult("key", "§e[DEBUG]§r text", "line", null).isRetryNotice(),
                "debug text is not progress");
        assertTrue(new TranslationResult("key", "waiting", "line", null,
                TranslationResult.Status.RETRYING, 100).isRetryNotice(), "progress does not require formatting");
        assertTrue(new TranslationResult("key", "plain error", "line", "{}",
                TranslationResult.Status.INVALID_KEY, -1).isError(), "failure does not require formatting");

        verifyProtocolResolution(service);
        verifyBatchProtocolNormalization(service);

        String cacheKey = service.buildCacheKey("  §aDamage:   10  ");
        assertEquals("damage: 10", cacheKey, "cache key normalization is delegated");
        assertTrue(service.cacheManager() != null, "cache manager is exposed for legacy callers");
        long readsBefore = top.iencand.translex.client.web.MetricsCollector.get().getLocalHits();
        long writesBefore = top.iencand.translex.client.web.MetricsCollector.get().getLocalCacheWrites();
        assertTrue(service.getCached(cacheKey) == null, "empty cache misses");
        service.putCached(cacheKey, "伤害：10");
        assertEquals("伤害：10", service.getCached(cacheKey), "cache writes are readable through service");
        assertEquals(readsBefore + 1,
                top.iencand.translex.client.web.MetricsCollector.get().getLocalHits(),
                "local cache read hits are visible in metrics");
        assertEquals(writesBefore + 1,
                top.iencand.translex.client.web.MetricsCollector.get().getLocalCacheWrites(),
                "local cache writes are visible in metrics");
        service.removeCached(cacheKey);
        assertTrue(service.getCached(cacheKey) == null, "cache removal is delegated");

        service.shutdown();

        verifyConcurrentRequestDeduplication();
        verifyDifferentRequestInputsAreNotDeduplicated();

        System.out.println("All TranslationService tests passed.");
    }

    private static void verifyProtocolResolution(TranslationService service) {
        assertEquals("SN", service.canonicalProtocolId(null),
                "protocol null defaults to SN");
        assertEquals("HYBRID", service.canonicalProtocolId("TSP-HYBRID"),
                "legacy HYBRID alias is canonicalized at service boundary");
        assertEquals("SN", service.resolveProtocolId(null),
                "null protocol resolves to the SN fallback");
        assertEquals("SN", service.resolveProtocolId("unknown"),
                "unknown protocol resolves to the SN fallback");
        assertEquals("SN", service.resolveProtocolId("  "),
                "blank protocol resolves to the SN fallback");
        assertEquals("TSP", service.resolveProtocolId("TSP-FULL"),
                "TSP-FULL resolves to canonical TSP");
        assertEquals("HYBRID", service.resolveProtocolId("TSP-HYBRID"),
                "legacy TSP-HYBRID resolves to canonical HYBRID");
        assertTrue(service.isSupportedProtocol("SN"),
                "SN is supported");
        assertTrue(service.isSupportedProtocol("TSP-FULL"),
                "TSP-FULL alias is supported");
        assertTrue(service.isSupportedProtocol("TSP-HYBRID"),
                "TSP-HYBRID alias is supported");
        assertTrue(!service.isSupportedProtocol("unknown"),
                "unknown protocol is unsupported");
        assertTrue(!service.usesTspSyntax("SN"),
                "SN capability is reported by service");
        assertTrue(service.usesTspSyntax("TSP-FULL"),
                "TSP alias capability is reported by service");
        assertTrue(service.formatFor("SN", true) instanceof SnFormat,
                "service resolves SN format");
        assertTrue(service.formatFor("HYBRID", false) instanceof TspFormat,
                "service resolves HYBRID format without active config");
        assertTrue(service.formatFor("unknown", true) instanceof SnFormat,
                "unknown protocol uses the SN format fallback");

        Component original = Component.literal("Red");
        StyledText styled = StyledText.of(original);
        TspFormat tsp = (TspFormat) service.formatFor("TSP", true);
        String encoded = tsp.encode(styled).template();
        String registryHash = tsp.encode(styled).registryHash();
        TranslationService.DecodeResult decoded = service.decodeOrFallback(
                "TSP", true, encoded, styled, false, registryHash, null);
        assertTrue(decoded.decoded(), "service decodes a final TSP result");
        assertEquals("Red", decoded.component().getString(),
                "successful final decode preserves translated text");

        TranslationService.DecodeResult fallback = service.decodeOrFallback(
                "TSP", true, "[[0||Red]]", styled, false, "deadbeef", null);
        assertTrue(!fallback.decoded(), "service reports a failed final decode");
        assertTrue(fallback.component() == original,
                "failed final decode falls back to the original component");

        Component styledOriginal = Component.literal("Red").setStyle(
                net.minecraft.network.chat.Style.EMPTY.withColor(
                        net.minecraft.network.chat.TextColor.fromRgb(0xFF5555)));
        StyledText styledColored = StyledText.of(styledOriginal);
        TranslationService.DecodeResult strictFallback = service.decodeStrictOrFallback(
                "TSP", true, "[[0:dead||Translated]]", styledColored, false, null, null);
        assertTrue(!strictFallback.decoded(),
                "strict decode rejects display-only TSP recovery fallback");
        assertTrue(strictFallback.component() == styledOriginal,
                "strict decode falls back to the original component");

        TranslationCacheEntry cached = new TranslationCacheEntry(
                "TSP", encoded, registryHash, true);
        Component restored = service.restoreCached(
                cached, original, false, false, null);
        assertEquals("Red", restored.getString(),
                "service restores a cached translation with its checksum snapshot");
        Component rejected = service.restoreCached(
                new TranslationCacheEntry("TSP", encoded, "deadbeef", true),
                original, false, false, null);
        assertTrue(rejected == null,
                "service reports a cache miss when registry hash mismatches");
    }

    private static void verifyBatchProtocolNormalization(TranslationService service) {
        assertEquals("SN",
                BatchDispatcher.normalizeProcessingFormat(null, service),
                "batch protocol null falls back to SN");
        assertEquals("TSP",
                BatchDispatcher.normalizeProcessingFormat("TSP-FULL", service),
                "batch protocol keeps the canonical full TSP id");
        assertEquals("HYBRID",
                BatchDispatcher.normalizeProcessingFormat("TSP-HYBRID", service),
                "batch protocol keeps the canonical HYBRID id");
        assertEquals("HYBRID",
                BatchDispatcher.normalizeProcessingFormat("hybrid", service),
                "batch protocol normalization is case insensitive");
    }

    private static void verifyConcurrentRequestDeduplication() {
        FakeRequester requester = new FakeRequester();
        requester.deferResponse = true;
        TranslationService service = new TranslationService(requester);
        TranslationRequest firstRequest = new TranslationRequest(
                "key", "https://example.invalid/v1", "model",
                "openai", 128, "2023-06-01", "system",
                "user prompt", "{\"0\":\"Hello\"}", "ITEM_1", "物品_1");
        TranslationRequest secondRequest = new TranslationRequest(
                "key", "https://example.invalid/v1", "model",
                "openai", 128, "2023-06-01", "system",
                "user prompt", "{\"0\":\"Hello\"}", "CHAT_2", "聊天_2");
        TranslationRequest lateRequest = new TranslationRequest(
                "key", "https://example.invalid/v1", "model",
                "openai", 128, "2023-06-01", "system",
                "user prompt", "{\"0\":\"Hello\"}", "SAY_3", "say_3");

        List<TranslationResult> firstResults = new ArrayList<>();
        List<TranslationResult> secondResults = new ArrayList<>();
        List<TranslationResult> lateResults = new ArrayList<>();
        service.request(firstRequest, firstResults::add);
        service.request(secondRequest, secondResults::add);
        assertEquals(1, requester.requestCount,
                "same AI input shares one underlying request");

        requester.complete("§eRetrying", null);
        assertEquals(1, firstResults.size(), "retry notice is forwarded to first subscriber");
        assertEquals(1, secondResults.size(), "retry notice is forwarded to second subscriber");
        assertTrue(firstResults.get(0).isRetryNotice(), "retry notice keeps existing result contract");

        service.request(lateRequest, lateResults::add);
        assertEquals(1, requester.requestCount,
                "retry progress does not release the in-flight deduplication entry");

        requester.complete("translated", "raw shared response");
        assertEquals(2, firstResults.size(), "first subscriber receives final response");
        assertEquals(2, secondResults.size(), "second subscriber receives final response");
        assertEquals(1, lateResults.size(), "late subscriber receives final response");
        assertEquals("ITEM_1", firstResults.get(1).cacheKey(),
                "first subscriber keeps its cache key");
        assertEquals("物品_1", firstResults.get(1).displayIdentifier(),
                "first subscriber keeps its display identifier");
        assertEquals("CHAT_2", secondResults.get(1).cacheKey(),
                "second subscriber keeps its cache key");
        assertEquals("聊天_2", secondResults.get(1).displayIdentifier(),
                "second subscriber keeps its display identifier");
        assertEquals("SAY_3", lateResults.get(0).cacheKey(),
                "late subscriber keeps its cache key");
        assertEquals("raw shared response", lateResults.get(0).rawResponseBody(),
                "all subscribers receive the shared raw response");

        service.shutdown();

        FakeRequester debugRequester = new FakeRequester();
        debugRequester.responseText = "§e[DEBUG]§r translated";
        TranslationService debugService = new TranslationService(debugRequester);
        AtomicReference<TranslationResult> debugResult = new AtomicReference<>();
        debugService.request(firstRequest, debugResult::set);
        assertEquals("§e[DEBUG]§r translated", debugResult.get().translatedText(),
                "normal §e-prefixed content is not treated as retry progress");
        debugService.shutdown();
    }

    private static void verifyDifferentRequestInputsAreNotDeduplicated() {
        FakeRequester requester = new FakeRequester();
        requester.deferResponse = true;
        TranslationService service = new TranslationService(requester);
        TranslationRequest base = new TranslationRequest(
                "key", "https://example.invalid/v1", "model",
                "openai", 128, "2023-06-01", "system",
                "user prompt", "{\"0\":\"Hello\"}", "BASE", "base");

        service.request(base, ignored -> {});
        service.request(new TranslationRequest(
                "key", "https://example.invalid/v1", "other-model",
                "openai", 128, "2023-06-01", "system",
                "user prompt", "{\"0\":\"Hello\"}", "MODEL", "model"), ignored -> {});
        service.request(new TranslationRequest(
                "key", "https://example.invalid/v1", "model",
                "anthropic", 128, "2023-06-01", "system",
                "user prompt", "{\"0\":\"Hello\"}", "PROVIDER", "provider"), ignored -> {});
        service.request(new TranslationRequest(
                "key", "https://example.invalid/v1", "model",
                "openai", 128, "2023-06-01", "other system",
                "user prompt", "{\"0\":\"Hello\"}", "PROMPT", "prompt"), ignored -> {});
        service.request(new TranslationRequest(
                "key", "https://example.invalid/v1", "model",
                "openai", 128, "2023-06-01", "system",
                "user prompt", "{\"0\":\"Different\"}", "CONTENT", "content"), ignored -> {});
        service.request(new TranslationRequest(
                "key", "https://example.invalid/v1", "model",
                "openai", 128, "2023-06-01", "system",
                "user prompt", "{\"0\":\"Hello\"}", "TEMPERATURE", "temperature",
                0.25, false, false), ignored -> {});
        service.request(new TranslationRequest(
                "key", "https://example.invalid/v1", "model",
                "openai", 128, "2023-06-01", "system",
                "user prompt", "{\"0\":\"Hello\"}", "STRUCTURED", "structured",
                -1.0, true, false), ignored -> {});
        service.request(new TranslationRequest(
                "key", "https://example.invalid/v1", "model",
                "openai", 128, "2023-06-01", "system",
                "user prompt", "{\"0\":\"Hello\"}", "DEBUG", "debug",
                -1.0, false, true), ignored -> {});

        assertEquals(8, requester.requestCount,
                "all AI request construction differences start a new request");
        service.shutdown();
    }

    private static void assertEquals(Object expected, Object actual, String message) {
        if (!java.util.Objects.equals(expected, actual)) {
            throw new AssertionError(message + " (expected=" + expected + ", actual=" + actual + ")");
        }
    }

    private static void assertTrue(boolean value, String message) {
        if (!value) {
            throw new AssertionError(message);
        }
    }

    private static void injectModConfig() {
        try {
            java.lang.reflect.Field field = ModConfig.class.getDeclaredField("instance");
            field.setAccessible(true);
            if (field.get(null) == null) {
                java.lang.reflect.Constructor<ModConfig> constructor = ModConfig.class.getDeclaredConstructor();
                constructor.setAccessible(true);
                ModConfig config = constructor.newInstance();
                config.debug = false;
                field.set(null, config);
            }
        } catch (ReflectiveOperationException exception) {
            throw new AssertionError("Could not prepare ModConfig for cache boundary test", exception);
        }
    }

    private static final class FakeRequester extends TranslationRequester {
        private TranslationRequest received;
        private int requestCount;
        private boolean deferResponse;
        private TranslationCallback pendingCallback;
        private String responseText = "§cfailed";

        @Override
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
            requestCount++;
            received = new TranslationRequest(
                    apiKey, apiUrl, model, providerId, maxTokens, anthropicVersion,
                    systemPrompt, optionalUserPrompt, userContent, cacheKey,
                    displayIdentifier, temperature, structuredOutput, debugMode);
            if (deferResponse) {
                pendingCallback = callback;
                return RequestHandle.NONE;
            }
            callback.onTranslationComplete(cacheKey, responseText, displayIdentifier, "raw");
            return RequestHandle.NONE;
        }

        private void complete(String translatedText, String rawResponseBody) {
            if (pendingCallback == null) {
                throw new AssertionError("No deferred request is available to complete");
            }
            pendingCallback.onTranslationComplete(
                    received.cacheKey(), translatedText, received.displayIdentifier(), rawResponseBody);
        }

        @Override
        public void testConnection(
                String apiKey,
                String apiUrl,
                String model,
                String providerId,
                int maxTokens,
                String anthropicVersion,
                java.util.function.Consumer<TranslationRequester.ConnectionTestResult> callback) {
            callback.accept(new TranslationRequester.ConnectionTestResult(true, "connected"));
        }
    }
}
