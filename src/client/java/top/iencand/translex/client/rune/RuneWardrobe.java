package top.iencand.translex.client.rune;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.platform.cursor.CursorTypes;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import top.iencand.translex.client.config.ModConfig;
import top.iencand.translex.client.keybinding.ModKeybindings;
import top.iencand.translex.client.screen.floating.Rect;
import top.iencand.translex.client.screen.floating.RoundButton;
import top.iencand.translex.client.screen.floating.RoundEditBox;
import top.iencand.translex.client.screen.floating.WindowSize;
import top.iencand.translex.client.screen.floating.WindowState;
import top.iencand.translex.client.screen.floating.WindowStore;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static top.iencand.translex.client.screen.floating.RoundButton.Style.*;
import static top.iencand.translex.client.screen.floating.WindowTheme.*;
import static top.iencand.translex.client.screen.floating.WindowVisuals.*;

/** Large FloatingUI window. All edits and the private 3D viewport are scoped to this screen. */
final class RuneWardrobe extends Screen {
    private static final String UI = "translex.runes.wardrobe.";
    private static final RunePart[] PARTS = RunePart.values();
    private static final String[] FILTERS = {"all", "runes", "lobby", "saved"};
    private final WindowStore store = new WindowStore(FabricLoader.getInstance().getConfigDir()
            .resolve("translex").resolve("rune-wardrobe.properties"));
    private final WardrobeOutfit outfit;
    private final WardrobeScene scene;
    private final net.minecraft.client.multiplayer.ClientLevel level;
    private final boolean zh;
    private final List<WardrobeCard> cards = new ArrayList<>();
    private final List<WardrobeCard> filtered = new ArrayList<>();
    private final List<RoundButton> tabs = new ArrayList<>();
    private final List<RoundButton> controls = new ArrayList<>();
    private WindowState window;
    private WardrobeLayout layout;
    private Rect previousSize;
    private RunePart part;
    private RoundEditBox search;
    private RoundButton close, maximize, filter, clearQuery, clear, save, mode, inherit;
    private WardrobeCard hovered;
    private int first, group, hovering, noticeTicks;
    private String query = "", notice = "", trial, isolated;
    private int noticeColor;
    private boolean moving, scrolling, changed, customGeometry;
    private double grab, wheel;
    private int uiScale = 1;

    // Unifont glyphs are 16px high. At native GUI scale 1, downsampling them to 8px
    // drops entire strokes. Use a private logical grid; never change the user's global options.
    private void updateScale() {
        uiScale = minecraft.getWindow().getGuiScale() == 1 && width >= 480 && height >= 328 ? 2 : 1;
    }

    private int logicalWidth() { return width / uiScale; }
    private int logicalHeight() { return height / uiScale; }
    private MouseButtonEvent logical(MouseButtonEvent event) {
        return uiScale == 1 ? event : new MouseButtonEvent(event.x() / uiScale, event.y() / uiScale, event.buttonInfo());
    }

    static void shortcut(Minecraft mc) {
        boolean pressed = false;
        while (ModKeybindings.RUNE_WARDROBE.consumeClick()) pressed = true;
        if (!pressed || mc.gui.screen() != null || mc.player == null) return;
        if (SkyBlockRunes.inSkyBlock(mc)) open(mc, null);
        else mc.player.sendSystemMessage(Component.translatable("translex.runes.need_skyblock"));
    }

    static void open(Minecraft mc, RunePart part) {
        if (!SkyBlockRunes.inSkyBlock(mc)) return;
        SkyBlockRunes.stopPreview();
        mc.gui.setScreen(new RuneWardrobe(mc, part));
    }

    private RuneWardrobe(Minecraft mc, RunePart requested) {
        super(Component.translatable("translex.runes.wardrobe"));
        level = mc.level;
        zh = mc.getLanguageManager().getSelected().startsWith("zh");
        outfit = new WardrobeOutfit(mc);
        scene = new WardrobeScene(mc);
        part = requested == null ? outfit.first() : requested;
        dress();
    }

    private void dress() {
        var target = outfit.target(part);
        scene.dress(part, target.stack(), outfit.heldArmor(part));
        isolated = null;
        trial = "off".equals(outfit.selection(part)) && !outfit.bound(part)
                ? part.values.get(1) : null;
        scene.show(displayed());
    }

    private String displayed() {
        return isolated != null ? isolated : trial != null ? trial : outfit.selection(part);
    }

    private String tr(String key) { return Component.translatable(UI + key).getString(); }
    private static Component modeText(ModConfig.OwnRuneMode mode) {
        return Component.translatable("translex.runes.mode." + mode.name());
    }

    @Override public boolean isPauseScreen() { return false; }

    @Override protected void init() {
        updateScale();
        if (window == null) {
            window = WindowSize.LARGE.create(logicalWidth(), logicalHeight());
            var saved = store.load().get("wardrobe");
            if (saved != null) {
                window.setBounds(saved);
                customGeometry = true;
            }
        }
        rebuild();
    }

    private RoundButton button(String text, RoundButton.Style style, String tip, Runnable action) {
        var b = new RoundButton(Component.literal(text), style, unused -> action.run());
        if (tip != null) b.setTooltip(Tooltip.create(Component.translatable(UI + tip)));
        return addRenderableWidget(b);
    }

    private void rebuild() {
        clearFocus();
        clearWidgets();
        cards.clear();
        controls.clear();
        tabs.clear();
        hovered = null;
        hovering = 0;
        close = button("×", QUIET, "close", this::onClose);
        maximize = button("□", QUIET, "maximize", this::maximize);
        for (var slot : PARTS) {
            String label = zh ? slot.options.zh() : slot.options.en();
            var tab = button(label, TAB, null, () -> changePart(slot)).selected(slot == part);
            var target = outfit.target(slot);
            tab.setTooltip(Tooltip.create(Component.literal(label + " · " + (target.item() == null
                    ? tr("demo") : target.item().label()))));
            tabs.add(tab);
        }
        controls.add(button(tr("replay"), SECONDARY, "replay_tip", () -> {
            scene.paused = false;
            scene.restart();
            refresh();
        }));
        controls.add(button("", SECONDARY, "pause_tip", () -> { scene.paused = !scene.paused; refresh(); position(); }));
        controls.add(button(tr("turn"), SECONDARY, "turn_tip", () -> scene.yaw += 180));
        controls.add(button("", SECONDARY, "walk_tip", () -> changeMotion(1)));
        search = addRenderableWidget(new RoundEditBox(font, 0, 0, 120, 18, Component.translatable(UI + "search")));
        search.setMaxLength(48);
        search.setHint(Component.translatable(UI + "search"));
        search.setValue(query);
        search.setResponder(value -> { query = value; first = 0; filter(); });
        clearQuery = button("×", SECONDARY, "clear_search", () -> {
            group = 0;
            search.setValue("");
            clearFocus();
        });
        filter = button("", SECONDARY, "filter_tip", () -> {
            group = (group + 1) % FILTERS.length;
            first = 0;
            filter();
        });
        mode = button("", SECONDARY, "mode_tip", () -> {
            var values = ModConfig.OwnRuneMode.values();
            outfit.mode(values[(outfit.mode().ordinal() + 1) % values.length]);
            refresh();
            message(modeText(outfit.mode()).getString(), ACCENT);
        });
        clear = button(tr("off"), SECONDARY, "off_tip", () -> select("off", false));
        inherit = button(tr("inherit"), SECONDARY, "inherit_tip", () -> {
            outfit.unbind(part);
            resetDisplay();
        });
        save = button(tr("save"), PRIMARY, "save_tip", this::save);
        for (var entry : part.choices()) {
            String id = entry.value();
            if ("off".equals(id)) continue;
            cards.add(addRenderableWidget(new WardrobeCard(entry, zh, () -> selected(id), () -> select(id, false))));
        }
        filter();
    }

    private void changePart(RunePart next) {
        if (next == part) return;
        part = next;
        first = group = noticeTicks = 0;
        query = "";
        dress();
        rebuild();
    }

    private boolean selected(String id) { return RunePart.layers(outfit.selection(part)).contains(id); }

    private void select(String id, boolean solo) {
        String old = outfit.selection(part);
        if (!solo && !"off".equals(id) && !selected(id) && RunePart.layers(old).size() >= RunePart.MAX_LAYERS) {
            message(tr("full"), WARNING);
            return;
        }
        outfit.set(part, solo ? id : part.toggle(old, id));
        resetDisplay();
    }

    private void resetDisplay() {
        noticeTicks = 0;
        isolated = trial = null;
        hovering = -10000;
        scene.show(displayed());
        refresh();
    }

    private void refresh() {
        controls.get(1).setMessage(Component.literal(tr(scene.paused ? "play" : "pause")));
        controls.get(3).selected(scene.motion() != WardrobeScene.Motion.IDLE);
        mode.setMessage(modeText(outfit.mode()));
        inherit.active = outfit.bound(part);
        clear.active = !"off".equals(displayed()) || !outfit.bound(part);
        save.active = outfit.dirty();
        save.setMessage(Component.literal(tr(outfit.target(part).bindable() ? "save" : outfit.dirty() ? "other_edits" : "demo")));
    }

    private String motionLabel() { return tr("motion." + scene.motion().name()); }

    private void changeMotion(int direction) {
        scene.changeMotion(direction);
        refresh();
        position();
        message(motionLabel(), ACCENT);
    }

    private void filter() {
        String match = query.strip().toLowerCase(Locale.ROOT);
        filtered.clear();
        for (var card : cards) {
            var c = card.choice;
            int category = c.value().startsWith("saved.") ? 3 : c.value().startsWith("lobby_") ? 2 : 1;
            if ((group == 0 || category == group) && (match.isEmpty()
                    || c.en().toLowerCase(Locale.ROOT).contains(match)
                    || c.zh().toLowerCase(Locale.ROOT).contains(match) || c.value().contains(match))) filtered.add(card);
        }
        filter.setMessage(Component.literal(tr(!match.isEmpty() && group == 0 ? "results" : FILTERS[group]) + " " + filtered.size()));
        refresh();
        position();
    }

    private void save() {
        if (!outfit.dirty()) return;
        if (!SkyBlockRunes.inSkyBlock(minecraft) || minecraft.level != level) { onClose(); return; }
        boolean original = outfit.pendingOriginal();
        var result = outfit.save();
        if (result.saved()) {
            resetDisplay();
            message(tr(original ? "saved_paused" : "saved_ok"), original ? WARNING : ACCENT);
        } else message(tr("conflict".equals(result.error()) ? "conflict" : "save_failed"), WARNING);
    }

    private void message(String text, int color) {
        notice = text;
        noticeColor = color;
        noticeTicks = 52;
    }

    private static void place(AbstractWidget widget, Rect box) {
        widget.setSize(Math.max(1, box.width()), Math.max(1, box.height()));
        widget.setX(box.x());
        widget.setY(box.y());
    }

    @Override protected void repositionElements() {
        updateScale();
        if (window != null) {
            window.end();
            moving = scrolling = false;
            if (previousSize != null) window.setBounds(maxBounds());
            else if (!customGeometry) window.setBounds(WindowSize.LARGE.defaultBounds(logicalWidth(), logicalHeight()));
            position();
        }
    }

    private void position() {
        Rect r = window.bounds(logicalWidth(), logicalHeight());
        layout = WardrobeLayout.of(r);
        place(close, new Rect(r.x() + r.width() - 29, r.y() + 6, 16, 16));
        place(maximize, new Rect(r.x() + r.width() - 47, r.y() + 6, 16, 16));
        for (int i = 0; i < tabs.size(); i++) {
            var cell = WardrobeLayout.cell(layout.tabs(), i, tabs.size(), 2);
            place(tabs.get(i), cell);
            var slot = PARTS[i];
            String name = zh ? slot.options.zh() : slot.options.en();
            if (font.width(name) > cell.width() - 6) name = zh ? switch (slot) {
                case WEAPON -> "武器"; case FARMING -> "农具"; case HELMET -> "头盔"; default -> name;
            } : switch (slot) {
                case HELMET -> "Head"; case CHEST -> "Chest"; case WEAPON -> "Kills";
                case FARMING -> "Farm"; default -> name;
            };
            tabs.get(i).setMessage(Component.literal(name));
        }
        for (int i = 0; i < controls.size(); i++) {
            var cell = WardrobeLayout.cell(layout.transport(), i, controls.size(), 3);
            place(controls.get(i), cell);
            String name = i == 3 ? motionLabel() : tr(switch (i) {
                case 0 -> "replay"; case 1 -> scene.paused ? "play" : "pause"; default -> "turn"; });
            if (font.width(name) > cell.width() - 5) name = switch (i) {
                case 0 -> "R"; case 1 -> scene.paused ? ">" : "II"; case 2 -> "F"; default -> "W";
            };
            controls.get(i).setMessage(Component.literal(name));
        }
        var box = layout.search();
        int filterWidth = Math.min(box.width() / 2, zh ? 56 : 69);
        clearQuery.visible = !query.isEmpty();
        int searchWidth = Math.max(10, box.width() - filterWidth - 4 - (clearQuery.visible ? box.height() + 3 : 0));
        place(search, new Rect(box.x(), box.y(), searchWidth, box.height()));
        if (clearQuery.visible) place(clearQuery, new Rect(box.x() + searchWidth + 3, box.y(), box.height(), box.height()));
        place(filter, new Rect(box.x() + box.width() - filterWidth, box.y(), filterWidth, box.height()));
        Rect foot = layout.footer();
        int left = layout.stage().width();
        int modeWidth = Math.min(left, Math.max(73, Math.min(119, left * 2 / 3)));
        place(mode, new Rect(foot.x(), foot.y(), modeWidth, foot.height()));
        int right = foot.x() + foot.width();
        int w = Math.max(28, (right - box.x() - 8) / 4);
        place(clear, new Rect(box.x(), foot.y(), w, foot.height()));
        place(inherit, new Rect(box.x() + w + 4, foot.y(), w, foot.height()));
        place(save, new Rect(box.x() + 2 * w + 8, foot.y(), Math.max(10, right - box.x() - 2 * w - 8), foot.height()));
        first = Math.clamp(first, 0, layout.maxRow(filtered.size()));
        for (var card : cards) card.visible = false;
        int start = first * layout.columns();
        for (int i = 0; i < layout.rows() * layout.columns() && start + i < filtered.size(); i++) {
            var card = filtered.get(start + i);
            card.visible = true;
            place(card, layout.card(i));
        }
        if (getFocused() instanceof WardrobeCard card && !card.visible) clearFocus();
    }

    private Rect maxBounds() {
        return new Rect(3, 3, Math.max(1, logicalWidth() - 6), Math.max(1, logicalHeight() - 6));
    }

    private void maximize() {
        if (previousSize == null) {
            previousSize = window.rawBounds();
            window.setBounds(maxBounds());
        } else {
            window.setBounds(customGeometry ? previousSize : WindowSize.LARGE.defaultBounds(logicalWidth(), logicalHeight()));
            previousSize = null;
        }
        changed = true;
        position();
    }

    private void scroll(int row) {
        first = Math.clamp(row, 0, layout.maxRow(filtered.size()));
        position();
    }

    private boolean onScroll(double x, double y) {
        Rect grid = layout.catalogue();
        return layout.maxRow(filtered.size()) > 0 && x >= grid.x() + grid.width() && x < grid.x() + grid.width() + 8
                && y >= grid.y() && y < grid.y() + grid.height();
    }

    private void dragScroll(double y) {
        double track = Math.max(1, layout.catalogue().height() - layout.thumbHeight(filtered.size()));
        scroll((int) Math.round((y - layout.catalogue().y() - grab) / track * layout.maxRow(filtered.size())));
    }

    @Override public boolean mouseScrolled(double x, double y, double dx, double dy) {
        x /= uiScale;
        y /= uiScale;
        if (layout.stage().contains(x, y)) {
            scene.zoom = Math.clamp((float) (scene.zoom * Math.pow(1.1, dy)), .58f, 2.25f);
            return true;
        }
        if (!layout.panel().contains(x, y)) return false;
        wheel -= dy;
        int steps = (int) wheel;
        wheel -= steps;
        if (steps != 0) scroll(first + steps);
        return true;
    }

    @Override public boolean mouseClicked(MouseButtonEvent event, boolean twice) {
        event = logical(event);
        double x = event.x(), y = event.y();
        if (event.button() == InputConstants.MOUSE_BUTTON_RIGHT) {
            for (var card : filtered) if (card.visible && card.isMouseOver(x, y)) {
                select(card.choice.value(), true);
                return true;
            }
        }
        if (event.button() == InputConstants.MOUSE_BUTTON_LEFT) {
            if (close.isMouseOver(x, y) || maximize.isMouseOver(x, y)) return super.mouseClicked(event, twice);
            if (layout.stage().contains(x, y)) {
                clearFocus();
                if (twice) scene.resetView();
                else moving = true;
                return true;
            }
            if (onScroll(x, y)) {
                scrolling = true;
                grab = y - layout.thumbY(first, filtered.size());
                if (grab < 0 || grab > layout.thumbHeight(filtered.size())) grab = layout.thumbHeight(filtered.size()) / 2.0;
                dragScroll(y);
                return true;
            }
            if (window.begin(x, y, logicalWidth(), logicalHeight())) {
                if (twice && window.pointerHandle(x, y, logicalWidth(), logicalHeight()) == WindowState.Handle.MOVE) {
                    window.setBounds(WindowSize.LARGE.defaultBounds(logicalWidth(), logicalHeight()));
                    previousSize = null;
                    customGeometry = false;
                    changed = true;
                    position();
                }
                return true;
            }
        }
        boolean accepted = super.mouseClicked(event, twice);
        if (getFocused() != null && !children().contains(getFocused())) clearFocus();
        return accepted;
    }

    @Override public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        event = logical(event);
        dx /= uiScale;
        dy /= uiScale;
        if (moving) {
            scene.yaw = (float) ((scene.yaw + dx * 1.55) % 360);
            scene.pitch = Math.clamp((float) (scene.pitch + dy * .9), -24, 82);
            return true;
        }
        if (scrolling) { dragScroll(event.y()); return true; }
        if (!window.active()) return super.mouseDragged(event, dx, dy);
        if (window.update(event.x(), event.y(), logicalWidth(), logicalHeight())) {
            previousSize = null;
            customGeometry = true;
            changed = true;
            position();
        }
        return true;
    }

    @Override public boolean mouseReleased(MouseButtonEvent event) {
        event = logical(event);
        if (event.button() == InputConstants.MOUSE_BUTTON_LEFT && (moving || scrolling || window.active())) {
            moving = scrolling = false;
            window.end();
            return true;
        }
        return super.mouseReleased(event);
    }

    @Override public boolean keyPressed(KeyEvent event) {
        if (event.key() == InputConstants.KEY_ESCAPE && search.isFocused()) {
            clearFocus();
            return true;
        }
        if (search.isFocused()) return super.keyPressed(event);
        switch (event.key()) {
            case InputConstants.KEY_PAGEDOWN -> scroll(first + layout.rows());
            case InputConstants.KEY_PAGEUP -> scroll(first - layout.rows());
            case InputConstants.KEY_SPACE -> { scene.paused = !scene.paused; refresh(); position(); }
            case InputConstants.KEY_R -> { scene.paused = false; scene.restart(); refresh(); position(); }
            case InputConstants.KEY_W -> changeMotion(event.hasShiftDown() ? -1 : 1);
            case InputConstants.KEY_F -> scene.yaw += 180;
            default -> { return super.keyPressed(event); }
        }
        return true;
    }

    @Override public void tick() {
        if (minecraft.level != level || minecraft.player == null || !SkyBlockRunes.inSkyBlock(minecraft)) {
            onClose();
            return;
        }
        if (noticeTicks > 0) noticeTicks--;
        if (hovered != null && ++hovering == 9 && !selected(hovered.choice.value()) && !scene.paused) {
            isolated = hovered.choice.value();
            scene.show(isolated);
        }
        scene.tick();
        if (lastMotion != scene.motion()) {
            lastMotion = scene.motion();
            refresh();
            position();
        }
    }

    @Override public void removed() {
        if (window != null && changed) {
            try {
                store.save(customGeometry || previousSize != null ? Map.of("wardrobe", window.rawBounds()) : Map.of());
            } catch (IOException e) {
                top.iencand.translex.client.TranslexClient.LOGGER.warn("Could not save rune wardrobe geometry", e);
            }
        }
        super.removed();
    }

    @Override public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float delta) {
        if (layout == null || minecraft.level != level || minecraft.player == null) return;
        g.pose().pushMatrix();
        try {
            g.pose().scale(uiScale, uiScale);
            drawWindow(g, mx / uiScale, my / uiScale, delta);
        } finally {
            g.pose().popMatrix();
        }
    }

    private void drawWindow(GuiGraphicsExtractor g, int mx, int my, float delta) {
        WardrobeCard next = null;
        for (var card : filtered) if (card.visible && card.isMouseOver(mx, my)) { next = card; break; }
        if (hovered != next) {
            hovered = next;
            hovering = 0;
            if (isolated != null) {
                isolated = null;
                scene.show(displayed());
            }
        }
        var r = layout.panel();
        panel(g, r);
        int x = r.x() + 10, top = r.y() + 9;
        round(g, x, top - 3, 15, 15, 4, ACCENT);
        g.fill(x + 3, top + 1, x + 12, top + 3, INK);
        g.fill(x + 6, top + 3, x + 9, top + 9, INK);
        int tw = Math.min(font.width(title), Math.max(32, r.width() / 3));
        text(g, font, title.getString(), x + 21, top, tw + 1, TEXT);
        var target = outfit.target(part);
        int afterTitle = x + tw + 31;
        int itemSpace = r.x() + r.width() - 52 - afterTitle;
        if (noticeTicks > 0) text(g, font, notice, afterTitle, top, itemSpace, noticeColor);
        else if (target.item() != null) {
            if (itemSpace >= 60) {
                g.item(target.stack(), afterTitle, top - 3);
                itemSpace -= 19;
                afterTitle += 19;
            }
            String id = target.bindable() ? "#" + target.key().substring(target.key().length() - 8) : tr("no_uuid");
            String caption = (target.inHand() ? tr("held") : tr("equipped")) + " " + target.item().name();
            int idSpace = Math.min(font.width(id), itemSpace);
            if (itemSpace - idSpace > 15) text(g, font, caption, afterTitle, top, itemSpace - idSpace - 6, TEXT);
            text(g, font, id, afterTitle + itemSpace - idSpace, top, idSpace, target.bindable() ? ACCENT : WARNING);
        } else text(g, font, tr("empty"), afterTitle, top, itemSpace, MUTED);
        stage(g, mx, my, delta);
        Rect grid = layout.catalogue();
        if (filtered.isEmpty()) {
            text(g, font, tr("nothing"), grid.x() + 3, grid.y() + 8, grid.width() - 5, MUTED);
        } else if (layout.maxRow(filtered.size()) > 0) {
            int sx = grid.x() + grid.width() + 2;
            round(g, sx, grid.y(), 3, grid.height(), 1, BORDER);
            round(g, sx, layout.thumbY(first, filtered.size()), 3, layout.thumbHeight(filtered.size()), 1,
                    scrolling || onScroll(mx, my) ? ACCENT : MUTED);
        }
        var foot = layout.footer();
        int fx = mode.getX() + mode.getWidth() + 5;
        text(g, font, RunePart.layers(outfit.selection(part)).size() + "/4" + (outfit.dirty() ? " *" : ""),
                fx, foot.y() + (foot.height() - 9) / 2, grid.x() - fx - 2, outfit.dirty() ? ACCENT : MUTED);
        super.extractRenderState(g, mx, my, delta);
        var handle = window.pointerHandle(mx, my, logicalWidth(), logicalHeight());
        if (moving || layout.stage().contains(mx, my)) g.requestCursor(CursorTypes.RESIZE_ALL);
        else if (handle != WindowState.Handle.NONE && !close.isMouseOver(mx, my) && !maximize.isMouseOver(mx, my))
            g.requestCursor(switch (handle) {
                case NORTH, SOUTH -> CursorTypes.RESIZE_NS;
                case WEST, EAST -> CursorTypes.RESIZE_EW;
                default -> CursorTypes.RESIZE_ALL;
            });
    }

    private WardrobeScene.Motion lastMotion;

    static void drawStage(GuiGraphicsExtractor g, Rect s, WardrobeScene scene, float partial, int uiScale) {
        int x = s.x(), y = s.y(), w = s.width(), h = s.height();
        round(g, x, y, w, h, 6, 0xFF384C55);
        round(g, x + 1, y + 1, w - 2, h - 2, 5, 0xFF101A24);
        g.enableScissor(x + 2, y + 2, x + w - 2, y + h - 2);
        g.fillGradient(x + 2, y + 2, x + w - 2, y + h - 2, 0xFF203644, 0xFF0E1620);
        for (int i = 0; i < 29; i++) {
            int px = x + 4 + Math.floorMod(313 * i + i * i, Math.max(1, w - 8));
            int py = y + 5 + Math.floorMod(i * 53 + 13, Math.max(1, h - 10));
            g.fill(px, py, px + 1, py + 1, i % 3 == 0 ? 0x6088C9CD : 0x3560808A);
        }
        var viewport = new Rect(x + 2, y + 2, w - 4, h - 4);
        double scale = scene.scale(viewport), angle = Math.toRadians(scene.pitch);
        int floor = (int) Math.round(y + h * .5 + scene.centerY() * scale * Math.cos(angle));
        int radius = (int) Math.min(w * .46, scale * 1.13);
        int depth = Math.max(2, (int) Math.round(radius * Math.abs(Math.sin(angle))));
        for (int i = -depth; i <= depth; i++) {
            int line = (int) (radius * Math.sqrt(Math.max(0, 1 - (double) i * i / (depth * depth))));
            int middle = x + w / 2;
            g.fill(middle - line, floor + i, middle + line + 1, floor + i + 1, 0xFF33505E);
            if (line > 1 && Math.abs(i) < depth) {
                g.fill(middle - line + 1, floor + i, middle + line, floor + i + 1, 0xFF172A34);
                if (Math.abs(i) < depth * .41) {
                    int shadow = (int) (.43 * radius * Math.sqrt(Math.max(0, 1 - 6.25 * i * i / (depth * depth))));
                    g.fill(middle - shadow, floor + i, middle + shadow + 1, floor + i + 1, 0xFF101D2A);
                }
            }
        }
        g.disableScissor();
        scene.draw(g, viewport, partial, uiScale);
        g.nextStratum();
    }

    private void stage(GuiGraphicsExtractor g, int mx, int my, float partial) {
        Rect s = layout.stage();
        int x = s.x(), y = s.y(), w = s.width(), h = s.height();
        drawStage(g, s, scene, partial, uiScale);
        String look = displayed();
        String name;
        if ("off".equals(look)) name = tr("off");
        else {
            var list = RunePart.layers(look);
            var firstChoice = part.choice(list.getFirst());
            name = WardrobeCard.shortName(zh ? firstChoice.zh() : firstChoice.en());
            if (list.size() > 1) name += " +" + (list.size() - 1);
        }
        boolean example = trial != null || isolated != null || !outfit.target(part).bindable();
        if (example) name = tr("demo") + " · " + name;
        else if (scene.paused) name = "II · " + name;
        int label = Math.min(w - 12, font.width(name) + 10);
        round(g, x + 5, y + 5, label, 13, 3, 0xCB0D1820);
        text(g, font, name, x + 10, y + 7, label - 8, example ? 0xFFB0E7F8 : ACCENT);
        String original = outfit.originalEffect(part, zh);
        if (!original.isEmpty()) {
            String[] lines = font.width(original) > w - 18 && h >= 85
                    ? original.split("[，,] *", 2) : new String[]{original};
            int tw = Math.min(w - 18, Math.max(font.width(lines[0]), lines.length > 1 ? font.width(lines[1]) : 0));
            int height = 4 + lines.length * 11;
            round(g, x + (w - tw) / 2 - 5, y + h - height - 4, tw + 10, height, 4, 0xE40D1820);
            for (int i = 0; i < lines.length; i++) {
                int width = Math.min(tw, font.width(lines[i]));
                text(g, font, lines[i], x + (w - width) / 2, y + h - height - 1 + 11 * i, width, 0xFFB6EAD1);
            }
        } else if (h >= 163 && !moving) {
            String hint = scene.motion() == WardrobeScene.Motion.RECORDED
                    ? RuneRecording.actionLabel(scene.action()).getString() : tr("rotate");
            int tw = Math.min(font.width(hint), w - 8);
            text(g, font, hint, x + (w - tw) / 2, y + h - 14, tw, 0xFF91ACBA);
        }
    }
}
