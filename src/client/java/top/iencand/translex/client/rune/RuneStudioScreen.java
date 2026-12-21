package top.iencand.translex.client.rune;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.platform.cursor.CursorTypes;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.MultiLineEditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.network.chat.Component;
import net.minecraft.util.StringUtil;
import top.iencand.translex.client.screen.floating.Rect;
import top.iencand.translex.client.screen.floating.RoundButton;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.FileSystems;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;

import static top.iencand.translex.client.screen.floating.RoundButton.Style.*;
import static top.iencand.translex.client.screen.floating.WindowTheme.*;
import static top.iencand.translex.client.screen.floating.WindowVisuals.*;

/** The draft and the last successfully compiled preview belong only to this screen. */
final class RuneStudioScreen extends Screen {
    private final ClientLevel level;
    private final WardrobeScene scene;
    private final boolean zh;
    private RuneDesign preview;
    private MultiLineEditBox editor;
    private RoundButton play, motion, replay, step, save;
    private Rect panel, code, stage, status;
    private String draft, appliedJson, editingId, expectedJson, notice = "";
    private int scale, bytes, noticeColor, revision;
    private boolean rotating, saving;

    RuneStudioScreen(Minecraft mc, String initialJson) {
        this(mc, initialJson, null);
    }

    RuneStudioScreen(Minecraft mc, String initialJson, String editingId) {
        super(Component.literal(chinese(mc) ? "符文工作室" : "Rune Studio"));
        level = mc.level;
        scene = new WardrobeScene(mc);
        zh = chinese(mc);
        draft = initialJson;
        this.editingId = editingId;
        expectedJson = editingId == null ? null : initialJson;
    }

    private static boolean chinese(Minecraft mc) { return mc.getLanguageManager().getSelected().startsWith("zh"); }
    private String tr(String cn, String en) { return zh ? cn : en; }
    private String wardrobe(String key) { return Component.translatable("translex.runes.wardrobe." + key).getString(); }
    private boolean sameWorld() { return minecraft.level == level && minecraft.player != null; }
    @Override public boolean isPauseScreen() { return false; }

    @Override protected void init() {
        boolean first = editor == null;
        double scroll = first ? 0 : editor.scrollAmount();
        rotating = false;
        scale = minecraft.getWindow().getGuiScale() == 1 && width >= 640 && height >= 440 ? 2 : 1;
        int w = Math.clamp(width / scale - 12, 210, 820), h = Math.clamp(height / scale - 12, 142, 500);
        panel = new Rect((width / scale - w) / 2, (height / scale - h) / 2, w, h);
        int x = panel.x() + 9, y = panel.y(), gap = w < 380 ? 5 : 9;
        int bar = h < 240 ? 17 : 20, inner = w - 18, left = (inner - gap) * 56 / 100;
        int top = y + 28 + bar + 4, bottom = y + h - 40 - bar;
        code = new Rect(x, top, left, bottom - top - 4);
        stage = new Rect(x + left + gap, top, inner - left - gap, code.height());
        status = new Rect(x, bottom + bar + 5, inner, 27);
        int tool = Math.min(64, (left - 34) / 2);
        button(new Rect(x + inner - 16, y + 5, 16, 16), "×", QUIET, this::onClose);
        button(new Rect(x + left - 2 * tool - 3, y + 28, tool, bar), tr("粘贴", "Paste"), SECONDARY,
                this::paste).setTooltip(Tooltip.create(Component.literal(tr("用剪贴板内容替换全文并预览", "Replace the draft with clipboard JSON and preview it"))));
        button(new Rect(x + left - tool, y + 28, tool, bar), tr("示例", "Demo"), SECONDARY,
                () -> load(RuneDesigns.EXAMPLE));
        int motionWidth = Math.min(96, stage.width() / 2);
        motion = button(new Rect(stage.x() + stage.width() - motionWidth, y + 28, motionWidth, bar),
                "", SECONDARY, () -> { scene.changeMotion(1); refresh(); });
        motion.setTooltip(Tooltip.create(Component.literal(tr("切换预览动作", "Cycle preview motion"))));
        editor = addRenderableWidget(MultiLineEditBox.builder().setX(x + 2).setY(top + 2)
                .setShowBackground(false).setShowDecorations(false).setTextShadow(false).setTextColor(TEXT)
                .setCursorColor(ACCENT).setPlaceholder(Component.literal(tr("在此输入 JSON", "Enter JSON here")))
                .build(font, left - 4, code.height() - 4, Component.literal("JSON")));
        // Vanilla's character limit truncates before validation, even when replacing a selection.
        // Check the complete UTF-8 draft instead, including normal Ctrl+V insertions.
        Rect actions = new Rect(x, bottom, left, bar);
        button(WardrobeLayout.cell(actions, 0, 2, 3), tr("应用预览", "Apply"), PRIMARY, this::apply)
                .setTooltip(Tooltip.create(Component.literal("Ctrl + Enter")));
        save = button(WardrobeLayout.cell(actions, 1, 2, 3), tr("收藏", "Save"), SECONDARY, this::save);
        Rect transport = new Rect(stage.x(), bottom, stage.width(), bar);
        replay = button(WardrobeLayout.cell(transport, 0, 3, 3), wardrobe("replay"), SECONDARY,
                () -> { scene.restart(); scene.paused = false; refresh(); });
        play = button(WardrobeLayout.cell(transport, 1, 3, 3), "", SECONDARY,
                () -> { scene.paused = !scene.paused; refresh(); });
        step = button(WardrobeLayout.cell(transport, 2, 3, 3), tr("单步", "Step"), SECONDARY, () -> { scene.stepOnce(); refresh(); });
        step.setTooltip(Tooltip.create(Component.literal(tr("暂停并前进一刻", "Pause and advance one tick"))));
        if (first && oversized(draft)) {
            draft = "";
            clearSource();
            message(limitError(), WARNING);
        }
        editor.setValue(draft);
        editor.setScrollAmount(scroll);
        editor.setValueListener(this::edited);
        if (first && notice.isEmpty()) {
            bytes = draft.getBytes(StandardCharsets.UTF_8).length;
            apply();
        }
        refresh();
    }

    private RoundButton button(Rect rect, String label, RoundButton.Style style, Runnable click) {
        var button = new RoundButton(Component.literal(label), style, b -> click.run());
        button.setSize(rect.width(), rect.height());
        button.setX(rect.x());
        button.setY(rect.y());
        return addRenderableWidget(button);
    }

    private void refresh() {
        motion.active = replay.active = play.active = step.active = preview != null;
        play.setMessage(Component.literal(wardrobe(scene.paused ? "play" : "pause")));
        motion.setMessage(Component.literal(wardrobe("motion." + scene.motion().name()) + " ›"));
        save.active = !saving && draft.equals(appliedJson);
        boolean update = updating();
        save.setMessage(Component.literal(update ? tr("更新收藏", "Update") : tr("收藏", "Save")));
        save.setTooltip(Tooltip.create(Component.literal(update
                ? tr("更新当前收藏，保留已有绑定", "Update this design and keep existing bindings")
                : tr("按 name 新建本地收藏，不覆盖同名文件", "Save a new local design without overwriting files"))));
    }

    private boolean updating() {
        return editingId != null && preview != null && draft.equals(appliedJson)
                && editingId.equals(RuneLibrary.id(preview.part(), preview.name()));
    }

    private void clearSource() {
        editingId = null;
        expectedJson = null;
    }

    private void message(String value, int color) {
        notice = value;
        noticeColor = color;
    }

    private String limitError() { return tr("JSON 超出 64 KiB 限制", "JSON exceeds the 64 KiB limit"); }
    private static boolean oversized(String value) {
        return value.length() > RuneDesign.MAX_BYTES || value.getBytes(StandardCharsets.UTF_8).length > RuneDesign.MAX_BYTES;
    }

    private void edited(String value) {
        revision++;
        draft = value;
        bytes = value.getBytes(StandardCharsets.UTF_8).length;
        if (bytes > RuneDesign.MAX_BYTES) message(limitError(), WARNING);
        else message(tr("尚未应用，按 Ctrl + Enter 预览", "Draft changed. Press Ctrl + Enter to preview."), MUTED);
        refresh();
    }

    private void load(String json) {
        if (oversized(json)) { message(limitError(), WARNING); return; }
        clearSource();
        editor.setValue(json);
        editor.setScrollAmount(0);
        apply();
    }

    private void paste() {
        String json = minecraft.keyboardHandler.getClipboard();
        if (json.isBlank()) message(tr("剪贴板为空", "Clipboard is empty"), WARNING);
        else load(json);
    }

    private boolean apply() {
        if (!sameWorld()) return false;
        if (bytes > RuneDesign.MAX_BYTES) { message(limitError(), WARNING); return false; }
        try {
            RuneDesign design = RuneDesign.parse(draft);
            scene.showDesign(design);
            preview = design;
            appliedJson = draft;
            var part = design.part().options;
            message((zh ? part.zh() : part.en()) + "  ·  " + design.duration() + " t  ·  " +
                    design.emitterCount() + tr(" 个发射器", " emitters") + "  ·  " +
                    (updating() ? tr("正在编辑收藏", "Editing saved design") : tr("仅本地预览", "Local preview")), ACCENT);
            refresh();
            return true;
        } catch (IllegalArgumentException error) {
            message(tr("未应用  ·  ", "Not applied  ·  ") + error.getMessage(), WARNING);
            return false;
        }
    }

    private void save() {
        if (saving || !sameWorld() || !draft.equals(appliedJson)) return;
        String id = updating() ? editingId : null;
        String original = expectedJson, json = draft;
        saving = true;
        refresh();
        message(tr("正在收藏…", "Saving…"), MUTED);
        int request = ++revision;
        Thread.startVirtualThread(() -> {
            try {
                var entry = id == null ? RuneLibrary.saveDesign(json) : RuneLibrary.updateDesign(id, original, json);
                String result = id == null ? tr("已收藏  ·  ", "Saved  ·  ") : tr("已更新收藏  ·  ", "Updated  ·  ");
                saved(request, entry.id(), json, result + entry.name(), ACCENT);
            } catch (FileAlreadyExistsException e) {
                saved(request, null, null, tr("已有同名收藏，请修改 name 后再保存", "Name already in use. Change name before saving."), WARNING);
            } catch (IOException | IllegalArgumentException | SecurityException e) {
                saved(request, null, null, id == null
                        ? tr("收藏失败，请检查内容和本地目录", "Save failed. Check the JSON and local library directory.")
                        : tr("更新失败，文件可能已改变，请重新打开收藏", "Update failed. The file may have changed. Reopen the design."), WARNING);
            }
        });
    }

    private void saved(int request, String savedId, String json, String result, int color) {
        minecraft.execute(() -> {
            if (minecraft.gui.screen() != this || !sameWorld()) return;
            // Adopt a new file only while its draft is still current. An in-flight update
            // of the same file still advances the disk baseline if typing has continued.
            if (savedId != null && (request == revision || savedId.equals(editingId))) {
                editingId = savedId;
                expectedJson = json;
            }
            saving = false;
            refresh();
            if (request == revision) message(result, color);
        });
    }

    @Override public void onFilesDrop(List<Path> files) {
        if (!sameWorld()) return;
        int request = ++revision;
        Path file = files.size() == 1 ? files.getFirst() : null;
        if (file == null || file.getFileSystem() != FileSystems.getDefault() || !file.isAbsolute()
                || file.toString().startsWith("\\\\") || file.toString().startsWith("//")
                || file.getFileName() == null || !file.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".json")) {
            message(tr("请拖入一个本地 .json 文件", "Drop one local .json file"), WARNING);
            return;
        }
        message(tr("正在读取…", "Reading…"), MUTED);
        Thread.startVirtualThread(() -> {
            try {
                String json = RuneDesigns.read(file);
                minecraft.execute(() -> { if (current(request)) load(json); });
            } catch (IOException | IllegalArgumentException | SecurityException e) {
                minecraft.execute(() -> {
                    if (current(request)) message(tr("读取失败，请检查本地 JSON 文件和大小限制",
                            "Cannot read the file. Check the local JSON and size limit."), WARNING);
                });
            }
        });
    }

    private boolean current(int request) {
        return revision == request && minecraft.gui.screen() == this && sameWorld();
    }

    @Override public void tick() {
        if (!sameWorld()) { onClose(); return; }
        if (preview != null) scene.tick();
    }

    @Override public boolean keyPressed(KeyEvent event) {
        if (event.hasControlDownWithQuirk() && event.isConfirmation()) { apply(); return true; }
        if (event.isPaste()) {
            if (!editor.isFocused()) { paste(); return true; }
            String clipboard = minecraft.keyboardHandler.getClipboard();
            if (oversized(clipboard) || bytes > RuneDesign.MAX_BYTES) {
                message(limitError(), WARNING);
                return true;
            }
            boolean handled = super.keyPressed(event);
            if (handled && editingId != null && draft.equals(StringUtil.filterText(clipboard, true))) {
                clearSource();
                refresh();
            }
            return handled;
        }
        return super.keyPressed(event);
    }

    private MouseButtonEvent logical(MouseButtonEvent event) {
        return scale == 1 ? event : new MouseButtonEvent(event.x() / scale, event.y() / scale, event.buttonInfo());
    }

    @Override public boolean mouseClicked(MouseButtonEvent event, boolean twice) {
        event = logical(event);
        if (event.button() == InputConstants.MOUSE_BUTTON_LEFT && stage.contains(event.x(), event.y())) {
            clearFocus();
            if (twice) scene.resetView();
            else rotating = true;
            return true;
        }
        return super.mouseClicked(event, twice);
    }

    @Override public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        if (!rotating) return super.mouseDragged(logical(event), dx / scale, dy / scale);
        scene.yaw = (float) ((scene.yaw + dx / scale * 1.55) % 360);
        scene.pitch = Math.clamp((float) (scene.pitch + dy / scale * .9), -24, 82);
        return true;
    }

    @Override public boolean mouseReleased(MouseButtonEvent event) {
        if (rotating && event.button() == InputConstants.MOUSE_BUTTON_LEFT) { rotating = false; return true; }
        return super.mouseReleased(logical(event));
    }

    @Override public boolean mouseScrolled(double x, double y, double dx, double dy) {
        if (!stage.contains(x / scale, y / scale)) return super.mouseScrolled(x / scale, y / scale, dx, dy);
        scene.zoom = Math.clamp((float) (scene.zoom * Math.pow(1.1, dy)), .4f, 2.25f);
        return true;
    }

    @Override public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float partial) {
        if (panel == null || !sameWorld()) return;
        g.pose().pushMatrix();
        try {
            g.pose().scale(scale, scale);
            draw(g, mx / scale, my / scale, partial);
        } finally {
            g.pose().popMatrix();
        }
    }

    private void draw(GuiGraphicsExtractor g, int mx, int my, float partial) {
        int x = code.x(), y = panel.y(), w = panel.width(), h = panel.height();
        round(g, panel.x() + 2, y + 3, w, h, 9, SHADOW);
        round(g, panel.x(), y, w, h, 9, BORDER);
        round(g, panel.x() + 1, y + 1, w - 2, h - 2, 8, 0xF017191D);
        round(g, x, y + 6, 18, 15, 4, ACCENT);
        g.text(font, "{}", x + 4, y + 9, INK, false);
        g.text(font, title, x + 24, y + 9, TEXT, false);
        int hint = x + 34 + font.width(title);
        text(g, font, tr("拖入 .json  ·  Ctrl + Enter 应用", "Drop .json  ·  Ctrl + Enter to apply"),
                hint, y + 9, x + w - 42 - hint, MUTED);
        g.fill(x, y + 24, x + w - 18, y + 25, BORDER);
        int captionY = y + 28 + (motion.getHeight() - 9) / 2;
        int space = code.width() - 2 * Math.min(64, (code.width() - 34) / 2) - 6;
        String size = "JSON   " + bytes + " B";
        g.text(font, font.width(size) <= space ? size : "JSON", x + 1, captionY, MUTED, false);
        text(g, font, preview == null ? tr("预览", "Preview") : preview.name(),
                stage.x(), captionY, motion.getX() - stage.x() - 4, TEXT);
        round(g, x, code.y(), code.width(), code.height(), 5, editor.isFocused() ? ACCENT : BORDER);
        round(g, x + 1, code.y() + 1, code.width() - 2, code.height() - 2, 4, INPUT);
        if (preview != null) {
            RuneWardrobe.drawStage(g, stage, scene, partial, scale);
            String frame = (scene.paused ? "II  " : "") + scene.frame() + " t";
            round(g, stage.x() + 5, stage.y() + 5, font.width(frame) + 10, 14, 4, 0xD411202D);
            g.text(font, frame, stage.x() + 10, stage.y() + 8, ACCENT, false);
            String count = tr("本刻 ", "Emitted ") + scene.emitted() + "/" + LocalRuneParticles.LIMIT;
            int cw = font.width(count);
            if (stage.width() > cw + font.width(frame) + 34) {
                int left = stage.x() + stage.width() - cw - 15;
                round(g, left, stage.y() + 5, cw + 10, 14, 4, 0xD411202D);
                g.text(font, count, left + 5, stage.y() + 8, MUTED, false);
            }
            String rotate = wardrobe("rotate");
            if (stage.height() > 116 && font.width(rotate) < stage.width() - 10 && !rotating)
                g.text(font, rotate, stage.x() + (stage.width() - font.width(rotate)) / 2,
                        stage.y() + stage.height() - 14, 0xFF91ACBA, false);
            if (rotating || stage.contains(mx, my)) g.requestCursor(CursorTypes.RESIZE_ALL);
        } else round(g, stage.x(), stage.y(), stage.width(), stage.height(), 5, INPUT);
        round(g, x, status.y(), status.width(), status.height(), 5, CARD);
        round(g, x + 6, status.y() + 7, 3, 13, 1, noticeColor);
        var lines = font.split(Component.literal(notice), status.width() - 22);
        for (int i = 0; i < Math.min(2, lines.size()); i++)
            g.text(font, lines.get(i), x + 15, status.y() + (lines.size() > 1 ? 4 : 9) + i * 10, noticeColor, false);
        if (lines.size() > 2 && status.contains(mx, my))
            g.setTooltipForNextFrame(font, lines, mx * scale, my * scale);
        super.extractRenderState(g, mx, my, partial);
    }
}
