package top.iencand.translex.client.translate.model;

import net.minecraft.client.gui.Font;
import net.minecraft.world.item.ItemStack;
import top.iencand.translex.client.util.ComponentUtil;
import net.minecraft.network.chat.Component;
import top.iencand.translex.client.translate.TranslationService;
import top.iencand.translex.client.translate.pipeline.RavengardTooltipPipeline;
import top.iencand.translex.client.translate.cache.TemporaryTooltipCache;
import top.iencand.translex.client.cloud.CloudPresetSync;
import top.iencand.translex.client.util.TooltipKeyUtil;
import top.iencand.translex.client.config.ModConfig;
import top.iencand.translex.client.keybinding.ModKeybindings;
import top.iencand.translex.client.translate.cache.TooltipTranslationContext;

import java.util.ArrayList;
import java.util.List;

/**
 * 共享的守卫和缓存查找工具类，供 ScreenTooltipMixin 和 DrawContextTooltipMixin 使用。
 * 读取保存的翻译模板，样式和数值来自当前提示框。
 *
 * <p>缓存查找使用 {@link TooltipKeyUtil} 的名称与说明组合键，
 * 因此调用方必须传入当前完整 tooltip 行以参与哈希计算。
 */
public final class TranslexTooltipContext {

    private TranslexTooltipContext() {}

    private static final ThreadLocal<Boolean> SCREEN_HANDLED = ThreadLocal.withInitial(() -> false);
    // Retain the source only until the container schedules this exact rendered list.
    private record Rendered(List<Component> display, List<Component> source) {}
    private static final ThreadLocal<Rendered> LAST_RENDERED = new ThreadLocal<>();

    public static void rememberSource(List<Component> display, List<Component> source) {
        LAST_RENDERED.set(new Rendered(display, source));
    }

    public static List<Component> takeSource(List<Component> display) {
        Rendered last = LAST_RENDERED.get();
        LAST_RENDERED.remove();
        return last != null && last.display() == display ? last.source() : display;
    }

    public static void markScreenHandled() { SCREEN_HANDLED.set(true); }

    public static boolean consumeScreenHandled() {
        LAST_RENDERED.remove();
        boolean handled = SCREEN_HANDLED.get();
        SCREEN_HANDLED.set(false);
        return handled;
    }

    /**
     * 查找物品的替换文本。
     *
     * @param stack              物品
     * @param mode               输出模式（temporary / permanent / chat）
     * @param currentTooltipLines 当前完整 tooltip 行（含第 0 行物品名），参与组合键哈希
     */
    public static List<String> lookupReplacement(ItemStack stack, String mode, List<Component> currentTooltipLines) {
        if (stack == null || stack.isEmpty() || ModKeybindings.showingOriginal()) return null;
        if (top.iencand.translex.client.translate.ravengard.RavengardMode.isEnabled()
                && top.iencand.translex.client.translate.ravengard.RavengardMode
                .matchesTooltip(currentTooltipLines)) {
            List<String> ready = TemporaryTooltipCache.peekDynamic(stack, currentTooltipLines);
            if (RavengardTooltipPipeline.hasAllEntries(currentTooltipLines, ready)) return ready;
            List<String> persistent =
                    top.iencand.translex.client.listener.ClientStateManager
                            .lookupRavengardTooltip(stack, currentTooltipLines);
            if (persistent != null && !persistent.isEmpty()) {
                TemporaryTooltipCache.putDynamic(stack, currentTooltipLines, persistent);
            }
            return TemporaryTooltipCache.peekDynamic(stack, currentTooltipLines);
        }
        String key = TooltipFrame.lookupKey(stack, currentTooltipLines);
        if (key == null) return null;
        if ("temporary".equals(mode)) {
            List<String> lines = TemporaryTooltipCache.completed(key);
            return lines != null ? lines : TemporaryTooltipCache.partial(key);
        }
        if ("permanent".equals(mode)) {
            List<String> lines = exactPreset(key);
            if (lines != null) return lines;
            List<String> partial = TemporaryTooltipCache.partial(key);
            return partial != null ? partial : legacyDescription(key, currentTooltipLines.size());
        }
        return null;
    }

    public static List<String> exactPreset(String key) {
        ItemPresetLibrary library = ItemPresetLibrary.getInstance();
        List<String> local = library == null ? null : library.getTooltip(
                key, TooltipTranslationContext.fromConfig(ModConfig.get()));
        if (local != null && !local.isEmpty()) return local;
        return CloudPresetSync.find(key, ModConfig.get().targetLanguage);
    }

    public static List<String> legacyDescription(String key, int lineCount) {
        String legacy = TooltipKeyUtil.legacyKey(key);
        if (legacy == null || lineCount < 2) return null;
        List<String> lines = exactPreset(legacy);
        if (lines == null || lines.size() != lineCount) return null;
        // A v1 title has no verifiable source. Leave it untranslated even if its styling matches.
        var copy = new java.util.ArrayList<>(lines);
        copy.set(0, null);
        return copy.stream().anyMatch(s -> s != null && !s.isBlank()) ? copy : null;
    }

    /** A cached key alone cannot confirm a hit. Check every line before short-circuiting the manual key. */
    public static boolean canDisplay(List<Component> source, List<String> entries, boolean checksum) {
        if (entries == null || source.isEmpty() || source.size() != entries.size()) return false;
        for (int i = 0; i < source.size();) {
            String raw = entries.get(i);
            if (raw == null) return false;
            if (raw.isEmpty()) {
                if (!source.get(i).getString().isEmpty()) return false;
                i++;
                continue;
            }
            int end = paragraphEnd(source, entries, i);
            if (restoreRow(raw, join(source, i, end), false, end > i + 1, checksum, false) == null) return false;
            i = end;
        }
        return true;
    }

    /**
     * Both tooltip render paths must interpret empty slots identically. A dynamic line with
     * no translation retains its source, whereas a normal paragraph owns its continuation slots.
     */
    public static boolean applyToLines(Font font, List<Component> lines, List<String> entries,
                                       boolean dynamic, boolean checksum) {
        var frame = dynamic ? null : TooltipFrame.forDisplay(lines, entries);
        if (frame != null && frame.restore(lines, entries, checksum)) return true;
        int restored = 0;
        boolean applied = false;
        for (int i = 0; i < lines.size() && i < entries.size();) {
            String value = entries.get(i);
            if (value == null || value.isEmpty()) {
                i++;
                continue;
            }
            int end = dynamic ? i + 1 : paragraphEnd(lines, entries, i);
            Component original = join(lines, i, end);
            Component decoded = restoreRow(value, original, dynamic, end > i + 1, checksum,
                    !entries.isEmpty() && entries.getFirst() == null);
            if (decoded != null && decoded != original) {
                if (end == i + 1) {
                    lines.set(i, decoded);
                    restored++;
                    applied = true;
                } else {
                    List<Component> wrapped = wrapParagraph(font, decoded, end - i);
                    if (wrapped != null) {
                        for (int j = i; j < end; j++) lines.set(j, wrapped.get(j - i));
                        applied = true;
                    }
                }
            }
            i = end;
        }
        if (frame != null && restored == lines.size()) frame.remember(lines, entries, checksum);
        return applied;
    }

    /** Keep the caller's slot count so trailing text, icons and custom components stay aligned. */
    private static List<Component> wrapParagraph(Font font, Component text, int count) {
        if (font == null) return null;
        try {
            int lo = 50;
            int hi = 400;
            int bestDiff = Integer.MAX_VALUE;
            List<net.minecraft.util.FormattedCharSequence> best = null;
            while (lo <= hi) {
                int width = (lo + hi) / 2;
                var candidate = font.split(text, width);
                int diff = Math.abs(candidate.size() - count);
                if (diff < bestDiff) {
                    bestDiff = diff;
                    best = candidate;
                    if (diff == 0) break;
                }
                if (candidate.size() > count) lo = width + 1;
                else hi = width - 1;
            }
            if (best == null || best.isEmpty()) return null;
            List<Component> result = new ArrayList<>(count);
            for (var line : best) {
                Component part = line == null ? Component.empty() : ComponentUtil.fromFormattedCharSequence(line);
                if (result.size() < count) result.add(part);
                else result.set(count - 1, result.getLast().copy().append(part));
            }
            while (result.size() < count) result.add(Component.empty());
            return result;
        } catch (RuntimeException invalidFontData) {
            return null;
        }
    }

    public static int paragraphEnd(List<Component> source, List<String> entries, int start) {
        int end = start + 1;
        while (end < source.size() && end < entries.size() && "".equals(entries.get(end))
                && !source.get(end).getString().isEmpty()) end++;
        return end;
    }

    public static Component join(List<Component> source, int start, int end) {
        if (end == start + 1) return source.get(start);
        var original = Component.empty().append(source.get(start));
        for (int j = start + 1; j < end; j++) original.append("\n").append(source.get(j));
        return original;
    }

    private static Component restoreRow(String value, Component original, boolean dynamic,
                                        boolean paragraph, boolean checksum, boolean legacy) {
        var entry = TranslationCacheEntry.parse(value);
        if (entry == null) return null;
        boolean useRuns = dynamic || Boolean.TRUE.equals(entry.dynamicNumbers());
        var styled = useRuns ? StyledText.ofDynamicTooltip(original) : StyledText.of(original);
        // Some v1 descriptions wrap an unstyled line in a single s0 span.
        // Only unwrap the exact legacy shape, never unknown IDs in new replies.
        if (legacy && "SN".equals(entry.format()) && entry.sourceTemplate() == null
                && styled.extractionResult().styleMap().isEmpty()
                && entry.template().startsWith("<s0>") && entry.template().endsWith("</s0>")
                && SnProtocolCodec.hasSameStyleTags("<s0></s0>", entry.template())) {
            entry = new TranslationCacheEntry("SN", SnProtocolCodec.stripTags(entry.template()), null);
        }
        return TranslationService.restoreCachedStrict(entry, styled, paragraph, checksum);
    }

    public static Component forChat(List<Component> source, List<String> entries, boolean checksum) {
        return forChat(source, entries, checksum, false);
    }

    public static Component forChat(List<Component> source, List<String> entries, boolean checksum, boolean dynamic) {
        var result = Component.empty();
        for (int i = 0; i < source.size();) {
            String value = i < entries.size() ? entries.get(i) : null;
            int end = !dynamic && value != null && !value.isEmpty() ? paragraphEnd(source, entries, i) : i + 1;
            var original = join(source, i, end);
            var decoded = restoreRow(value, original, dynamic, end > i + 1, checksum,
                    !entries.isEmpty() && entries.getFirst() == null);
            if (i > 0) result.append("\n");
            result.append(decoded == null ? original : decoded);
            i = end;
        }
        return result;
    }
}
