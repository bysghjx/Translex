package top.iencand.translex.client.rune;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.platform.cursor.CursorTypes;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import top.iencand.translex.client.screen.floating.Rect;
import top.iencand.translex.client.screen.floating.RoundButton;
import top.iencand.translex.client.screen.floating.WindowSize;
import top.iencand.translex.client.screen.floating.WindowState;

import static top.iencand.translex.client.screen.floating.RoundButton.Style.*;
import static top.iencand.translex.client.screen.floating.WindowTheme.*;
import static top.iencand.translex.client.screen.floating.WindowVisuals.*;

/** A local, scrub-able view of the most recent recording. The actual player is never moved. */
final class RuneReplayScreen extends Screen {
    private final WardrobeScene scene;
    private final net.minecraft.client.multiplayer.ClientLevel level;
    private final RuneMotion.Action[] phases;
    private WindowState window;
    private Rect panel, stage, timeline;
    private RoundButton play;
    private boolean rotating, seeking;
    private int scale;

    RuneReplayScreen(Minecraft mc, RuneClip clip) {
        super(Component.translatable("translex.runes.motion_replay"));
        level = mc.level;
        scene = new WardrobeScene(mc);
        scene.dress(RunePart.CHEST, mc.player.getMainHandItem(), false);
        scene.replay(clip);
        phases = new RuneMotion.Action[clip.ticks];
        var clock = new RuneMotion.Clock();
        for (int i = 0; i < phases.length; i++) {
            clock.advance(clip.motion.get(i));
            phases[i] = clock.action;
        }
    }

    @Override public boolean isPauseScreen() { return false; }

    private static Component label(String key) {
        return Component.translatable("translex.runes.wardrobe." + key);
    }

    @Override protected void init() {
        scale = minecraft.getWindow().getGuiScale() == 1 && width >= 480 && height >= 328 ? 2 : 1;
        if (window == null) window = WindowSize.LARGE.create(width / scale, height / scale);
        layout();
    }

    private void layout() {
        clearFocus();
        clearWidgets();
        panel = window.bounds(width / scale, height / scale);
        int x = panel.x() + 10, y = panel.y(), w = Math.max(10, panel.width() - 20);
        int bottom = y + panel.height() - 28;
        stage = new Rect(x, y + 30, w, Math.max(8, bottom - y - 50));
        timeline = new Rect(x, bottom - 17, w, 13);
        var band = new Rect(x, bottom, w, 18);
        button(new Rect(x + w - 15, y + 5, 16, 16), Component.literal("×"), this::onClose);
        button(WardrobeLayout.cell(band, 0, 5, 3), label("replay"), this::restart);
        button(WardrobeLayout.cell(band, 1, 5, 3), Component.literal("−1 t"), () -> seek(scene.frame() - 1));
        play = button(WardrobeLayout.cell(band, 2, 5, 3), label(scene.paused ? "play" : "pause"), this::toggle);
        button(WardrobeLayout.cell(band, 3, 5, 3), Component.literal("+1 t"), () -> seek(scene.frame() + 1));
        button(WardrobeLayout.cell(band, 4, 5, 3), label("turn"), () -> scene.yaw += 180);
    }

    private RoundButton button(Rect cell, Component text, Runnable click) {
        var button = new RoundButton(text, SECONDARY, b -> click.run());
        button.setSize(cell.width(), cell.height());
        button.setX(cell.x());
        button.setY(cell.y());
        return addRenderableWidget(button);
    }

    private void restart() { scene.restart(); scene.paused = false; play.setMessage(label("pause")); }
    private void toggle() { scene.paused = !scene.paused; play.setMessage(label(scene.paused ? "play" : "pause")); }
    private void seek(int frame) { scene.seek(frame); play.setMessage(label("play")); }
    private void scrub(double x) {
        seek((int)Math.floor((x - timeline.x()) * phases.length / Math.max(1, timeline.width())));
    }

    @Override public void tick() {
        if (minecraft.level != level || minecraft.player == null || !SkyBlockRunes.onHypixel(minecraft)
                && !SkyBlockRunes.inSkyBlock(minecraft)) { onClose(); return; }
        scene.tick();
    }

    @Override public boolean keyPressed(KeyEvent event) {
        switch (event.key()) {
            case InputConstants.KEY_LEFT -> seek(scene.frame() - 1);
            case InputConstants.KEY_RIGHT -> seek(scene.frame() + 1);
            case InputConstants.KEY_SPACE -> toggle();
            case InputConstants.KEY_R -> restart();
            case InputConstants.KEY_F -> scene.yaw += 180;
            case InputConstants.KEY_HOME -> seek(0);
            case InputConstants.KEY_END -> seek(phases.length - 1);
            default -> { return super.keyPressed(event); }
        }
        return true;
    }

    private MouseButtonEvent logical(MouseButtonEvent event) {
        return scale == 1 ? event : new MouseButtonEvent(event.x() / scale, event.y() / scale, event.buttonInfo());
    }

    @Override public boolean mouseClicked(MouseButtonEvent event, boolean twice) {
        event = logical(event);
        if (event.button() == InputConstants.MOUSE_BUTTON_LEFT) {
            double x = event.x(), y = event.y();
            if (timeline.contains(x, y)) { seeking = true; scrub(x); return true; }
            if (stage.contains(x, y)) {
                if (twice) scene.resetView();
                else rotating = true;
                return true;
            }
            if (super.mouseClicked(event, twice)) return true;
            return window.begin(x, y, width / scale, height / scale);
        }
        return false;
    }

    @Override public boolean mouseReleased(MouseButtonEvent event) {
        if (event.button() == InputConstants.MOUSE_BUTTON_LEFT && (window.active() || rotating || seeking)) {
            rotating = seeking = false;
            window.end();
            return true;
        }
        return super.mouseReleased(logical(event));
    }

    @Override public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        event = logical(event);
        if (seeking) { scrub(event.x()); return true; }
        if (rotating) {
            scene.yaw = (float)((scene.yaw + dx / scale * 1.55) % 360);
            scene.pitch = Math.clamp((float)(scene.pitch + dy / scale * .9), -24, 82);
            return true;
        }
        if (!window.active()) return super.mouseDragged(event, dx / scale, dy / scale);
        if (window.update(event.x(), event.y(), width / scale, height / scale)) layout();
        return true;
    }

    @Override public boolean mouseScrolled(double x, double y, double dx, double dy) {
        if (timeline.contains(x / scale, y / scale)) { seek(scene.frame() + (int)Math.signum(dy)); return true; }
        if (!stage.contains(x / scale, y / scale)) return false;
        scene.zoom = Math.clamp((float)(scene.zoom * Math.pow(1.1, dy)), .4f, 2.25f);
        return true;
    }

    private static int color(RuneMotion.Action phase) {
        return switch (phase) {
            case IDLE -> 0xFF526473;
            case WALK -> 0xFF58A0AC;
            case SPRINT -> ACCENT;
            case CROUCH, SNEAK -> 0xFFBA92EC;
            case RISE, SPRINT_RISE -> 0xFF75C9FF;
            case FALL, SPRINT_FALL -> 0xFF548BCF;
            case LAND -> 0xFFFFBD65;
        };
    }

    @Override public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float partial) {
        if (panel == null || minecraft.level != level || minecraft.player == null) return;
        mx /= scale;
        my /= scale;
        g.pose().pushMatrix();
        try {
            g.pose().scale(scale, scale);
            panel(g, panel);
            int current = scene.frame();
            int hover = timeline.contains(mx, my) ? Math.clamp((mx - timeline.x()) * phases.length / timeline.width(), 0, phases.length - 1) : current;
            String time = (hover + 1) + " / " + phases.length + " t";
            int tx = panel.x() + panel.width() - 34 - font.width(time);
            text(g, font, title.getString(), panel.x() + 11, panel.y() + 9, tx - panel.x() - 16, TEXT);
            g.text(font, time, tx, panel.y() + 9, MUTED, false);
            RuneWardrobe.drawStage(g, stage, scene, partial, scale);
            String action = RuneRecording.actionLabel(phases[hover]).getString();
            round(g, stage.x() + 6, stage.y() + 5, font.width(action) + 19, 15, 4, 0xE711202D);
            round(g, stage.x() + 11, stage.y() + 10, 5, 5, 2, color(phases[hover]));
            g.text(font, action, stage.x() + 20, stage.y() + 8, TEXT, false);
            int x = timeline.x(), y = timeline.y(), w = timeline.width();
            for (int i = 0; i < phases.length; i++) {
                int left = x + w * i / phases.length, right = x + w * (i + 1) / phases.length;
                g.fill(left, y + 4, right, y + 9, color(phases[i]));
            }
            int cursor = x + (int)(w * (current + .5) / phases.length);
            if (hover != current) g.fill(mx, y + 2, mx + 1, y + 11, MUTED);
            round(g, cursor - 1, y, 3, 13, 1, TEXT);
            if (stage.contains(mx, my) || rotating) g.requestCursor(CursorTypes.RESIZE_ALL);
            if (timeline.contains(mx, my) || seeking) g.requestCursor(CursorTypes.RESIZE_EW);
            super.extractRenderState(g, mx, my, partial);
        } finally {
            g.pose().popMatrix();
        }
    }
}
