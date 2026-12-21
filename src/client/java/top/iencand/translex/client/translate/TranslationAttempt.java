package top.iencand.translex.client.translate;

import top.iencand.translex.client.translate.provider.AiRequest;
import top.iencand.translex.client.translate.provider.AiResponse;
import top.iencand.translex.client.web.CacheDiagnostics;
import top.iencand.translex.client.web.MetricsCollector;
import top.iencand.translex.client.web.TokenCounter;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.TimeUnit;

/** One HTTP submission and its own response, including status-only retries. */
final class TranslationAttempt {
    private static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("HH:mm:ss");
    private final long started = System.nanoTime();
    private final long promptEstimate;
    private final long payloadEstimate;
    private final String url;
    private final String requestBody;
    private final TranslationCallback callback;
    private final boolean outgoing;
    private final RequestUsage usage;
    private final long waitNanos;

    TranslationAttempt(AiRequest request, String requestBody, boolean outgoing, TranslationCallback callback, long waitNanos) {
        this.usage = outgoing ? RequestUsage.SAY : callback.usage();
        this.waitNanos = waitNanos;
        this.promptEstimate = TokenCounter.estimate(request.systemPrompt()) + TokenCounter.estimate(request.optionalUserPrompt());
        // Minified JSON may contain many entries and no spaces at all.
        String input = request.userContent();
        this.payloadEstimate = Math.max(TokenCounter.estimate(input), input == null ? 0 : (input.length() + 3L) / 4L);
        this.url = request.apiUrl();
        this.requestBody = outgoing ? "[outgoing chat]" : requestBody;
        this.callback = callback;
        this.outgoing = outgoing;
    }

    long estimatedInput() { return promptEstimate + payloadEstimate; }

    void sent(int retry) {
        CacheDiagnostics.get().recordTranslationHttpSend(usage, retry, waitNanos, estimatedInput());
        MetricsCollector.get().recordAiRequestWithTokens(promptEstimate + payloadEstimate);
        callback.onHttpSend(retry);
    }

    void complete(String rawBody, AiResponse reply) {
        long elapsed = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
        var metrics = MetricsCollector.get();
        metrics.recordLatency(elapsed);
        var entry = new MetricsCollector.TraceEntry(LocalTime.now().format(CLOCK), "POST", url,
                reply != null && reply.success(), elapsed, requestBody, outgoing ? "[outgoing chat]" : rawBody);
        entry.estimatedSystemPromptTokens = promptEstimate;
        entry.estimatedPayloadTokens = payloadEstimate;
        entry.estimatedTokens = promptEstimate + payloadEstimate;
        entry.processingFormat = outgoing ? "TEXT" : callback.traceFormat();
        entry.debugLines = outgoing ? null : callback.traceLines();
        if (reply != null && (reply.prompt() > 0 || reply.completion() > 0)) {
            CacheDiagnostics.get().recordActualUsage(usage.source(), reply.total());
            metrics.recordActualTokenUsage(reply.prompt(), reply.completion(), reply.cached(), reply.cacheUsageKnown());
            entry.promptTokens = reply.prompt();
            entry.completionTokens = reply.completion();
            entry.totalTokens = reply.total();
            entry.cachedTokens = reply.cached();
            entry.reasoningTokens = reply.reasoning();
            entry.hasTokenData = true;
        }
        metrics.recordTrace(entry);
    }
}
