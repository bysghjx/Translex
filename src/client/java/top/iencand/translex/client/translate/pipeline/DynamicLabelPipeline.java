package top.iencand.translex.client.translate.pipeline;

import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import top.iencand.translex.client.config.ModConfig;
import top.iencand.translex.client.config.LocalSecretStore;
import top.iencand.translex.client.util.TextSnapshot;
import top.iencand.translex.client.translate.TranslatableTextPolicy;
import top.iencand.translex.client.translate.TranslationService;
import top.iencand.translex.client.translate.cache.DynamicLabelGate;
import top.iencand.translex.client.translate.cache.TranslationCacheKey;
import top.iencand.translex.client.translate.cache.TranslationRecord;
import top.iencand.translex.client.translate.cache.TranslationSource;
import top.iencand.translex.client.translate.entity.EntityNameTranslationPolicy;
import top.iencand.translex.client.translate.model.StyledText;
import top.iencand.translex.client.translate.model.TranslationCacheEntry;

import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

/** Shared render path for BossBar titles and non-player entity names. Each source owns its session. */
abstract class DynamicLabelPipeline {
    private static final Pattern STAT_ONLY = Pattern.compile("(?i)\\b(?:lv|lvl|hp|mp|ms|fps|tps)\\b");
    private final TranslationService service;
    private final BatchDispatcher dispatcher;
    private final DynamicLabelGate gate;
    private final LabelRenderCache renders;
    private volatile boolean active;
    private final TranslationSource source;
    private final tsp.RecoveryStats stats;

    DynamicLabelPipeline(TranslationService service, tsp.RecoveryStats stats, TranslationSource source,
                         DynamicLabelGate gate, PipelineConfig config) {
        this.service = Objects.requireNonNull(service, "service");
        this.stats = stats;
        this.source = source;
        this.gate = gate;
        renders = new LabelRenderCache(gate.capacity());
        dispatcher = BatchDispatcher.labels(config, service, source, this::enabled);
    }

    private boolean enabled() {
        return source == TranslationSource.BOSSBAR_TITLE
                ? ModConfig.bossBarTranslationActive() : ModConfig.entityTranslationActive();
    }

    /** A caller explicitly requesting a known label can submit it without waiting for another frame. */
    public final Component resolve(UUID id, Component original) {
        return resolve(id, original, false);
    }

    public final Component resolveVisible(UUID id, Component original) {
        return resolve(id, original, true);
    }

    private Component resolve(UUID id, Component original, boolean renderedFrame) {
        if (id == null || original == null) return original;
        if (!enabled()) {
            if (active) clear();
            return original;
        }
        active = true;
        ModConfig config = ModConfig.get();
        var hot = renders.find(id, original, config);
        if (hot != null) {
            if (hot.result() != null) return hot.result();
            if (gate.probe(hot.pendingKey(), LocalSecretStore.isConfigured(config.apiKey), renderedFrame,
                    renderedFrame ? frameNanos() : 0) == DynamicLabelGate.Probe.WAIT) return original;
        }
        String text = TextSnapshot.text(original);
        if (!TranslatableTextPolicy.hasTranslatableEnglish(text)
                || (source == TranslationSource.ENTITY_NAME && !EntityNameTranslationPolicy.isMeaningfulText(text))) {
            return original;
        }

        StyledText styled = StyledText.ofBossBar(original);
        String label = styled.protectedDocument().plainText();
        if (!styled.numericValues().isEmpty()) label = STAT_ONLY.matcher(label).replaceAll(" ");
        if (!text.equals(label) && !TranslatableTextPolicy.hasTranslatableEnglish(label)) return original;

        var context = dispatcher.captureContext();
        String configured = service.resolveProtocolId(context.protocolId());
        var format = service.formatFor(service.usesTspSyntax(configured) ? configured : "HYBRID", context.tspChecksum());
        var encoded = format.encode(styled);
        var key = TranslationCacheKey.fromRequest(source, encoded.template(), format.id(), context);
        var prepared = key.prepare();
        String cacheKey = prepared.storage();
        String renderKey = String.join("\u0000", styled.numericValues());
        String template = encoded.template();

        Component ready = gate.completed(id, template, cacheKey, renderKey, encoded.registryHash());
        if (ready != null) return renders.remember(id, original, config, ready);
        String previous = gate.translatedTemplate(cacheKey);
        if (previous == null) previous = gate.completedTemplate(id, template, cacheKey, renderKey);
        if (previous != null) {
            var rendered = service.decodeStrictOrFallback(format.id(), context.tspChecksum(), previous,
                    styled, false, null, stats);
            if (rendered.decoded()) {
                gate.storeCompleted(id, template, cacheKey, renderKey, encoded.registryHash(), previous, rendered.component());
                return renders.remember(id, original, config, rendered.component());
            }
        }

        boolean configuredEndpoint = context.canAutoRequest();
        var probe = gate.probe(cacheKey, configuredEndpoint, renderedFrame, renderedFrame ? frameNanos() : 0);
        if (probe == DynamicLabelGate.Probe.WAIT) return renders.waiting(id, original, config, cacheKey);
        if (probe == DynamicLabelGate.Probe.READ_CACHE) {
            var cached = service.findDynamicCached(prepared, context, styled, stats);
            if (cached.hit()) {
                gate.storeCompleted(id, template, cacheKey, renderKey, encoded.registryHash(),
                        cached.template(), cached.component());
                return renders.remember(id, original, config, cached.component());
            }
            if (renderedFrame && configuredEndpoint) {
                gate.observeMiss(cacheKey);
                return renders.waiting(id, original, config, cacheKey);
            }
        }
        if (!configuredEndpoint) {
            gate.unavailable(cacheKey);
            return renders.waiting(id, original, config, cacheKey);
        }
        if (dispatcher.backgroundPaused()) return original;
        if (gate.claim(id, template, cacheKey, renderKey) != DynamicLabelGate.Claim.SUBMIT) return original;
        Object token = gate.requestToken(id);
        dispatcher.submitForTranslation(template, format.id(), text, context,
                () -> gate.needed(token, cacheKey)).whenComplete((translated, error) -> {
            if (!enabled() || error instanceof java.util.concurrent.CancellationException
                    || (translated == null && !gate.needed(token, cacheKey))) {
                gate.discard(token, id, cacheKey);
                return;
            }
            if (error != null || translated == null || translated.isBlank()
                    || !TranslationRecord.hasSameNumericPlaceholders(template, translated)) {
                gate.fail(token, id, template, cacheKey, renderKey);
                return;
            }
            var decoded = service.decodeStrictOrFallback(format.id(), context.tspChecksum(), translated,
                    styled, false, encoded.registryHash(), stats);
            if (!decoded.decoded()) {
                gate.fail(token, id, template, cacheKey, renderKey);
                return;
            }
            synchronized (gate) {
                if (!gate.finishTemplate(token, cacheKey, translated)) return;
                // Updating a slot is conditional on its request still being current. The validated
                // template can also be used by a different UUID or a later turn of a rotating title.
                gate.complete(token, id, template, cacheKey, renderKey, encoded.registryHash(), translated, decoded.component());
                if (source != TranslationSource.BOSSBAR_TITLE || !template.equals(translated)) {
                    service.putCached(key, new TranslationCacheEntry(format.id(), translated, null, key.tspChecksum()));
                }
            }
        });
        return renders.waiting(id, original, config, cacheKey);
    }

    private static long frameNanos() {
        Minecraft mc = Minecraft.getInstance();
        int fps = mc.getFps();
        return Math.max(mc.getFrameTimeNs(), fps > 0 && fps < 10 ? 1_000_000_000L / fps : 0);
    }

    public final void clear() {
        active = false;
        renders.clear();
        gate.clear();
        dispatcher.invalidateSession();
    }

    public final void clearFailures() { gate.clearFailures(); }
    public final int trackedEntries() { return gate.size(); }
    public final void shutdown() {
        renders.clear();
        gate.clear();
        dispatcher.shutdown();
    }
}
