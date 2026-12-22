package top.iencand.translex.client.shaft;

import net.minecraft.client.gui.Font;
import net.minecraft.client.Minecraft;
import top.iencand.translex.client.ext.BossBarLayout;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import top.iencand.translex.client.keybinding.ModKeybindings;
import top.iencand.translex.client.screen.floating.WindowVisuals;

import java.util.Locale;

import static top.iencand.translex.client.screen.floating.WindowTheme.*;
import static top.iencand.translex.client.shaft.ShaftConfig.Feature.*;
import static top.iencand.translex.client.util.I18nHelper.translate;

/** Build text at most five times per second, or immediately on selection. No mining work in render callbacks. */
final class ShaftHud {
    private long next;
    private ShaftSession.Notice notice;
    private ShaftSession.Notice displayed;

    boolean shows(ShaftSession.Notice selected) { return selected != null && displayed == selected; }
    private int count;
    private int alpha;
    private String title, compactTitle, sender, action, mining, equivalent, coins, time;

    static String duration(long seconds) {
        return (seconds / 60) + ":" + (seconds % 60 < 10 ? "0" : "") + seconds % 60;
    }

    void update(ShaftSession session, ShaftConfig cfg, long now) {
        var chosen = session.selected();
        if (now < next && notice == chosen && count == session.count()) return;
        next = now + 200;
        notice = chosen;
        int selected = session.selectedIndex() + 1;
        count = session.count();
        alpha = (cfg.opacity * 255 / 100) << 24;
        if (notice != null) {
            var mine = notice.mine();
            title = mine.type() + (mine.corpses().isEmpty() ? "" : "  ·  " + mine.corpses());
            compactTitle = notice.from().sender() + " · " + mine.type();
            sender = notice.from().sender() + "  ·  " + notice.from().name() + "  ·  "
                    + Math.max(1, (notice.until() - now + 999) / 1000) + "s";
            String join = session.actionable() ? translate("translex.shaft.join",
                    ModKeybindings.SHAFT_JOIN.getTranslatedKeyMessage().getString()) : translate("translex.shaft.view");
            action = count > 1 ? join + "    " + ModKeybindings.SHAFT_PREV.getTranslatedKeyMessage().getString()
                    + " " + ModKeybindings.SHAFT_NEXT.getTranslatedKeyMessage().getString()
                    + "  " + selected + "/" + count : join;
        }
        var stats = cfg.on(TALLY_HUD) ? session.stats(now) : null;
        mining = null;
        if (stats != null) {
            mining = stats.gem() + "  ·  Pristine ×" + stats.pristine();
            time = duration(stats.seconds());
            equivalent = translate("translex.shaft.equivalent", String.format(Locale.ROOT, "%,d", stats.total()),
                    String.format(Locale.ROOT, "%.2f", stats.equivalent()), stats.tier());
            coins = ShaftConnection.price(stats.quote());
        }
    }

    void render(GuiGraphicsExtractor g, Font font) {
        displayed = null;
        if (notice == null && mining == null) return;
        int width = Math.min(186, g.guiWidth() / 2 - 16);
        if (width < 96) return;
        var overlay = Minecraft.getInstance().gui.hud.getBossOverlay();
        int bars = overlay instanceof BossBarLayout layout ? layout.translex$barCount() : 0;
        int y = top(g.guiHeight(), bars);
        boolean compact = y + (notice != null && mining != null ? 90 : 43) > g.guiHeight() - 48;
        int height = compact ? 31 : 43;
        if (notice != null) {
            displayed = notice;
            panel(g, y, width, height, ACCENT);
            WindowVisuals.text(g, font, compact ? compactTitle : title, 18, y + 6, width - 16, ACCENT);
            if (!compact) WindowVisuals.text(g, font, sender, 18, y + 18, width - 16, TEXT);
            WindowVisuals.text(g, font, action, 18, y + height - 13, width - 16, 0xFFC1C6CE);
            y += height + 4;
        }
        if (mining != null && y + height <= g.guiHeight() - 42) {
            panel(g, y, width, height, 0xFF72D4F7);
            int timerWidth = font.width(time);
            WindowVisuals.text(g, font, mining, 18, y + 6, width - 23 - timerWidth, 0xFF72D4F7);
            g.text(font, time, width - timerWidth, y + 6, TEXT, false);
            WindowVisuals.text(g, font, equivalent, 18, y + 18, width - 16, TEXT);
            if (!compact) WindowVisuals.text(g, font, coins, 18, y + 30, width - 16, WARNING);
        }
    }

    static int top(int height, int count) {
        // 26.3 draws a bar at y=12 and advances 19 px until the next bar would exceed the upper third.
        int visible = Math.min(count, Math.max(1, (height / 3 - 12 + 18) / 19));
        return 8 + 19 * visible;
    }

    private void panel(GuiGraphicsExtractor g, int y, int width, int height, int accent) {
        WindowVisuals.round(g, 8, y, width, height, 6, alpha | (PANEL & 0x00FFFFFF));
        WindowVisuals.round(g, 11, y + 6, 2, height - 12, 1, accent);
    }
}
