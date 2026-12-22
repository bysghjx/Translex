package top.iencand.translex.client.translate.cache;

import net.minecraft.world.item.ItemStack;
import net.minecraft.network.chat.Component;
import top.iencand.translex.client.translate.ravengard.RavengardTooltipKey;
import top.iencand.translex.client.util.TooltipKeyUtil;

import java.util.List;
import java.util.Map;
import java.util.Collections;
import top.iencand.translex.client.config.ModConfig;

/**
 * 临时工具提示缓存，用于 "temporary" 输出模式。
 * 以纯文本 {@code List<String>} 存储翻译后的物品说明行。
 * 样式在替换时从原始工具提示行中读取，不在此处存储。
 *
 * <p>Ordinary entries are created only by manual requests in this screen.
 * A partial result is displayable but cannot short-circuit the next retry.
 */
public class TemporaryTooltipCache {
    private static long generation;
    private static TooltipTranslationContext currentContext;
    private static String currentMode;

    /** A completion may publish only into the exact display session that submitted it. */
    public record Session(long generation, TooltipTranslationContext context, String outputMode) {}

    public static synchronized void applyConfig(ModConfig config) {
        TooltipTranslationContext context = TooltipTranslationContext.fromConfig(config);
        if (!context.equals(currentContext) || !java.util.Objects.equals(config.outputMode, currentMode)) {
            clear();
            currentContext = context;
            currentMode = config.outputMode;
        }
    }

    public static synchronized Session capture(TooltipTranslationContext context, String mode) {
        applyConfig(ModConfig.get());
        return context.equals(currentContext) && java.util.Objects.equals(mode, currentMode)
                ? new Session(generation, context, mode) : null;
    }

    private static boolean accepts(Session session) {
        applyConfig(ModConfig.get());
        return session != null && session.generation() == generation
                && session.context().equals(currentContext)
                && java.util.Objects.equals(session.outputMode(), currentMode);
    }
    private static final Map<String, List<String>> CACHE = Collections.synchronizedMap(new BoundedLruMap<>(2048));
    private static final Map<String, List<String>> PARTIAL = new BoundedLruMap<>(256);
    private static final Map<String, List<String>> DYNAMIC_CACHE = Collections.synchronizedMap(new BoundedLruMap<>(2048));

    /**
     * 计算物品 + 当前 tooltip 行的组合缓存键。
     * @param stack        物品
     * @param tooltipLines 当前完整 tooltip 行（含第 0 行物品名）
     */
    public static String keyOf(ItemStack stack, List<Component> tooltipLines) {
        return TooltipKeyUtil.buildKey(stack, tooltipLines);
    }

    public static void put(ItemStack stack, List<Component> tooltipLines, List<String> translatedLines) {
        ModConfig config = ModConfig.get();
        put(stack, tooltipLines, translatedLines, capture(TooltipTranslationContext.fromConfig(config), config.outputMode));
    }

    public static synchronized void put(ItemStack stack, List<Component> tooltipLines,
                                        List<String> translatedLines, Session session) {
        putByKey(keyOf(stack, tooltipLines), translatedLines, session, false);
    }

    public static synchronized List<String> peek(ItemStack stack, List<Component> tooltipLines) {
        return peekByKey(keyOf(stack, tooltipLines), false);
    }

    public static synchronized List<String> completed(String key) {
        return peekByKey(key, false);
    }

    public static synchronized List<String> partial(String key) {
        applyConfig(ModConfig.get());
        return PARTIAL.get(key);
    }

    /** null keeps this source line. An empty string is reserved for paragraph continuations. */
    public static synchronized void putPartial(String key, List<String> lines, Session session) {
        if (key == null || !accepts(session) || CACHE.containsKey(key)) return;
        var previous = PARTIAL.get(key);
        var merged = new java.util.ArrayList<>(lines);
        if (previous != null && previous.size() == merged.size()) {
            for (int i = 0; i < merged.size(); i++) {
                if (merged.get(i) == null) merged.set(i, previous.get(i));
            }
        }
        if (merged.stream().anyMatch(line -> line != null && !line.isBlank())) {
            PARTIAL.put(key, Collections.unmodifiableList(merged));
        }
    }

    public static synchronized void discardPartial(String key, Session session) {
        if (accepts(session)) PARTIAL.remove(key);
    }

    public static void remove(ItemStack stack, List<Component> tooltipLines) {
        String key = keyOf(stack, tooltipLines);
        if (key == null) return;
        removeByKey(key);
    }

    /** 计算 Ravengard 动态 Tooltip 的稳定键（数字与颜色变化不会改变键）。 */
    public static String dynamicKeyOf(ItemStack stack, List<Component> tooltipLines) {
        String itemId = TooltipKeyUtil.itemId(stack);
        if (itemId == null) return null;
        java.util.ArrayList<String> lines = new java.util.ArrayList<>();
        if (tooltipLines != null) {
            for (Component line : tooltipLines) {
                lines.add(line == null ? "" : line.getString());
            }
        }
        return "ravengard:" + itemId + "#"
                + RavengardTooltipKey.tooltipHash(lines);
    }

    /** 写入不依赖按 P 激活的 Ravengard 自动 Tooltip 会话缓存。 */
    public static void putDynamic(
            ItemStack stack, List<Component> tooltipLines, List<String> translatedLines) {
        ModConfig config = ModConfig.get();
        putDynamic(stack, tooltipLines, translatedLines, capture(TooltipTranslationContext.fromConfig(config), config.outputMode));
    }

    public static synchronized void putDynamic(ItemStack stack, List<Component> tooltipLines,
                                               List<String> translatedLines, Session session) {
        putByKey(dynamicKeyOf(stack, tooltipLines), translatedLines, session, true);
    }

    /** 查找 Ravengard 自动 Tooltip 缓存。 */
    public static synchronized List<String> peekDynamic(
            ItemStack stack, List<Component> tooltipLines) {
        return peekByKey(dynamicKeyOf(stack, tooltipLines), true);
    }

    static synchronized void putByKey(String key, List<String> lines, Session session, boolean dynamic) {
        if (!accepts(session) || key == null || lines == null || lines.isEmpty()) return;
        if (!dynamic) PARTIAL.remove(key);
        List<String> previous = dynamic ? DYNAMIC_CACHE.get(key) : null;
        if (previous != null && previous.size() == lines.size()) {
            // Separate in-flight batches or a partial disk lookup must not erase completed lines.
            java.util.ArrayList<String> merged = new java.util.ArrayList<>(lines);
            for (int i = 0; i < merged.size(); i++) {
                if (merged.get(i).isEmpty()) merged.set(i, previous.get(i));
            }
            DYNAMIC_CACHE.put(key, List.copyOf(merged));
        } else {
            (dynamic ? DYNAMIC_CACHE : CACHE).put(key, List.copyOf(lines));
        }
    }

    static synchronized List<String> peekByKey(String key, boolean dynamic) {
        applyConfig(ModConfig.get());
        return key == null ? null : (dynamic ? DYNAMIC_CACHE : CACHE).get(key);
    }

    public static void removeDynamic(ItemStack stack, List<Component> tooltipLines) {
        String key = dynamicKeyOf(stack, tooltipLines);
        if (key != null) DYNAMIC_CACHE.remove(key);
    }

    /** 按组合键直接移除（调用方已持有键）。 */
    public static synchronized void removeByKey(String key) {
        if (key == null) return;
        CACHE.remove(key);
        PARTIAL.remove(key);
    }

    public static synchronized void removeByItemId(String itemId) {
        if (itemId == null || itemId.isBlank()) return;
        String prefix = itemId + "#";
        CACHE.keySet().removeIf(k -> k.startsWith(prefix));
        PARTIAL.keySet().removeIf(k -> k.startsWith(prefix));
        DYNAMIC_CACHE.keySet().removeIf(k -> k.startsWith("ravengard:" + prefix));
    }

    public static synchronized void clear() {
        generation++;
        top.iencand.translex.client.translate.model.TooltipFrame.clear();
        CACHE.clear();
        PARTIAL.clear();
        DYNAMIC_CACHE.clear();
    }

    public static synchronized int size() { return CACHE.size() + DYNAMIC_CACHE.size() + PARTIAL.size(); }
}
