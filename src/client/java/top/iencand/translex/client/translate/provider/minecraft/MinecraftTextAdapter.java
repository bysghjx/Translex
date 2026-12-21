package top.iencand.translex.client.translate.provider.minecraft;

import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.TextColor;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.resources.Identifier;
import top.iencand.translex.client.translate.model.Segment;
import top.iencand.translex.client.translate.model.StyledTextDocument;
import top.iencand.translex.client.translate.model.TextStyle;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Minecraft-only conversion utilities for the platform-neutral text model.
 */
public final class MinecraftTextAdapter {

    private MinecraftTextAdapter() {
    }

    public static StyledTextDocument fromComponent(Component component) {
        if (component == null) {
            return StyledTextDocument.empty();
        }

        List<Segment> segments = new ArrayList<>();
        component.visit((style, text) -> {
            if (!text.isEmpty()) {
                segments.add(new Segment(text, fromMinecraftStyle(style)));
            }
            return Optional.empty();
        }, Style.EMPTY);
        return new StyledTextDocument(segments);
    }

    public static StyledTextDocument fromComponents(List<Component> components) {
        if (components == null || components.isEmpty()) {
            return StyledTextDocument.empty();
        }

        List<StyledTextDocument> lines = new ArrayList<>(components.size());
        for (Component component : components) {
            lines.add(fromComponent(component));
        }
        return StyledTextDocument.join(lines, "\n");
    }

    public static Component toComponent(StyledTextDocument document) {
        MutableComponent result = Component.empty();
        if (document == null) {
            return result;
        }
        for (Segment segment : document.segments()) {
            result.append(Component.literal(segment.text()).setStyle(toMinecraftStyle(segment.style())));
        }
        return result;
    }

    public static List<Component> toComponents(StyledTextDocument document) {
        if (document == null || document.isEmpty()) {
            return List.of();
        }

        List<MutableComponent> lines = new ArrayList<>();
        for (StyledTextDocument line : document.splitLines()) {
            lines.add(Component.empty().append(toComponent(line)));
        }
        return new ArrayList<>(lines);
    }

    public static TextStyle fromMinecraftStyle(Style style) {
        if (style == null || style.isEmpty()) {
            return TextStyle.EMPTY;
        }
        String color = style.getColor() == null
                ? null
                : String.format("#%06X", style.getColor().getValue());
        String fontId = style.getFont() instanceof FontDescription.Resource resource
                ? resource.id().toString()
                : null;
        return new TextStyle(
                color,
                style.isBold(),
                style.isItalic(),
                style.isUnderlined(),
                style.isStrikethrough(),
                style.isObfuscated(),
                fontId);
    }

    public static Style toMinecraftStyle(TextStyle style) {
        if (style == null || style.isEmpty()) {
            return Style.EMPTY;
        }

        Style result = Style.EMPTY
                .withBold(style.bold())
                .withItalic(style.italic())
                .withUnderlined(style.underlined())
                .withStrikethrough(style.strikethrough())
                .withObfuscated(style.obfuscated());
        if (style.colorHex() != null) {
            int rgb = Integer.parseInt(style.colorHex().substring(1), 16);
            result = result.withColor(TextColor.fromRgb(rgb));
        }
        if (style.fontId() != null) {
            result = result.withFont(new FontDescription.Resource(Identifier.parse(style.fontId())));
        }
        return result;
    }
}
