package top.iencand.translex.client.translate;

/**
 * Platform-neutral input for one translation request.
 *
 * <p>The request contains only the data needed to build an AI translation
 * call. Minecraft scheduling, rendering, cache policy and protocol handling
 * remain outside this value object.</p>
 */
public record TranslationRequest(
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
        boolean debugMode) {

    /** Outgoing chat is a separate plaintext operation. Never request a simulated or JSON reply. */
    public static TranslationRequest outgoing(top.iencand.translex.client.config.ModConfig config, String message) {
        if (!top.iencand.translex.client.config.LocalSecretStore.isConfigured(config.apiKey)) {
            throw new IllegalArgumentException("Outgoing chat requires a configured provider");
        }
        return new TranslationRequest(config.apiKey, config.apiUrl, config.modelName, config.provider,
                config.maxTokens, config.anthropicVersion, TranslationPrompts.saySystemPrompt(),
                null, message, "SAY", "say", config.temperature, false, false);
    }

    /**
     * 兼容旧测试和外部调用方的构造器。
     *
     * <p>新翻译管线应使用 {@link TranslationRequestContext#toRequest}，避免
     * temperature、structured output 和 debug 状态回读活动配置。</p>
     */
    public TranslationRequest(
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
            String displayIdentifier) {
        this(apiKey, apiUrl, model, providerId, maxTokens, anthropicVersion,
                systemPrompt, optionalUserPrompt, userContent, cacheKey,
                displayIdentifier, -1.0, false, false);
    }
}
