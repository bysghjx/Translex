package top.iencand.translex.client.translate;

import java.util.Map;

/**
 * TranslationParser 的纯 JVM 回归测试。
 *
 * <p>错误分支只断言抛出 {@link TranslationParser.ParseException}，避免读取
 * 依赖 Minecraft 客户端语言环境的本地化错误消息。</p>
 */
public final class TranslationParserTest {

    private static int passed = 0;
    private static int failed = 0;

    public static void main(String[] args) {
        System.out.println("=== TranslationParser Tests ===\n");

        testStandardJsonWithChecksumTspToken();
        testMarkdownJsonCodeFence();
        testUnquotedNumericKeys();
        testArrayInput();
        testReplyBoundaries();
        testEmptyResponse();
        testInvalidResponse();

        System.out.println("\n---");
        System.out.println("Passed: " + passed + "  Failed: " + failed);
        if (failed > 0) System.exit(1);
        System.out.println("All TranslationParser tests passed.");
    }

    private static void testStandardJsonWithChecksumTspToken() {
        System.out.print("  standard JSON with checksum TSP token ... ");
        try {
            Map<Integer, String> result = new TranslationParser().parseDict(
                    "{\"0\":\"[[0:ab12cd34||生命：+40]]\",\"1\":\"[[1:ef56aa90||防御力：+30]]\"}",
                    2);
            assertEq(2, result.size(), "entry count");
            assertEq("[[0:ab12cd34||生命：+40]]", result.get(0), "checksum TSP token is preserved");
            assertEq("[[1:ef56aa90||防御力：+30]]", result.get(1), "second token is preserved");
        } catch (Exception e) {
            fail("unexpected exception: " + e.getClass().getSimpleName());
        }
    }

    private static void testMarkdownJsonCodeFence() {
        System.out.print("  Markdown JSON code fence ... ");
        try {
            Map<Integer, String> result = new TranslationParser().parseDict(
                    "Here is the result:\n```json\n{\"0\":\"你好\",\"1\":\"世界\"}\n```",
                    2);
            assertEq("你好", result.get(0), "first fenced value");
            assertEq("世界", result.get(1), "second fenced value");
        } catch (Exception e) {
            fail("unexpected exception: " + e.getClass().getSimpleName());
        }
    }

    private static void testUnquotedNumericKeys() {
        System.out.print("  unquoted numeric keys ... ");
        try {
            Map<Integer, String> result = new TranslationParser().parseDict(
                    "{0:\"生命：+40\",1:\"防御力：+30\"}",
                    2);
            assertEq("生命：+40", result.get(0), "first corrected key");
            assertEq("防御力：+30", result.get(1), "second corrected key");
        } catch (Exception e) {
            fail("unexpected exception: " + e.getClass().getSimpleName());
        }
    }

    private static void testReplyBoundaries() {
        TranslationParser parser = new TranslationParser();
        try {
            var array = parser.parseDict("[\"生命 {0}\", \"防御 {1}\"]", 2);
            assertEq("防御 {1}", array.get(1), "braces do not override the array root");
            var sparse = parser.parseDict("{0:\"name {0:1}\",1:123,2:true,3:null}", 4);
            assertEq(Map.of(0, "name {0:1}"), sparse, "only real string values are usable");
        } catch (Exception failure) {
            fail(failure.toString());
        }
        for (String reply : java.util.List.of("[\"first\",\"third\"]", "[1,2,3]",
                "{\"0\":\"a\",\"0\":\"b\"}", "{\"0\":\"a\",\"00\":\"b\"}", "{\"-1\":\"bad\"}")) {
            assertThrowsParseException(() -> parser.parseDict(reply, 3), "reject ambiguous entries");
        }
    }

    private static void testArrayInput() {
        System.out.print("  JSON array input ... ");
        try {
            Map<Integer, String> result = new TranslationParser().parseDict(
                    "[\"生命：+40\",\"防御力：+30\"]",
                    2);
            assertEq(2, result.size(), "entry count");
            assertEq("生命：+40", result.get(0), "first array value");
            assertEq("防御力：+30", result.get(1), "second array value");
        } catch (Exception e) {
            fail("unexpected exception: " + e.getClass().getSimpleName());
        }
    }

    private static void testEmptyResponse() {
        System.out.print("  empty response ... ");
        assertThrowsParseException(() -> new TranslationParser().parseDict("   ", 0),
                "empty response must fail");
    }

    private static void testInvalidResponse() {
        System.out.print("  invalid response ... ");
        assertThrowsParseException(() -> new TranslationParser().parseDict("not valid JSON", 0),
                "invalid response must fail");
    }

    private static void assertThrowsParseException(ThrowingRunnable action, String message) {
        try {
            action.run();
            fail(message);
        } catch (TranslationParser.ParseException expected) {
            pass();
        } catch (Exception unexpected) {
            fail(message + "; received " + unexpected.getClass().getSimpleName());
        }
    }

    private static void assertEq(Object expected, Object actual, String message) {
        if (expected == null ? actual == null : expected.equals(actual)) {
            pass();
        } else {
            fail(message + "; expected=" + expected + ", actual=" + actual);
        }
    }

    private static void pass() {
        passed++;
        System.out.println("OK");
    }

    private static void fail(String message) {
        failed++;
        System.out.println("FAIL (" + message + ")");
    }

    @FunctionalInterface
    private interface ThrowingRunnable {
        void run() throws Exception;
    }
}
