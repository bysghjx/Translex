package top.iencand.translex.client.screen.floating;

import com.mojang.blaze3d.platform.cursor.CursorTypes;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.fabricmc.loader.api.FabricLoader;
import com.mojang.blaze3d.platform.InputConstants;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import static top.iencand.translex.client.screen.floating.WindowTheme.*;
import static top.iencand.translex.client.screen.floating.WindowVisuals.*;

/** A native screen with the BazaarFill FloatingUI gestures and separate fixed navigation. */
public abstract class FloatingForm extends Screen {
    private final WindowStore store = new WindowStore(FabricLoader.getInstance().getConfigDir()
            .resolve("translex").resolve("window.properties"));
    private final List<RoundButton> tabs = new ArrayList<>();
    private final List<RoundButton> footer = new ArrayList<>();
    private final List<Row> rows = new ArrayList<>();
    private WindowState window;
    private FormLayout layout;
    private boolean layoutChanged;
    private boolean draggingScroll;
    private double thumbOffset;
    private double wheel;
    private int first;

    protected FloatingForm(Component title) { super(title); }

    protected abstract void populate();
    protected abstract String statusText();
    protected abstract int statusColor();
    protected String extraStatus() { return ""; }

    private record Row(String label, List<AbstractWidget> widgets, Supplier<String> note, int color) { }

    protected void tab(Component title, boolean selected, Runnable action) {
        var button = new RoundButton(title, RoundButton.Style.TAB, b -> action.run()).selected(selected);
        button.setTooltip(Tooltip.create(title));
        tabs.add(addRenderableWidget(button));
    }

    protected void footer(RoundButton button) { footer.add(addRenderableWidget(button)); }

    protected void row(AbstractWidget... controls) { row(null, controls); }

    protected void row(String label, AbstractWidget... controls) {
        for (var widget : controls) addRenderableWidget(widget);
        rows.add(new Row(label, List.of(controls), null, TEXT));
    }

    protected void note(Supplier<String> value, int color) {
        rows.add(new Row(null, List.of(), value, color));
    }

    @Override protected void init() {
        if (window == null) {
            window = new WindowState(FormLayout.centered(width, height),
                    FormLayout.MIN_WIDTH, FormLayout.MIN_HEIGHT);
            Rect saved = store.load().get("settings");
            if (saved != null) window.setBounds(saved);
        }
        rebuildForm(false);
    }

    protected final void rebuildForm(boolean resetScroll) {
        clearFocus();
        clearWidgets();
        tabs.clear();
        rows.clear();
        footer.clear();
        wheel = 0;
        if (resetScroll) first = 0;
        populate();
        placeControls();
    }

    @Override protected void repositionElements() {
        if (window == null) return;
        window.end();
        draggingScroll = false;
        placeControls();
    }

    private static void place(AbstractWidget widget, int x, int y, int width, int height) {
        widget.setSize(Math.max(1, width), height);
        widget.setX(x);
        widget.setY(y);
    }

    private void placeBand(List<RoundButton> buttons, int y, int height, int gap) {
        for (int i = 0, count = buttons.size(); i < count; i++) {
            int step = layout.width() + gap;
            int start = step * i / count;
            place(buttons.get(i), layout.left() + start, y, step * (i + 1) / count - start - gap, height);
        }
    }

    private int fieldLabelWidth() { return Math.min(135, layout.contentWidth() * 34 / 100); }

    private void placeControls() {
        layout = FormLayout.of(window.bounds(width, height), rows.size(), first);
        first = layout.first();
        var bounds = layout.panel();
        placeBand(tabs, bounds.y() + 29, 18, 2);
        placeBand(footer, bounds.y() + bounds.height() - 26, 18, 4);
        for (int i = 0; i < rows.size(); i++) {
            Row row = rows.get(i);
            int inset = row.label() == null ? 0 : fieldLabelWidth();
            int groupWidth = layout.contentWidth() - inset + 4;
            for (int j = 0, count = row.widgets().size(); j < count; j++) {
                var widget = row.widgets().get(j);
                widget.visible = layout.visible(i);
                if (!widget.visible && widget.isFocused()) clearFocus();
                int start = j * groupWidth / count;
                place(widget, layout.left() + inset + start, layout.y(i),
                        (j + 1) * groupWidth / count - start - 4, layout.rowHeight());
            }
        }
    }

    private void scroll(int offset) {
        int next = Math.clamp(offset, 0, layout.maxScroll());
        if (first == next) return;
        first = next;
        placeControls();
    }

    @Override public boolean mouseScrolled(double x, double y, double dx, double dy) {
        if (!layout.panel().contains(x, y) || dy == 0 || layout.maxScroll() == 0) return false;
        wheel -= dy;
        int step = (int) wheel;
        wheel -= step;
        scroll(first + step);
        return true;
    }

    @Override public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (event.button() == InputConstants.MOUSE_BUTTON_LEFT) {
            if (layout.onScrollBar(event.x(), event.y())) {
                draggingScroll = true;
                thumbOffset = event.y() - layout.thumbY();
                if (thumbOffset < 0 || thumbOffset >= layout.thumbHeight()) thumbOffset = layout.thumbHeight() / 2.0;
                scroll(layout.positionForThumb(event.y() - thumbOffset));
                return true;
            }
            if (window.begin(event.x(), event.y(), width, height)) {
                if (doubleClick && window.pointerHandle(event.x(), event.y(), width, height) == WindowState.Handle.MOVE) {
                    window.setBounds(FormLayout.centered(width, height));
                    layoutChanged = true;
                    placeControls();
                    saveLayout();
                }
                return true;
            }
        }
        boolean accepted = super.mouseClicked(event, doubleClick);
        if (getFocused() != null && !children().contains(getFocused())) clearFocus();
        return accepted;
    }

    @Override public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        if (draggingScroll) {
            scroll(layout.positionForThumb(event.y() - thumbOffset));
            return true;
        }
        if (!window.active()) return super.mouseDragged(event, dx, dy);
        if (window.update(event.x(), event.y(), width, height)) {
            layoutChanged = true;
            placeControls();
        }
        return true;
    }

    @Override public boolean mouseReleased(MouseButtonEvent event) {
        if (event.button() == InputConstants.MOUSE_BUTTON_LEFT && (window.active() || draggingScroll)) {
            draggingScroll = false;
            window.end();
            saveLayout();
            return true;
        }
        return super.mouseReleased(event);
    }

    private void saveLayout() {
        if (!layoutChanged) return;
        try {
            store.save(Map.of("settings", window.rawBounds()));
            layoutChanged = false;
        } catch (IOException ex) {
            LoggerFactory.getLogger("Translex/Window").warn("Could not save window layout ({})", ex.getClass().getSimpleName());
        }
    }

    @Override public void removed() {
        if (window != null) {
            window.end();
            saveLayout();
        }
        super.removed();
    }

    @Override public boolean keyPressed(KeyEvent event) {
        if (event.key() == InputConstants.KEY_PAGEUP || event.key() == InputConstants.KEY_PAGEDOWN) {
            scroll(first + (event.key() == InputConstants.KEY_PAGEUP ? -layout.perPage() : layout.perPage()));
            return true;
        }
        if (event.key() == InputConstants.KEY_TAB) {
            var controls = children().stream().filter(w -> w instanceof AbstractWidget widget && widget.active).toList();
            int index = controls.indexOf(getFocused());
            if (!controls.isEmpty()) {
                if (index == -1 && event.hasShiftDown()) index = 0;
                var target = controls.get(Math.floorMod(index + (event.hasShiftDown() ? -1 : 1), controls.size()));
                for (int i = 0; i < rows.size(); i++) {
                    if (rows.get(i).widgets().contains(target) && !layout.visible(i)) {
                        scroll(i < first ? i : i - layout.perPage() + 1);
                        break;
                    }
                }
                clearFocus();
                setFocused(target);
                return true;
            }
        }
        return super.keyPressed(event);
    }

    @Override public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
        Rect r = layout.panel();
        panel(g, r);
        int x = layout.left(), y = r.y(), w = layout.width();
        round(g, x, y + 7, 14, 14, 4, ACCENT);
        g.fill(x + 3, y + 10, x + 11, y + 12, INK);
        g.fill(x + 6, y + 12, x + 8, y + 18, INK);
        text(g, font, title.getString(), x + 20, y + 10, w - 22, TEXT);
        String help = Component.translatable("translex.config.window.move").getString();
        int hintWidth = font.width(help);
        if (w - font.width(title) - 38 > hintWidth) {
            text(g, font, help, x + w - hintWidth - 1, y + 10, hintWidth, MUTED);
        }

        for (int i = first; i < Math.min(first + layout.perPage(), rows.size()); i++) {
            Row row = rows.get(i);
            int top = layout.y(i);
            int baseline = top + (layout.rowHeight() - font.lineHeight) / 2;
            if (row.label() != null) {
                text(g, font, row.label(), x + 6, baseline, fieldLabelWidth() - 9, TEXT);
            }
            if (row.note() != null) {
                String note = row.note().get();
                text(g, font, note, x + 7, baseline, layout.contentWidth() - 14, row.color());
                showFullText(g, note, layout.contentWidth() - 14, top, layout.rowHeight(), mouseX, mouseY);
            }
        }
        if (layout.maxScroll() > 0) {
            round(g, x + w - 4, layout.top(), 4, layout.trackHeight(), 2, BORDER);
            round(g, x + w - 4, layout.thumbY(), 4, layout.thumbHeight(), 2,
                    draggingScroll || layout.onScrollBar(mouseX, mouseY) ? ACCENT : MUTED);
        }
        int sy = layout.statusY();
        String status = statusText(), extra = extraStatus();
        int ew = font.width(extra);
        boolean fits = !extra.isBlank() && ew + font.width(status) + 24 < w;
        if (fits) text(g, font, extra, x + w - ew, sy, ew, MUTED);
        int sw = w - 12 - (fits ? ew + 12 : 0);
        round(g, x + 1, sy + 2, 5, 5, 2, statusColor());
        text(g, font, status, x + 10, sy, sw, statusColor());
        showFullText(g, status, sw, sy - 1, 12, mouseX, mouseY);

        super.extractRenderState(g, mouseX, mouseY, delta);
        var handle = window.pointerHandle(mouseX, mouseY, width, height);
        if (handle != WindowState.Handle.NONE) {
            g.requestCursor(switch (handle) {
                case NORTH, SOUTH -> CursorTypes.RESIZE_NS;
                case WEST, EAST -> CursorTypes.RESIZE_EW;
                default -> CursorTypes.RESIZE_ALL;
            });
        }
    }

    private void showFullText(GuiGraphicsExtractor g, String value, int space, int y, int h, int mx, int my) {
        if (my >= y && my < y + h && mx >= layout.left() && mx < layout.left() + layout.contentWidth()
                && font.width(value) > space) {
            g.setTooltipForNextFrame(font, Component.literal(value), mx, my);
        }
    }
}
