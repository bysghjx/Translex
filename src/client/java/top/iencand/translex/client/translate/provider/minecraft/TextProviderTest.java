package top.iencand.translex.client.translate.provider.minecraft;

import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.TextColor;
import net.minecraft.resources.Identifier;
import net.minecraft.server.network.Filterable;
import net.minecraft.world.item.component.WritableBookContent;
import net.minecraft.world.item.component.WrittenBookContent;
import top.iencand.translex.client.translate.model.Segment;
import top.iencand.translex.client.translate.model.SnFormat;
import top.iencand.translex.client.translate.model.StyledText;
import top.iencand.translex.client.translate.model.StyledTextDocument;
import top.iencand.translex.client.translate.model.TextStyle;

import java.util.ArrayList;
import java.util.List;

/**
 * Regression tests for Minecraft text-source adapters.
 */
public final class TextProviderTest {

    private static int passed;
    private static int failed;

    public static void main(String[] args) {
        testPureDocument();
        testDocumentJoinPreservesEmptyPositions();
        testDocumentSplitPreservesStyles();
        testChatRoundTrip();
        testTooltipRoundTrip();
        testWritableBookRoundTrip();
        testWrittenBookRoundTrip();
        testStyleConversion();
        testFontStyleRoundTrip();

        System.out.println("TextProvider tests: passed=" + passed + " failed=" + failed);
        if (failed > 0) {
            System.exit(1);
        }
    }

    private static void testPureDocument() {
        StyledTextDocument document = new StyledTextDocument(List.of(
                Segment.plain("Hello "),
                new Segment("世界", new TextStyle("#ff5555", true, false, false, false, false))));
        assertEq("Hello 世界", document.plainText(), "pure document plain text");
        assertEq("#FF5555", document.segments().get(1).style().colorHex(), "color normalization");
        assertTrue(document.segments().get(1).style().bold(), "bold survives pure model");
    }

    private static void testDocumentJoinPreservesEmptyPositions() {
        List<StyledTextDocument> lines = new ArrayList<>();
        lines.add(StyledTextDocument.plain("first"));
        lines.add(StyledTextDocument.empty());
        lines.add(StyledTextDocument.plain("third"));

        StyledTextDocument joined = StyledTextDocument.join(lines, "\n");
        assertEq("first\n\nthird", joined.plainText(),
                "document join preserves empty positions");
    }

    private static void testDocumentSplitPreservesStyles() {
        StyledTextDocument document = new StyledTextDocument(List.of(
                new Segment("第一\n第二", new TextStyle("#55FF55", false, true, false, false, false)),
                Segment.plain("\n第三")));

        List<StyledTextDocument> lines = document.splitLines();
        assertEq(3, lines.size(), "document split line count");
        assertEq("第一", lines.get(0).plainText(), "document split first line");
        assertEq("第二", lines.get(1).plainText(), "document split second line");
        assertEq("第三", lines.get(2).plainText(), "document split third line");
        assertEq("#55FF55", lines.get(1).segments().get(0).style().colorHex(),
                "document split preserves style");
    }

    private static void testChatRoundTrip() {
        MutableComponent original = Component.empty()
                .append(Component.literal("Red").setStyle(
                        Style.EMPTY.withColor(TextColor.fromRgb(0xFF5555)).withBold(true)))
                .append(Component.literal(" plain"));

        ChatTextProvider provider = new ChatTextProvider();
        StyledTextDocument extracted = provider.extract(original);
        assertEq("Red plain", extracted.plainText(), "chat extraction");
        assertEq("#FF5555", extracted.segments().get(0).style().colorHex(), "chat color");

        Component translated = provider.apply(original, new StyledTextDocument(List.of(
                new Segment("红色", new TextStyle("#55FF55", false, true, false, false, false)),
                Segment.plain(" 普通"))));
        assertEq("红色 普通", translated.getString(), "chat application");
        assertEq("#55FF55",
                MinecraftTextAdapter.fromComponent(translated).segments().get(0).style().colorHex(),
                "chat applied color");
    }

    private static void testTooltipRoundTrip() {
        List<Component> original = List.of(Component.literal("Name"), Component.literal("Lore"));
        TooltipTextProvider provider = new TooltipTextProvider();
        StyledTextDocument extracted = provider.extract(original);
        assertEq("Name\nLore", extracted.plainText(), "tooltip line separator");

        List<Component> translated = provider.apply(original,
                StyledTextDocument.plain("名称\n说明"));
        assertEq(2, translated.size(), "tooltip line count");
        assertEq("名称", translated.get(0).getString(), "tooltip first line");
        assertEq("说明", translated.get(1).getString(), "tooltip second line");
        assertEq("Name", original.get(0).getString(), "tooltip source is not mutated");
    }

    private static void testWritableBookRoundTrip() {
        WritableBookContent original = new WritableBookContent(List.of(
                Filterable.passThrough("first page"),
                Filterable.passThrough("second page")));

        assertEq("first page\nsecond page", BookTextProvider.extract(original).plainText(),
                "writable book extraction");

        WritableBookContent translated = BookTextProvider.apply(original,
                StyledTextDocument.plain("第一页\n第二页"));
        assertEq(List.of("第一页", "第二页"), translated.getPages(false).toList(),
                "writable book application");
        assertEq("first page\nsecond page", BookTextProvider.extract(original).plainText(),
                "writable book source is not mutated");
    }

    private static void testWrittenBookRoundTrip() {
        WrittenBookContent original = new WrittenBookContent(
                Filterable.passThrough("Title"),
                "Author",
                1,
                List.of(Filterable.passThrough(Component.literal("one")),
                        Filterable.passThrough(Component.literal("two"))),
                true);

        assertEq("one\ntwo", BookTextProvider.extract(original).plainText(),
                "written book extraction");

        WrittenBookContent translated = BookTextProvider.apply(original,
                new StyledTextDocument(List.of(
                        Segment.plain("第一\n"),
                        new Segment("第二", new TextStyle("#55FF55", false, true, false, false, false)))));
        assertEq(List.of("第一", "第二"),
                translated.getPages(false).stream().map(Component::getString).toList(),
                "written book application");
        assertEq("Title", translated.title().get(false), "written book title preserved");
        assertEq("Author", translated.author(), "written book author preserved");
        assertEq(1, translated.generation(), "written book generation preserved");
        assertEq("one\ntwo", BookTextProvider.extract(original).plainText(),
                "written book source is not mutated");
    }

    private static void testStyleConversion() {
        TextStyle style = new TextStyle("#123456", false, true, true, true, true);
        Style minecraftStyle = MinecraftTextAdapter.toMinecraftStyle(style);
        TextStyle roundTrip = MinecraftTextAdapter.fromMinecraftStyle(minecraftStyle);
        assertEq(style, roundTrip, "style round trip");
        assertEq(style, new TextStyle("#123456", false, true, true, true, true, null),
                "six-argument TextStyle constructor remains compatible");
    }

    private static void testFontStyleRoundTrip() {
        FontDescription.Resource font = new FontDescription.Resource(Identifier.parse("test:dialogue"));
        Style fontStyle = Style.EMPTY.withFont(font);
        TextStyle neutralFontStyle = MinecraftTextAdapter.fromMinecraftStyle(fontStyle);
        assertEq("test:dialogue", neutralFontStyle.fontId(), "resource font extracted");
        assertEq(font, MinecraftTextAdapter.toMinecraftStyle(neutralFontStyle).getFont(),
                "resource font restored");
        assertEq(TextStyle.EMPTY,
                MinecraftTextAdapter.fromMinecraftStyle(Style.EMPTY.withFont(FontDescription.DEFAULT)),
                "explicit default font is equivalent to implicit default");

        Component source = Component.literal("Damage 12 HP").setStyle(fontStyle)
                .append(Component.literal("Level 3 ").setStyle(
                        Style.EMPTY.withColor(TextColor.fromRgb(0x55FF55))))
                .append(Component.literal("Color").setStyle(
                        Style.EMPTY.withColor(TextColor.fromRgb(0xFF5555))));
        StyledText styled = StyledText.ofDynamicTooltip(source);
        assertEq("<s0>Damage {0} HP</s0><s1>Level {1} </s1><s2>Color</s2>", styled.snTemplate(),
                "numeric splits retain source style IDs and use one global placeholder sequence");
        assertEq(styled.snTemplate(), new SnFormat().encode(styled).template(),
                "SN format uses the source-ID-preserving template");
        assertEq(List.of("12", "3"), styled.numericValues(), "font-styled numbers remain protected in order");
        assertEq("<s0>Damage 12 HP</s0><s1>Level 3 </s1><s2>Color</s2>",
                styled.extractionResult().markedText(), "source extraction tag ids remain aligned");
        assertEq("test:dialogue", styled.protectedDocument().segments().get(0).style().fontId(),
                "StyledText neutral source model retains font");

        Component rendered = styled.renderSn(styled.snTemplate(), false);
        StyledTextDocument renderedDocument = MinecraftTextAdapter.fromComponent(rendered);
        assertEq("Damage 12 HPLevel 3 Color", renderedDocument.plainText(), "font render restores protected numbers");
        assertEq("test:dialogue", renderedDocument.segments().get(0).style().fontId(),
                "SN source style map retains resource font during same-session render");
        assertEq("#55FF55", renderedDocument.segments().get(1).style().colorHex(),
                "first later color style id remains aligned after numeric splitting");
        assertEq("#FF5555", renderedDocument.segments().get(2).style().colorHex(),
                "second later color style id remains aligned after numeric splitting");

        Style clickOnly = Style.EMPTY.withClickEvent(new ClickEvent.RunCommand("/test"));
        Style explicitFalse = Style.EMPTY.withBold(false);
        Component visuallyEmptyStyles = Component.literal("Default").setStyle(
                        Style.EMPTY.withFont(FontDescription.DEFAULT))
                .append(Component.literal("Click").setStyle(clickOnly))
                .append(Component.literal("False").setStyle(explicitFalse))
                .append(Component.literal("Color").setStyle(
                        Style.EMPTY.withColor(TextColor.fromRgb(0x55FF55))));
        StyledText aligned = StyledText.of(visuallyEmptyStyles);
        assertEq("<s0>Default</s0><s1>Click</s1><s2>False</s2><s3>Color</s3>",
                aligned.snTemplate(), "nonvisual source styles do not shift later SN IDs");
        assertEq(aligned.snTemplate(), new SnFormat().encode(aligned).template(),
                "SN format preserves nonvisual source style IDs");
        Component alignedRender = aligned.renderSn(aligned.snTemplate(), false);
        List<Style> renderedStyles = new ArrayList<>();
        alignedRender.visit((style, text) -> {
            if (!text.isEmpty()) renderedStyles.add(style);
            return java.util.Optional.empty();
        }, Style.EMPTY);
        assertEq(4, renderedStyles.size(), "all original style fragments remain addressable");
        assertEq(ClickEvent.RunCommand.class, renderedStyles.get(1).getClickEvent().getClass(),
                "click event remains in the same-session style map");
        assertEq("#55FF55", MinecraftTextAdapter.fromMinecraftStyle(renderedStyles.get(3)).colorHex(),
                "color tag remains paired with its original style after nonvisual fragments");
    }

    private static void assertEq(Object expected, Object actual, String label) {
        if (expected == null ? actual == null : expected.equals(actual)) {
            passed++;
        } else {
            failed++;
            System.out.println("FAIL " + label + ": expected=" + expected + " actual=" + actual);
        }
    }

    private static void assertTrue(boolean value, String label) {
        if (value) {
            passed++;
        } else {
            failed++;
            System.out.println("FAIL " + label);
        }
    }
}
