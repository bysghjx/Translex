package top.iencand.translex.client.translate.model;

import java.util.List;
import java.util.Objects;

/** Pure regression coverage for the positional SN wire helpers. */
public final class SnProtocolCodecTest {
    public static void main(String[] args) {
        StyledTextDocument source = new StyledTextDocument(List.of(
                Segment.plain("plain"),
                new Segment("red", TextStyle.color("#FF5555")),
                new Segment("bold", new TextStyle(null, true, false, false, false, false))));
        StyledTextDocument.TaggedText legacy = source.tagStyledSegments();
        SnProtocolCodec.Encoding encoded = SnProtocolCodec.encode(source);
        equal(legacy.text(), encoded.template(), "wire matches legacy document tagger");
        equal(legacy.segments(), encoded.taggedSegments(), "tagged segment positions match legacy tagger");
        expectUnsupported(() -> encoded.taggedSegments().clear(), "encoding segment list is immutable");

        equal(List.of(
                        new SnProtocolCodec.Fragment("bare ", null),
                        new SnProtocolCodec.Fragment("first", 0),
                        new SnProtocolCodec.Fragment(" between ", null),
                        new SnProtocolCodec.Fragment("second", 12),
                        new SnProtocolCodec.Fragment(" trailing", null)),
                SnProtocolCodec.parse("bare <s0>first</s0> between <s12>second</s12> trailing"),
                "parse preserves legacy tag and bare text boundaries");
        equal(List.of(new SnProtocolCodec.Fragment("x", 1)),
                SnProtocolCodec.parse("<s1>x</s1>"), "parse omits absent leading/trailing bare fragments");
        equal(List.of(), SnProtocolCodec.parse(""), "empty text has no fragments");
        expectUnsupported(() -> SnProtocolCodec.parse("<s1>x</s1>").clear(), "parsed fragments are immutable");

        equal("plainredbold", SnProtocolCodec.stripTags(encoded.template()), "strip valid tags");
        equal("broken", SnProtocolCodec.stripTags("<s2>broken"), "strip unmatched opening tag");
        check(SnProtocolCodec.hasSameStyleTags("<s1>a</s1><s1>b</s1><s3>c</s3>",
                "<s3>x</s3><s1>y</s1><s1>z</s1>"), "tag multiset accepts reorder");
        check(!SnProtocolCodec.hasSameStyleTags("<s1>a</s1>", "<s2>a</s2>"), "tag IDs remain positional");
        check(!SnProtocolCodec.hasSameStyleTags("<s1>a</s1>", "a"), "missing style tag rejected by existing cache helper");
        check(!SnProtocolCodec.hasSameStyleTags(null, ""), "null source rejected");
        System.out.println("SnProtocolCodecTest passed");
    }

    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }

    private static void equal(Object expected, Object actual, String message) {
        if (!Objects.equals(expected, actual)) {
            throw new AssertionError(message + ": expected=" + expected + ", actual=" + actual);
        }
    }

    private static void expectUnsupported(Runnable action, String message) {
        try {
            action.run();
            throw new AssertionError(message);
        } catch (UnsupportedOperationException expected) {
            // expected
        }
    }
}
