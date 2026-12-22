package top.iencand.translex.client.util;

import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.contents.PlainTextContents;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** Captures rendered text and styles, including in-place edits to a MutableComponent. */
public final class TextSnapshot {
    private record Part(Style style, String text) {}
    private final String literal;
    private final Style style;
    private final List<Part> parts;

    public TextSnapshot(Component original) {
        if (original.getSiblings().isEmpty() && original.getContents() instanceof PlainTextContents plain) {
            literal = plain.text();
            style = original.getStyle();
            parts = null;
        } else {
            literal = null;
            style = null;
            parts = new ArrayList<>();
            original.visit((partStyle, text) -> {
                parts.add(new Part(partStyle, text));
                return Optional.empty();
            }, Style.EMPTY);
        }
    }

    public boolean matches(Component current) {
        if (current == null) return false;
        if (literal != null) {
            return current.getSiblings().isEmpty() && current.getContents() instanceof PlainTextContents plain
                    && literal.equals(plain.text()) && style.equals(current.getStyle());
        }
        int[] index = {0};
        var mismatch = current.visit((currentStyle, text) -> {
            if (index[0] == parts.size()) return Optional.of(true);
            Part old = parts.get(index[0]++);
            return old.text.equals(text) && old.style.equals(currentStyle) ? Optional.empty() : Optional.of(true);
        }, Style.EMPTY);
        return mismatch.isEmpty() && index[0] == parts.size();
    }

    public static String text(Component component) {
        return component.getSiblings().isEmpty() && component.getContents() instanceof PlainTextContents plain
                ? plain.text() : component.getString();
    }
}
