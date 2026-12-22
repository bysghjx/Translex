package top.iencand.translex.client.screen.floating;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.input.InputWithModifiers;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

import static top.iencand.translex.client.screen.floating.WindowTheme.*;
import static top.iencand.translex.client.screen.floating.WindowVisuals.*;

/** BazaarFill rounded controls with vanilla keyboard, narration and click handling. */
public class RoundButton extends Button {
    public enum Style { PRIMARY, SECONDARY, TAB, QUIET }
    private final Style style;
    private boolean held;
    private boolean selected;
    private long pulseUntil;

    public RoundButton(Component label, Style style, OnPress action) {
        super(0, 0, 1, 1, label, action, DEFAULT_NARRATION);
        this.style = style;
    }

    public RoundButton selected(boolean value) {
        selected = value;
        return this;
    }

    @Override public boolean isMouseOver(double x, double y) {
        return visible && RoundedRect.contains(getX(), getY(), getWidth(), getHeight(), 5, x, y);
    }

    @Override public void onClick(MouseButtonEvent event, boolean doubleClick) {
        held = true;
        super.onClick(event, doubleClick);
    }

    @Override public void onRelease(MouseButtonEvent event) {
        held = false;
        super.onRelease(event);
    }

    @Override public void onPress(InputWithModifiers input) {
        pulseUntil = System.currentTimeMillis() + 100;
        super.onPress(input);
    }

    @Override public void setFocused(boolean focused) {
        super.setFocused(focused);
        if (!focused) held = false;
    }

    @Override protected void extractContents(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
        int x = getX(), y = getY(), w = getWidth(), h = getHeight();
        boolean pressed = active && (held || System.currentTimeMillis() < pulseUntil);
        boolean highlight = active && (isMouseOver(mouseX, mouseY) || isFocused());
        boolean primary = style == Style.PRIMARY;
        boolean quiet = style == Style.QUIET || style == Style.TAB;
        if (!quiet || highlight || selected || pressed) {
            int border = active && (highlight || selected) ? ACCENT : BORDER;
            int fill = !active ? DISABLED : pressed ? PRESSED : primary ? ACCENT
                    : selected ? 0xFF244033 : highlight ? PRESSED : CONTROL;
            round(g, x, y, w, h, 5, border);
            round(g, x + 1, y + 1, w - 2, h - 2, 4, fill);
        }
        var font = Minecraft.getInstance().font;
        String label = fit(font, getMessage().getString(), w - 6);
        int color = !active ? MUTED : primary && !pressed ? INK : selected ? ACCENT
                : quiet && !highlight ? 0xFFB8BDC6 : TEXT;
        g.text(font, label, x + (w - font.width(label)) / 2,
                y + (h - font.lineHeight) / 2 + (pressed ? 1 : 0), color, false);
    }
}
