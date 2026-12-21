package top.iencand.translex.client.translate.model;

/**
 * Regression test for preventing serialized cache entries from reaching
 * player-facing chat output.
 */
public final class CacheDisplayBoundaryTest {

    private CacheDisplayBoundaryTest() {
    }

    public static void main(String[] args) {
        TranslationCacheEntry entry = new TranslationCacheEntry(
                "HYBRID",
                "[[0:abcd||能力：[[1:beef||冲刺]]]]",
                "registry-hash",
                true);
        String serialized = entry.toJson();

        assertTrue(TranslationCacheEntry.isInternalCachePayload(serialized),
                "serialized cache entry is recognized as internal");
        assertTrue(TranslationCacheEntry.displayTextOrNull(serialized) == null,
                "serialized cache entry is never displayable");
        assertTrue(TranslationCacheEntry.parse(serialized) != null,
                "valid cache entry remains parseable");
        assertTrue(TranslationCacheEntry.displayTextOrNull(
                        "  \n" + serialized + "\n  ") == null,
                "whitespace-wrapped cache entry is never displayable");

        assertTrue(TranslationCacheEntry.parse("{\"format\":\"HYBRID\"}") == null,
                "cache JSON without a template is rejected");
        assertTrue(TranslationCacheEntry.parse("{\"format\":\"HYBRID\",\"template\":") == null,
                "malformed cache JSON is rejected");
        assertTrue(TranslationCacheEntry.isInternalCachePayload(
                        "{\"format\":\"HYBRID\",\"template\":"),
                "malformed cache-shaped JSON is recognized as internal");
        assertTrue(TranslationCacheEntry.displayTextOrNull(
                        "{\"format\":\"HYBRID\",\"template\":") == null,
                "malformed cache-shaped JSON is not displayable");
        assertTrue(TranslationCacheEntry.parse("{\"template\":\"[[0||译文]]\"}") == null,
                "JSON with only a template marker is rejected as an incomplete cache entry");
        assertTrue(TranslationCacheEntry.displayTextOrNull(
                        "{\"template\":\"[[0||译文]]\"}") == null,
                "JSON with only a template marker is not displayable");
        assertTrue(TranslationCacheEntry.parse(
                        "{\"v\":\"<s0>旧译文</s0>\",\"s\":{}}") != null,
                "legacy serialized SN cache entry remains parseable");
        assertTrue(TranslationCacheEntry.displayTextOrNull(
                        "{\"v\":\"<s0>旧译文</s0>\",\"s\":{}}") == null,
                "legacy serialized SN cache entry is not displayable as raw JSON");
        assertTrue(TranslationCacheEntry.displayTextOrNull(
                        "{\"message\":\"普通 JSON 文本\"}") != null,
                "ordinary JSON without cache markers remains displayable");

        String legacyText = "<s0>普通旧缓存文本</s0>";
        assertEquals(legacyText, TranslationCacheEntry.displayTextOrNull(legacyText),
                "legacy non-JSON cache text remains displayable");
        assertEquals("普通文本", TranslationCacheEntry.displayTextOrNull("普通文本"),
                "ordinary translated text remains displayable");

        System.out.println("CacheDisplayBoundaryTest passed");
    }

    private static void assertEquals(Object expected, Object actual, String message) {
        if (!java.util.Objects.equals(expected, actual)) {
            throw new AssertionError(message + ": expected " + expected + ", got " + actual);
        }
    }

    private static void assertTrue(boolean value, String message) {
        if (!value) {
            throw new AssertionError(message);
        }
    }
}
