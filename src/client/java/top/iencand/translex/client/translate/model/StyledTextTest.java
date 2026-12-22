package top.iencand.translex.client.translate.model;

import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.TextColor;
import tsp.StyledSegment;

import java.util.List;

/**
 * StyledText 鍥炲綊娴嬭瘯锛氬垱寤恒€佸線杩斻€佹暟瀛椾繚鎶ゃ€佽竟鐣屻€? */
public final class StyledTextTest {

    private static int passed = 0;
    private static int failed = 0;

    public static void main(String[] args) {
        System.out.println("=== StyledText Tests ===\n");

        testOf_PlainText();
        testOf_StyledText();
        testOf_MultiStyle();
        testOf_NullAndEmpty();
        testOf_NumericProtection_Integer();
        testOf_NumericProtection_Percent();
        testOf_NumericProtection_Price();
        testOfBossBar_NumericRuns();
        testDocument_NumericProtection();
        testDocument_TagStyledSegments();
        testProtectedDocument_Exposed();
        testTspSegments_DeriveFromProtectedDocument();
        testLineTemplate_UsesSharedProtection();
        testOf_PlainNumericText_RemainsPlain();
        testOf_SnTemplate_Content();
        testOf_TspSegments_Content();
        testOf_RestoreNumbers();
        testOf_RenderSn_Basic();
        testOf_RenderSn_Paragraph();
        testOf_RenderTsp_Basic();
        testOfBossBar_DoesNotApplyRavengardDefault();
        testOfRavengard_PreservesDefaultTextStyle();
        testOfRavengard_PreservesExplicitColor();
        testOf_ToMcStyle_Valid();
        testOf_ToMcStyle_Empty();
        testLegacySectionCodes();

        System.out.println("\n---");
        System.out.println("Passed: " + passed + "  Failed: " + failed);
        if (failed > 0) System.exit(1);
        System.out.println("All StyledText tests passed.");
    }

    private static void testLegacySectionCodes() {
        Component decoded = StyleCodec.fromLegacyString("§lB§CR§oI§rPlain");
        assertEq("§lB§cR§c§oIPlain", StyleCodec.toLegacyString(decoded),
                "legacy colors reset formatting and reset clears the color");
        Component customColor = Component.literal("Custom").withColor(0x123ABC);
        assertEq("Custom", StyleCodec.toLegacyString(customColor),
                "custom RGB colors do not map to a standard section code");
    }

    private static void testOf_PlainText() {
        System.out.print("  of() plain text ... ");
        Component c = Component.literal("Hello World");
        StyledText st = StyledText.of(c);
        assertEq("Hello World", st.plainText(), "plain text");
        assertEq("Hello World", st.snTemplate(), "sn template = plain");
        assertEq(0, st.numericValues().size(), "no numeric values");
        assertEq(1, st.tspSegments().size(), "one tsp segment");
        assertEq("Hello World", st.tspSegments().get(0).text(), "tsp segment text");
        assertTrue(st.tspSegments().get(0).isPlain(), "tsp segment is plain");
    }

    private static void testOf_StyledText() {
        System.out.print("  of() styled text ... ");
        MutableComponent c = Component.empty();
        c.append(Component.literal("Red").setStyle(
                Style.EMPTY.withColor(TextColor.fromRgb(0xFF5555))));
        StyledText st = StyledText.of(c);
        assertEq("Red", st.plainText(), "plain text");
        assertTrue(st.snTemplate().contains("<s0>"), "sn template has tag");
        assertTrue(st.snTemplate().contains("</s0>"), "sn template has close tag");
        assertEq(0, st.numericValues().size(), "no numeric values");
        assertEq(1, st.tspSegments().size(), "one tsp segment");
        assertTrue(!st.tspSegments().get(0).isPlain(), "tsp segment styled");
    }

    private static void testOf_MultiStyle() {
        System.out.print("  of() multi-style ... ");
        MutableComponent c = Component.empty();
        c.append(Component.literal("Red").setStyle(
                Style.EMPTY.withColor(TextColor.fromRgb(0xFF5555))));
        c.append(Component.literal("Blue").setStyle(
                Style.EMPTY.withColor(TextColor.fromRgb(0x5555FF))));
        StyledText st = StyledText.of(c);
        assertEq("RedBlue", st.plainText(), "plain text");
        assertTrue(st.snTemplate().contains("<s0>"), "has s0");
        assertTrue(st.snTemplate().contains("<s1>"), "has s1");
        assertEq(2, st.tspSegments().size(), "two tsp segments");
    }

    private static void testOf_NullAndEmpty() {
        System.out.print("  of() null/empty ... ");
        StyledText stNull = StyledText.of(null);
        assertEq("", stNull.plainText(), "null -> empty plainText");
        assertEq("", stNull.snTemplate(), "null -> empty sn");
        assertEq(0, stNull.numericValues().size(), "null -> zero vals");
        assertEq(0, stNull.tspSegments().size(), "null -> zero segments");

        StyledText stEmpty = StyledText.of(Component.empty());
        assertEq("", stEmpty.plainText(), "empty -> empty plainText");
        assertEq("", stEmpty.snTemplate(), "empty -> empty sn");
    }

    private static void testOf_NumericProtection_Integer() {
        System.out.print("  of() numeric protection (integer) ... ");
        Component c = Component.literal("Damage: ")
                .append(Component.literal("+250").setStyle(
                        Style.EMPTY.withColor(TextColor.fromRgb(0xFF5555))));
        StyledText st = StyledText.of(c);
        assertEq("Damage: +250", st.plainText(), "plain text");
        assertEq(1, st.numericValues().size(), "one numeric value");
        assertEq("+250", st.numericValues().get(0), "numeric value");
        assertTrue(st.snTemplate().contains("{0}"), "sn has placeholder {0}");
        String tspText = st.tspSegments().get(1).text();
        assertEq("{0}", tspText, "tsp placeholder");
    }

    private static void testOf_NumericProtection_Percent() {
        System.out.print("  of() numeric protection (percent) ... ");
        Component c = Component.literal("+100%")
                .setStyle(Style.EMPTY.withColor(TextColor.fromRgb(0x55FF55)));
        StyledText st = StyledText.of(c);
        assertEq(1, st.numericValues().size(), "one numeric");
        assertEq("+100%", st.numericValues().get(0), "percent value");
        assertTrue(st.snTemplate().contains("{0}"), "sn has placeholder");
    }

    private static void testOf_NumericProtection_Price() {
        System.out.print("  of() numeric protection (price-like) ... ");
        Component c = Component.literal("1,234.56")
                .setStyle(Style.EMPTY.withColor(TextColor.fromRgb(0xFFD700)));
        StyledText st = StyledText.of(c);
        assertEq(1, st.numericValues().size(), "one numeric");
        assertEq("1,234.56", st.numericValues().get(0), "price-like value");
        assertTrue(st.snTemplate().contains("{0}"), "sn has placeholder");
    }

    private static void testOfBossBar_NumericRuns() {
        System.out.print("  ofBossBar() numeric runs ... ");
        Style red = Style.EMPTY.withColor(TextColor.fromRgb(0xFF5555));
        Component first = Component.literal(
                "SUMMER STORE SALE - UP TO 70% OFF - 11d 05h 59m 58s")
                .setStyle(red);
        Component second = Component.literal(
                "SUMMER STORE SALE - UP TO 70% OFF - 11d 06h 00m 03s")
                .setStyle(red);

        StyledText firstText = StyledText.ofBossBar(first);
        StyledText secondText = StyledText.ofBossBar(second);
        assertEq(List.of("70%", "11d", "05h", "59m", "58s"),
                firstText.numericValues(), "bossbar values");
        assertEq(List.of("70%", "11d", "06h", "00m", "03s"),
                secondText.numericValues(), "bossbar updated values");
        assertEq("{0}", firstText.protectedDocument().segments().get(1).text(),
                "bossbar first placeholder");

        TranslationFormat format =
                new TspFormat(tsp.TspEncoder.Policy.HYBRID, true);
        TranslationFormat.Encoded firstEncoded = format.encode(firstText);
        TranslationFormat.Encoded secondEncoded = format.encode(secondText);
        assertEq(firstEncoded.template(), secondEncoded.template(),
                "countdown template is stable");
        assertEq(firstEncoded.registryHash(), secondEncoded.registryHash(),
                "countdown registry is stable");
    }

    private static void testDocument_NumericProtection() {
        System.out.print("  document numeric protection ... ");
        TextStyle numericStyle = TextStyle.color("#FF5555");
        StyledTextDocument document = new StyledTextDocument(List.of(
                Segment.plain("Damage: "),
                new Segment("+250", numericStyle),
                Segment.plain(" / "),
                new Segment("+100%", TextStyle.color("#55FF55"))));

        StyledTextDocument.NumericProtection result = document.protectNumbers();
        assertEq(List.of("Damage: ", "{0}", " / ", "{1}"),
                result.document().segments().stream().map(Segment::text).toList(),
                "document protected text");
        assertEq(List.of("+250", "+100%"), result.values(),
                "document numeric values");
        assertEq(numericStyle, result.document().segments().get(1).style(),
                "document numeric style");
        assertEq("Damage: +250", result.restoreNumbers("Damage: {0}"),
                "document restored text");
        assertEq("Damage: +250", StyledTextDocument.plain("Damage: +250")
                .protectNumbers().document().plainText(),
                "document mixed text unchanged");
    }

    private static void testOf_PlainNumericText_RemainsPlain() {
        System.out.print("  of() plain numeric text compatibility ... ");
        StyledText st = StyledText.of(Component.literal("3"));
        assertEq(0, st.numericValues().size(), "plain numeric is not protected");
        assertEq("3", st.snTemplate(), "plain numeric template");
    }

    private static void testDocument_TagStyledSegments() {
        System.out.print("  document styled segment tagging ... ");
        StyledTextDocument document = new StyledTextDocument(List.of(
                Segment.plain("A"),
                new Segment("B", TextStyle.color("#FF5555")),
                Segment.plain("C"),
                new Segment("D", TextStyle.color("#5555FF"))));

        StyledTextDocument.TaggedText tagged = document.tagStyledSegments();
        assertEq("A<s0>B</s0>C<s1>D</s1>", tagged.text(),
                "document tagged text");
        assertEq(4, tagged.segments().size(), "document tagged segment count");
        assertEq(-1, tagged.segments().get(0).styleId(),
                "plain segment id");
        assertEq(0, tagged.segments().get(1).styleId(),
                "first styled segment id");
        assertEq(1, tagged.segments().get(3).styleId(),
                "second styled segment id");
    }

    private static void testProtectedDocument_Exposed() {
        System.out.print("  protected document exposed ... ");
        Component c = Component.literal("Damage: ")
                .append(Component.literal("+250").setStyle(
                        Style.EMPTY.withColor(TextColor.fromRgb(0xFF5555))));
        StyledText st = StyledText.of(c);
        assertEq("Damage: {0}", st.protectedDocument().plainText(),
                "protected document text");
        assertEq(st.snTemplate(),
                st.protectedDocument().tagStyledSegments().text(),
                "SN derives from protected document");
    }

    private static void testTspSegments_DeriveFromProtectedDocument() {
        System.out.print("  TSP segments derive from document ... ");
        Component c = Component.literal("Damage: ")
                .append(Component.literal("+250").setStyle(
                        Style.EMPTY.withColor(TextColor.fromRgb(0xFF5555))));
        StyledText st = StyledText.of(c);
        assertEq(st.protectedDocument().segments().size(),
                st.tspSegments().size(), "TSP segment count");
        assertEq("{0}", st.tspSegments().get(1).text(),
                "TSP protected placeholder");
        assertEq(0xFF5555,
                st.tspSegments().get(1).style().colorHex().equals("#FF5555")
                        ? 0xFF5555 : -1,
                "TSP document color");
    }

    private static void testLineTemplate_UsesSharedProtection() {
        System.out.print("  LineTemplate shared protection ... ");
        Component c = Component.literal("Damage: ")
                .append(Component.literal("+250").setStyle(
                        Style.EMPTY.withColor(TextColor.fromRgb(0xFF5555))));
        LineTemplate template = LineTemplate.fromText(c);
        assertEq("Damage: <s0>{0}</s0>", template.getTemplate(),
                "LineTemplate shared template");
        assertTrue(template.hasVariables(),
                "LineTemplate shared numeric value");
    }

    private static void testOf_SnTemplate_Content() {
        System.out.print("  snTemplate content ... ");
        MutableComponent c = Component.empty();
        c.append(Component.literal("Prefix "));
        c.append(Component.literal("+100").setStyle(
                Style.EMPTY.withColor(TextColor.fromRgb(0xFF5555))));
        c.append(Component.literal(" suffix"));
        StyledText st = StyledText.of(c);
        String sn = st.snTemplate();
        assertTrue(sn.startsWith("Prefix "), "starts with plain prefix");
        assertTrue(sn.contains("<s0>"), "has s0 tag");
        assertTrue(sn.contains("{0}"), "has numeric placeholder");
        assertTrue(sn.endsWith(" suffix"), "ends with plain suffix");
    }

    private static void testOf_TspSegments_Content() {
        System.out.print("  tspSegments content ... ");
        MutableComponent c = Component.empty();
        c.append(Component.literal("Prefix "));
        c.append(Component.literal("+100").setStyle(
                Style.EMPTY.withColor(TextColor.fromRgb(0xFF5555))));
        c.append(Component.literal(" suffix"));
        StyledText st = StyledText.of(c);
        List<StyledSegment> segs = st.tspSegments();
        assertEq(3, segs.size(), "three segments");
        assertEq("Prefix ", segs.get(0).text(), "prefix text");
        assertTrue(segs.get(0).isPlain(), "prefix plain");
        assertEq("{0}", segs.get(1).text(), "numeric placeholder");
        assertTrue(!segs.get(1).isPlain(), "styled segment");
        assertEq(" suffix", segs.get(2).text(), "suffix text");
    }

    private static void testOf_RestoreNumbers() {
        System.out.print("  restoreNumbers ... ");
        MutableComponent c = Component.empty();
        c.append(Component.literal("Damage: "));
        c.append(Component.literal("+250").setStyle(
                Style.EMPTY.withColor(TextColor.fromRgb(0xFF5555))));
        c.append(Component.literal(" ("));
        c.append(Component.literal("+100%").setStyle(
                Style.EMPTY.withColor(TextColor.fromRgb(0x55FF55))));
        c.append(Component.literal(")"));
        StyledText st = StyledText.of(c);
        assertEq(2, st.numericValues().size(), "two numeric values");
        assertEq("+250", st.numericValues().get(0), "first value");
        assertEq("+100%", st.numericValues().get(1), "second value");

        String restored = st.restoreNumbers("Damage: {0} ({1})");
        assertEq("Damage: +250 (+100%)", restored, "restored numbers");
    }

    private static void testOf_RenderSn_Basic() {
        System.out.print("  renderSn basic ... ");
        MutableComponent c = Component.empty();
        c.append(Component.literal("Red").setStyle(
                Style.EMPTY.withColor(TextColor.fromRgb(0xFF5555))));
        StyledText st = StyledText.of(c);
        Component rendered = st.renderSn("<s0>Red</s0>", false);
        String legacy = StyleCodec.toLegacyString(rendered);
        assertTrue(legacy.contains("Red"), "rendered text");
    }

    private static void testOf_RenderSn_Paragraph() {
        System.out.print("  renderSn paragraph ... ");
        MutableComponent c = Component.empty();
        c.append(Component.literal("Line 1\nLine 2").setStyle(
                Style.EMPTY.withColor(TextColor.fromRgb(0xFF5555))));
        StyledText st = StyledText.of(c);
        Component rendered = st.renderSn(st.snTemplate(), true);
        String legacy = StyleCodec.toLegacyString(rendered);
        assertTrue(!legacy.contains("\n"), "paragraph flattened");
    }

    private static void testOf_RenderTsp_Basic() {
        System.out.print("  renderTsp basic ... ");
        MutableComponent c = Component.empty();
        c.append(Component.literal("Red").setStyle(
                Style.EMPTY.withColor(TextColor.fromRgb(0xFF5555))));
        StyledText st = StyledText.of(c);
        Component rendered = st.renderTsp(st.tspSegments(), false);
        String legacy = StyleCodec.toLegacyString(rendered);
        assertTrue(legacy.contains("Red"), "rendered text");
    }

    private static void testOfBossBar_DoesNotApplyRavengardDefault() {
        System.out.print("  ofBossBar keeps normal default style ... ");
        StyledText st = StyledText.ofBossBar(Component.literal("Hello"));
        TranslationFormat format = new TspFormat(tsp.TspEncoder.Policy.FULL, true);
        TranslationFormat.Encoded encoded = format.encode(st);
        Component rendered = format.decode(
                encoded.template().replace("Hello", "你好"),
                st, false, encoded.registryHash());

        assertTrue(rendered.getSiblings().get(0).getStyle().getColor() == null,
                "BossBar/dialogue adapter does not inject Ravengard gray");
    }

    private static void testOfRavengard_PreservesDefaultTextStyle() {
        System.out.print("  ofRavengard preserves default text style ... ");
        StyledText st = StyledText.ofRavengard(Component.literal("Hello"));
        TranslationFormat format = new TspFormat(tsp.TspEncoder.Policy.FULL, true);
        TranslationFormat.Encoded encoded = format.encode(st);
        Component rendered = format.decode(
                encoded.template().replace("Hello", "你好"),
                st, false, encoded.registryHash());

        assertEq(0xAAAAAA, rendered.getSiblings().get(0).getStyle().getColor().getValue(),
                "Ravengard bare text color");
    }

    private static void testOfRavengard_PreservesExplicitColor() {
        System.out.print("  ofRavengard preserves explicit color ... ");
        MutableComponent c = Component.empty()
                .append(Component.literal("Plain"))
                .append(Component.literal("Red").setStyle(
                        Style.EMPTY.withColor(TextColor.fromRgb(0xFF5555))));
        StyledText st = StyledText.ofRavengard(c);
        TranslationFormat format = new TspFormat(tsp.TspEncoder.Policy.FULL, true);
        TranslationFormat.Encoded encoded = format.encode(st);
        Component rendered = format.decode(
                encoded.template().replace("Plain", "普通").replace("Red", "红色"),
                st, false, encoded.registryHash());

        assertEq(0xAAAAAA, rendered.getSiblings().get(0).getStyle().getColor().getValue(),
                "Ravengard bare segment color");
        assertEq(0xFF5555, rendered.getSiblings().get(1).getStyle().getColor().getValue(),
                "Ravengard explicit segment color");
    }

    private static void testOf_ToMcStyle_Valid() {
        System.out.print("  toMcStyle valid ... ");
        tsp.Style tspStyle = tsp.Style.of("#FF5555");
        Style mcStyle = StyledText.toMcStyle(tspStyle);
        assertTrue(mcStyle.getColor() != null, "has color");
        assertEq(0xFF5555, mcStyle.getColor().getValue(), "color value");
    }

    private static void testOf_ToMcStyle_Empty() {
        System.out.print("  toMcStyle empty/null ... ");
        assertEq(Style.EMPTY, StyledText.toMcStyle(null), "null -> EMPTY");
        assertEq(Style.EMPTY, StyledText.toMcStyle(tsp.Style.EMPTY), "EMPTY -> EMPTY");
    }

    private static void assertEq(Object expected, Object actual, String label) {
        if (!expected.equals(actual)) {
            failed++;
            System.out.println("FAIL - " + label + ": expected <" + expected + "> got <" + actual + ">");
            return;
        }
        pass();
    }

    private static void assertTrue(boolean cond, String label) {
        if (!cond) {
            failed++;
            System.out.println("FAIL - " + label);
            return;
        }
        pass();
    }

    private static void pass() { passed++; }
}
