package top.iencand.translex.client.translate;

import top.iencand.translex.client.config.ModConfig;
import top.iencand.translex.client.translate.model.TranslationFormatRegistry;
import top.iencand.translex.client.web.WebDebugMode;

/**
 * 一项翻译活动提交时固定的请求上下文。
 *
 * <p>该对象只包含会影响 AI 请求构造的配置，不持有可变的 {@link ModConfig} 引用。
 * 批处理窗口等待、配置热重载和网络重试期间都复用同一份上下文。</p>
 */
public record TranslationRequestContext(
        String apiKey,
        String apiUrl,
        String model,
        String providerId,
        int maxTokens,
        String anthropicVersion,
        double temperature,
        boolean structuredOutput,
        boolean debugMode,
        String protocolId,
        boolean tspChecksum,
        String outputMode,
        String targetLanguage,
        String systemPrompt,
        String optionalUserPrompt) {

    public boolean simulated() {
        return debugMode && !canAutoRequest();
    }

    /** Render-driven requests should neither hammer an unconfigured endpoint nor retain preview text. */
    public boolean canAutoRequest() {
        return top.iencand.translex.client.config.LocalSecretStore.isConfigured(apiKey);
    }

    /** 从当前配置复制一份不可变请求上下文。 */
    public static TranslationRequestContext fromConfig(
            ModConfig config,
            String systemPrompt,
            String optionalUserPrompt) {
        return new TranslationRequestContext(
                config.apiKey,
                config.apiUrl,
                config.modelName,
                config.provider,
                config.maxTokens,
                config.anthropicVersion,
                config.temperature,
                config.structuredOutput,
                WebDebugMode.isEnabled(),
                TranslationFormatRegistry.resolveId(config.styleProtocol),
                config.tspChecksum,
                config.outputMode,
                config.targetLanguage,
                systemPrompt,
                optionalUserPrompt);
    }

    /** 使用固定上下文创建一次具体载荷请求。 */
    public TranslationRequest toRequest(
            String userContent,
            String cacheKey,
            String displayIdentifier) {
        return toRequest(userContent, cacheKey, displayIdentifier, systemPrompt);
    }

    /** The per-batch wire prompt never changes the prompt used for cache identity. */
    public TranslationRequest toRequest(String userContent, String cacheKey, String displayIdentifier,
                                        String wirePrompt) {
        return new TranslationRequest(
                apiKey,
                apiUrl,
                model,
                providerId,
                maxTokens,
                anthropicVersion,
                wirePrompt,
                optionalUserPrompt,
                userContent,
                cacheKey,
                displayIdentifier,
                temperature,
                structuredOutput,
                debugMode);
    }
}
