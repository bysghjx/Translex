package top.iencand.translex.client.screen.floating;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.util.FormattedCharSequence;

/** Translex adaptation of the BazaarFill field. Retains the native cursor, selection and IME. */
public final class RoundEditBox extends EditBox {
    private boolean secret;

    public RoundEditBox(Font font, int x, int y, int width, int height, Component label) {
        super(font, x, y, width, height, label);
        setBordered(false);
        setTextShadow(false);
        setTextColor(WindowTheme.TEXT);
        setTextColorUneditable(WindowTheme.MUTED);
    }

    public void maskInput() {
        secret = true;
        addFormatter((value, offset) -> FormattedCharSequence.forward("*".repeat(value.length()), Style.EMPTY));
    }

    @Override protected MutableComponent createNarrationMessage() {
        return secret ? getMessage().copy() : super.createNarrationMessage();
    }

    @Override public void setSize(int width, int height) {
        int previous = getWidth();
        super.setSize(width, height);
        if (previous == width) return;
        // The vanilla widget keeps its old horizontal offset after a resize.
        int cursor = getCursorPosition();
        setCursorPosition(0);
        setCursorPosition(cursor);
    }

    @Override public int getInnerWidth() { return Math.max(1, getWidth() - 16); }
    @Override public int getScreenX(int position) { return super.getScreenX(position) + 8; }
    @Override public boolean isMouseOver(double x, double y) {
        return visible && RoundedRect.contains(getX(), getY(), getWidth(), getHeight(), 5, x, y);
    }

    private MouseButtonEvent inner(MouseButtonEvent event) {
        return new MouseButtonEvent(event.x() - 8, event.y(), event.buttonInfo());
    }

    @Override public void onClick(MouseButtonEvent event, boolean doubleClick) {
        super.onClick(inner(event), doubleClick);
    }

    @Override protected void onDrag(MouseButtonEvent event, double dx, double dy) {
        super.onDrag(inner(event), dx, dy);
    }

    @Override public void extractWidgetRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
        WindowVisuals.round(g, getX(), getY(), getWidth(), getHeight(), 5,
                isFocused() ? WindowTheme.ACCENT : WindowTheme.BORDER);
        WindowVisuals.round(g, getX() + 1, getY() + 1, getWidth() - 2, getHeight() - 2, 4, WindowTheme.INPUT);
        setTextColor(active ? WindowTheme.TEXT : WindowTheme.MUTED);
        g.pose().pushMatrix();
        g.pose().translate(8, Math.max(0, (getHeight() - 9) / 2));
        try {
            super.extractWidgetRenderState(g, mouseX - 8, mouseY, delta);
        } finally {
            g.pose().popMatrix();
        }
    }
}
