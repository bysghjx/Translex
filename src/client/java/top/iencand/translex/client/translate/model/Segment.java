package top.iencand.translex.client.translate.model;

import java.util.Objects;

/**
 * One platform-neutral text segment.
 */
public record Segment(String text, TextStyle style) {

    public Segment {
        text = Objects.requireNonNullElse(text, "");
        style = style == null ? TextStyle.EMPTY : style;
    }

    public static Segment plain(String text) {
        return new Segment(text, TextStyle.EMPTY);
    }
}
