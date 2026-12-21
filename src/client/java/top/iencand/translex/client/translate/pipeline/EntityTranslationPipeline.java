package top.iencand.translex.client.translate.pipeline;

import top.iencand.translex.client.translate.RequestPriority;

import top.iencand.translex.client.translate.TranslationPrompts;
import top.iencand.translex.client.translate.TranslationService;
import top.iencand.translex.client.translate.entity.EntityTranslationGate;
import top.iencand.translex.client.translate.cache.TranslationSource;

/** Names already selected for rendering by Minecraft. Player names are filtered by the renderer hook. */
public final class EntityTranslationPipeline extends DynamicLabelPipeline {
    public EntityTranslationPipeline(TranslationService service, tsp.RecoveryStats stats) {
        super(service, stats, TranslationSource.ENTITY_NAME, new EntityTranslationGate(),
                new PipelineConfig("TL_ENTITY", 900,
                        PipelineConfig.labelPrompt(TranslationPrompts::entitySystemPromptTsp),
                        cfg -> cfg.userChatPrompt, "Translex-Dispatcher-Entity", RequestPriority.BACKGROUND));
    }
}
