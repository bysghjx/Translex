package top.iencand.translex.client.translate.screen;

import net.minecraft.network.chat.Component;
import top.iencand.translex.client.translate.cache.BoundedLruMap;

/** One latest rendering per request template, independent of changing numbers/colors. */
public final class ScreenRenderCache {
    private final BoundedLruMap<String, Result> entries;

    private final BoundedLruMap<String, Boolean> outputs;

    public ScreenRenderCache(int capacity) {
        entries = new BoundedLruMap<>(capacity);
        outputs = new BoundedLruMap<>(capacity);
    }

    /** A text collector may delegate to another intercepted render method in the same frame. */
    public synchronized boolean isTranslation(String text) { return outputs.containsKey(text); }

    public synchronized Result get(String requestKey) { return entries.get(requestKey); }

    public synchronized void put(String requestKey, String renderKey, String template, Component component) {
        entries.put(requestKey, new Result(renderKey, template, component));
        outputs.put(component.getString(), true);
    }

    public synchronized int size() { return entries.size(); }

    public record Result(String renderKey, String template, Component component) { }
}
