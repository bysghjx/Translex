package top.iencand.translex.client.screen.floating;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;

import static top.iencand.translex.client.screen.floating.WindowTheme.*;

/** Pixel-aligned BazaarFill FloatingUI shapes, adapted for a resizable settings form. */
public final class WindowVisuals {
    private WindowVisuals() {}

    public static void round(GuiGraphicsExtractor g, int x, int y, int width, int height, int radius, int color) {
        if (width <= 0 || height <= 0) return;
        int r = RoundedRect.radius(width, height, radius);
        if (height > r * 2) g.fill(x, y + r, x + width, y + height - r, color);
        for (int row = 0; row < r; row++) {
            int inset = RoundedRect.inset(r, row);
            g.fill(x + inset, y + row, x + width - inset, y + row + 1, color);
            g.fill(x + inset, y + height - row - 1, x + width - inset, y + height - row, color);
        }
    }

    public static void panel(GuiGraphicsExtractor g, Rect rect) {
        int x = rect.x(), y = rect.y(), w = rect.width(), h = rect.height();
        round(g, x + 2, y + 3, w, h, 10, SHADOW);
        // Keep the inner glass translucent even when the border is opaque.
        round(g, x, y, w, h, 10, 0x99505358);
        round(g, x + 1, y + 1, w - 2, h - 2, 9, PANEL);
        round(g, x + w / 2 - 10, y + 4, 20, 2, 1, 0xFF555A60);
        g.fill(x + 10, y + 25, x + w - 10, y + 26, BORDER);
        for (int i = 0; i < 3; i++) {
            int end = x + w - 6 - i * 3;
            g.fill(end, y + h - 6, end + 1, y + h - 5, MUTED);
        }
    }

    public static String fit(Font font, String value, int available) {
        if (available <= 0) return "";
        if (font.width(value) <= available) return value;
        String end = "...";
        if (font.width(end) >= available) return font.plainSubstrByWidth(value, available);
        return font.plainSubstrByWidth(value, available - font.width(end)) + end;
    }

    public static void text(GuiGraphicsExtractor g, Font font, String text, int x, int y, int width, int color) {
        g.text(font, fit(font, text, width), x, y, color, false);
    }
}
