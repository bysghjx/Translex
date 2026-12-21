package top.iencand.translex.client.translate.pipeline;

import net.minecraft.network.chat.Component;
import top.iencand.translex.client.config.ModConfig;
import top.iencand.translex.client.translate.cache.BoundedLruMap;
import top.iencand.translex.client.util.TextSnapshot;

import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/** A pending match skips encoding only while the gate says WAIT. It never stops the visibility clock. */
final class LabelRenderCache {
    record Render(TextSnapshot input, String language, String prompt, String nounMode, String protocol,
                  boolean checksum, Component result, String pendingKey) {
        boolean matches(Component original, ModConfig config) {
            return checksum == config.tspChecksum && Objects.equals(language, config.targetLanguage)
                    && Objects.equals(prompt, config.userChatPrompt) && Objects.equals(nounMode, config.properNounMode)
                    && Objects.equals(protocol, config.styleProtocol) && input.matches(original);
        }
    }

    private final Map<UUID, Render> renders;

    LabelRenderCache(int capacity) { renders = new BoundedLruMap<>(capacity); }

    synchronized Render find(UUID id, Component original, ModConfig config) {
        Render render = renders.get(id);
        return render != null && render.matches(original, config) ? render : null;
    }

    Component remember(UUID id, Component original, ModConfig config, Component translated) {
        store(id, original, config, translated, null);
        return translated;
    }

    Component waiting(UUID id, Component original, ModConfig config, String pendingKey) {
        store(id, original, config, null, pendingKey);
        return original;
    }

    private synchronized void store(UUID id, Component original, ModConfig config, Component result, String pendingKey) {
        renders.put(id, new Render(new TextSnapshot(original), config.targetLanguage, config.userChatPrompt,
                config.properNounMode, config.styleProtocol, config.tspChecksum, result, pendingKey));
    }

    synchronized void clear() { renders.clear(); }
}
