package top.iencand.translex.client.translate.pipeline;

import top.iencand.translex.client.translate.RequestPriority;

import net.minecraft.network.chat.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import top.iencand.translex.client.config.ModConfig;
import top.iencand.translex.client.translate.TranslationPrompts;
import top.iencand.translex.client.translate.TranslationRequestContext;
import top.iencand.translex.client.translate.TranslationService;
import top.iencand.translex.client.translate.cache.TranslationCacheKey;
import top.iencand.translex.client.translate.cache.TranslationRecord;
import top.iencand.translex.client.translate.cache.TranslationSource;
import top.iencand.translex.client.translate.chat.NpcDialogue;
import top.iencand.translex.client.translate.model.StyledText;
import top.iencand.translex.client.translate.model.TranslationCacheEntry;
import top.iencand.translex.client.translate.ravengard.RavengardMode;
import top.iencand.translex.client.translate.render.ChatRenderer;

/** Tagged speech and Ravengard pages share ordered delivery, with distinct prompts and caches. */
public final class NpcDialoguePipeline {
    private static final Logger LOGGER = LoggerFactory.getLogger("Translex/NpcDialogue");
    private final TranslationService service;
    private final BatchDispatcher dispatcher;
    private final ChatRenderer renderer;
    private final tsp.RecoveryStats stats;
    private final OrderedChatQueue<Component> queue = new OrderedChatQueue<>();

    public NpcDialoguePipeline(TranslationService service, tsp.RecoveryStats stats) {
        this(service, stats, BatchDispatcher.quiet(new PipelineConfig("TL_NPC", 200,
                cfg -> TranslationPrompts.npcDialogueSystemPrompt(cfg.targetLanguage, cfg.properNounMode),
                cfg -> cfg.userChatPrompt, "Translex-Dispatcher-NPC", RequestPriority.NPC), service), new ChatRenderer());
    }

    NpcDialoguePipeline(TranslationService service, tsp.RecoveryStats stats,
                        BatchDispatcher dispatcher, ChatRenderer renderer) {
        this.service = service;
        this.stats = stats;
        this.dispatcher = dispatcher;
        this.renderer = renderer;
    }

    public void resolve(NpcDialogue dialogue) { resolve(dialogue, () -> {}); }

    public void resolve(NpcDialogue dialogue, Runnable onFailure) {
        ModConfig cfg = ModConfig.get();
        boolean page = dialogue.ravengard();
        if (page ? !RavengardMode.isEnabled() : !ModConfig.npcTranslationActive()) return;
        TranslationRequestContext context = page ? TranslationRequestContext.fromConfig(cfg,
                TranslationPrompts.ravengardDialogueSystemPrompt(cfg.targetLanguage, cfg.properNounMode),
                cfg.userChatPrompt) : dispatcher.captureContext();
        String protocol = service.usesTspSyntax(context.protocolId()) ? context.protocolId() : "HYBRID";
        var format = service.formatFor(protocol, context.tspChecksum());
        var styled = StyledText.ofDialogue(dialogue.speech());
        var encoded = format.encode(styled);
        TranslationCacheKey key = TranslationCacheKey.fromRequest(page ? TranslationSource.RAVENGARD_DIALOGUE
                : TranslationSource.NPC_DIALOGUE, encoded.template(), format.id(), context);
        String speech = dialogue.speech().getString();
        String original = dialogue.prefix().getString() + speech;
        String displayId = (page ? "RG_D_" : "NPC_") + Integer.toHexString(key.storageKey().hashCode());
        var publish = queue.reserve(original, component -> {
            if (page ? !RavengardMode.isEnabled() : !ModConfig.npcTranslationActive()) return;
            String visible = component.getString();
            if (visible.isBlank()) {
                onFailure.run();
                return;
            }
            if (visible.equals(speech) || TranslationCacheEntry.isInternalCachePayload(visible)) return;
            renderer.renderResult(original, Component.empty().append(dialogue.prefix()).append(component), displayId);
        });
        if (publish == null) return;
        try {
            var cached = service.findCached(key, context, styled, stats);
            if (cached.hit()) {
                publish.accept(cached.component());
                return;
            }
            dispatcher.submitForTranslation(encoded.template(), format.id(), speech, context,
                            page ? RavengardMode::isEnabled : ModConfig::npcTranslationActive)
                    .whenComplete((translated, error) -> {
                        Component result = null;
                        try {
                            if (page ? !RavengardMode.isEnabled() : !ModConfig.npcTranslationActive()) return;
                            if (error != null || translated == null || translated.isBlank()
                                    || !TranslationRecord.hasSameNumericPlaceholders(encoded.template(), translated)) {
                                return;
                            }
                            var decoded = service.decodeStrictOrFallback(format.id(), context.tspChecksum(),
                                    translated, styled, false, null, stats);
                            if (!decoded.decoded()) return;
                            if (TranslationCacheEntry.isInternalCachePayload(decoded.component().getString())) return;
                            result = decoded.component();
                            if (!context.simulated()) {
                                service.putCached(key, new TranslationCacheEntry(
                                        format.id(), translated, null, context.tspChecksum()));
                            }
                        } catch (RuntimeException failure) {
                            LOGGER.warn("Could not restore NPC dialogue", failure);
                        } finally {
                            publish.accept(result != null ? result : Component.empty());
                        }
                    });
        } catch (RuntimeException failure) {
            publish.accept(Component.empty());
            LOGGER.warn("Could not start NPC translation", failure);
        }
    }

    public void invalidateSession() {
        queue.clear();
        dispatcher.invalidateSession();
    }

    public void shutdown() {
        queue.clear();
        dispatcher.shutdown();
    }
}
