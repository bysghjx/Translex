package top.iencand.translex.client.translate.pipeline;

import top.iencand.translex.client.translate.RequestPriority;

import top.iencand.translex.client.translate.TranslationPrompts;
import top.iencand.translex.client.translate.TranslationService;
import top.iencand.translex.client.translate.bossbar.BossBarTranslationGate;
import top.iencand.translex.client.translate.cache.TranslationSource;

/** Title text only. The server still owns the health bar and its progress. */
public final class BossBarTranslationPipeline extends DynamicLabelPipeline {
    public BossBarTranslationPipeline(TranslationService service, tsp.RecoveryStats stats) {
        super(service, stats, TranslationSource.BOSSBAR_TITLE, new BossBarTranslationGate(),
                new PipelineConfig("TL_BOSS", 900,
                        PipelineConfig.labelPrompt(TranslationPrompts::bossBarSystemPromptTsp),
                        cfg -> cfg.userChatPrompt, "Translex-Dispatcher-BossBar", RequestPriority.VISIBLE));
    }
}
