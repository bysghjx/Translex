package top.iencand.translex.client.translate.model;

import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import top.iencand.translex.client.util.TextSnapshot;
import top.iencand.translex.client.util.TooltipKeyUtil;

import java.util.List;

/** One hovered item per render thread. A lookup still consults the live cache on every frame. */
public final class TooltipFrame {
    private static final ThreadLocal<TooltipFrame> LAST = new ThreadLocal<>();
    private final String itemId;
    private final String key;
    private final TextSnapshot[] source;
    private boolean checksum;
    private List<String> values;
    private Component[] display;
    private TextSnapshot[] result;

    private TooltipFrame(String itemId, String key, List<Component> lines) {
        this.itemId = itemId;
        this.key = key;
        this.source = new TextSnapshot[lines.size()];
        for (int i = 0; i < lines.size(); i++) source[i] = new TextSnapshot(lines.get(i));
    }

    public static void clear() { LAST.remove(); }

    static String lookupKey(ItemStack stack, List<Component> lines) {
        String id = TooltipKeyUtil.itemId(stack);
        if (id == null || lines == null || lines.isEmpty()) return null;
        var frame = LAST.get();
        if (frame != null && id.equals(frame.itemId) && frame.matches(lines)) return frame.key;
        clear();
        String key = TooltipKeyUtil.displayKey(id, lines);
        if (key != null && lines.size() <= 64 && lines.stream().noneMatch(java.util.Objects::isNull)) {
            LAST.set(new TooltipFrame(id, key, lines));
        }
        return key;
    }

    private boolean matches(List<Component> lines) {
        if (source.length != lines.size()) return false;
        for (int i = 0; i < source.length; i++) if (!source[i].matches(lines.get(i))) return false;
        return true;
    }

    /** Paragraph wrapping depends on font metrics. Partial and dynamic rows require per-line recovery. */
    static TooltipFrame forDisplay(List<Component> lines, List<String> entries) {
        TooltipFrame frame = LAST.get();
        if (frame == null || entries.size() != lines.size() || !frame.matches(lines)) return null;
        int chars = 0;
        for (String value : entries) {
            if (value == null || value.isEmpty() || (chars += value.length()) > 64 * 1024) return null;
        }
        return frame;
    }

    boolean restore(List<Component> lines, List<String> entries, boolean checksum) {
        if (this.checksum != checksum || values == null || !values.equals(entries)) return false;
        // Other mods can mutate siblings in-place, even if we returned a copy of the root.
        for (int i = 0; i < result.length; i++) if (!result[i].matches(display[i])) return false;
        for (int i = 0; i < display.length; i++) lines.set(i, display[i].copy());
        return true;
    }

    void remember(List<Component> lines, List<String> entries, boolean checksum) {
        this.checksum = checksum;
        this.values = List.copyOf(entries);
        this.display = new Component[lines.size()];
        this.result = new TextSnapshot[lines.size()];
        for (int i = 0; i < display.length; i++) {
            display[i] = lines.get(i).copy();
            result[i] = new TextSnapshot(display[i]);
        }
    }
}
