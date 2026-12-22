package top.iencand.translex.client.screen.floating;

import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.InputWithModifiers;
import net.minecraft.network.chat.Component;

import static top.iencand.translex.client.screen.floating.WindowTheme.*;
import static top.iencand.translex.client.screen.floating.WindowVisuals.*;

/** A labelled choice row. Uses a switch for boolean options and a cycle indicator for lists. */
public final class ChoiceButton<T> extends RoundButton {
    private final Component label;
    private final List<T> choices;
    private final Function<T, String> display;
    private final Consumer<T> changed;
    private T current;

    public ChoiceButton(Component label, T initial, List<T> choices, Function<T, String> display, Consumer<T> changed) {
        super(label, Style.SECONDARY, ignored -> {});
        this.label = label;
        this.choices = List.copyOf(choices);
        this.display = display;
        this.changed = changed;
        current = initial;
        updateLabel();
    }

    private void updateLabel() {
        setMessage(label.copy().append("  ").append(display.apply(current)));
    }

    @Override public void onPress(InputWithModifiers input) {
        if (choices.isEmpty()) return;
        super.onPress(input);
        int i = choices.indexOf(current);
        int direction = input != null && input.hasShiftDown() ? -1 : 1;
        current = choices.get(i < 0 ? 0 : Math.floorMod(i + direction, choices.size()));
        updateLabel();
        changed.accept(current);
    }

    @Override protected void extractContents(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
        var font = Minecraft.getInstance().font;
        int x = getX(), y = getY(), w = getWidth(), h = getHeight();
        int baseline = y + (h - font.lineHeight) / 2;
        boolean highlight = isFocused() || isMouseOver(mouseX, mouseY);
        round(g, x, y, w, h, 5, isFocused() ? ACCENT : highlight ? 0xFF50555E : BORDER);
        round(g, x + 1, y + 1, w - 2, h - 2, 4, highlight ? CONTROL : CARD);
        String title = label.getString();
        boolean toggle = current instanceof Boolean;
        int titleWidth = Math.min(font.width(title), toggle ? w - 54 : w * 46 / 100);
        text(g, font, title, x + 8, baseline, titleWidth, TEXT);
        int right = x + w - 8;
        if (toggle) {
            boolean on = Boolean.TRUE.equals(current);
            int y0 = y + (h - 10) / 2;
            round(g, right - 20, y0, 20, 10, 5, on ? ACCENT : 0xFF50545C);
            round(g, right - (on ? 9 : 19), y0 + 1, 8, 8, 4, on ? INK : TEXT);
            right -= 26;
        } else {
            g.text(font, ">", right - 6, baseline, highlight ? ACCENT : MUTED, false);
            right -= 12;
        }
        String value = fit(font, display.apply(current), right - x - titleWidth - 16);
        g.text(font, value, right - font.width(value), baseline,
                Boolean.FALSE.equals(current) ? MUTED : ACCENT, false);
    }
}
