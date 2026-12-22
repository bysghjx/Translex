package top.iencand.translex.client.translate.cache;

import com.google.gson.Gson;
import java.util.List;
import top.iencand.translex.client.config.ModConfig;
import top.iencand.translex.client.translate.TranslationPrompts;
import top.iencand.translex.client.translate.TranslationRequestContext;
import top.iencand.translex.client.translate.model.TranslationFormatRegistry;

/** Translation identity for full-tooltip display entries, without credentials or output destination. */
public record TooltipTranslationContext(String language, String protocol, boolean checksum,
                                        String systemPrompt, String userPrompt) {
    private static final Gson GSON = new Gson();

    public TooltipTranslationContext {
        language = language == null ? "" : language;
        protocol = TranslationFormatRegistry.resolveId(protocol);
        systemPrompt = systemPrompt == null ? "" : systemPrompt;
        userPrompt = userPrompt == null ? "" : userPrompt;
    }

    public static TooltipTranslationContext fromRequest(TranslationRequestContext context) {
        return new TooltipTranslationContext(context.targetLanguage(), context.protocolId(),
                context.tspChecksum(), context.systemPrompt(), context.optionalUserPrompt());
    }

    public static TooltipTranslationContext fromConfig(ModConfig config) {
        String protocol = TranslationFormatRegistry.resolveId(config.styleProtocol);
        String system = TranslationFormatRegistry.usesTspSyntax(protocol)
                ? TranslationPrompts.itemSystemPromptTsp(config.targetLanguage, config.properNounMode)
                : TranslationPrompts.itemSystemPrompt(config.targetLanguage, config.properNounMode);
        return new TooltipTranslationContext(config.targetLanguage, protocol,
                config.tspChecksum, system, config.userItemPrompt);
    }

    public String qualify(String itemKey) {
        // Keep the itemId# prefix so reset-by-item also removes every contextual variant.
        return itemKey + "|translex-tooltip-v1:" + GSON.toJson(
                List.of(language, protocol, checksum, systemPrompt, userPrompt));
    }
}
