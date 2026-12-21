package top.iencand.translex.client.web;

import top.iencand.translex.client.translate.cache.TranslationCacheManager;

/**
 * Web Debug 运行时开关与控制台历史的纯 JVM 回归测试。
 */
public final class WebDebugModeTest {

    private WebDebugModeTest() {
    }

    public static void main(String[] args) throws Exception {
        WebDebugMode.setEnabled(false);
        ConsoleBroadcaster.clearHistory();

        assertTrue(!WebDebugMode.isEnabled(), "Web Debug starts disabled");
        ConsoleBroadcaster.broadcast("DEBUG", "hidden while disabled");
        assertEquals(0, ConsoleBroadcaster.getHistorySize(),
                "disabled DEBUG messages are not recorded");

        ConsoleBroadcaster.broadcast("INFO", "info is retained");
        assertEquals(1, ConsoleBroadcaster.getHistorySize(),
                "INFO messages are retained while debug is disabled");

        WebDebugMode.setEnabled(true);
        assertTrue(WebDebugMode.isEnabled(), "Web Debug can be enabled at runtime");
        ConsoleBroadcaster.broadcast("DEBUG", "visible while enabled");
        assertEquals(2, ConsoleBroadcaster.getHistorySize(),
                "enabled DEBUG messages are recorded");

        WebDebugMode.setEnabled(false);
        ConsoleBroadcaster.broadcast("DEBUG", "hidden after disabling");
        assertEquals(2, ConsoleBroadcaster.getHistorySize(),
                "disabling does not clear existing history");

        ConsoleBroadcaster.clearHistory();
        assertEquals(0, ConsoleBroadcaster.getHistorySize(),
                "history can be cleared");

        WebDebugMode.setEnabled(true);
        TranslationCacheManager cache = new TranslationCacheManager();
        cache.putByCacheKey("screen:debug-cache-check", "原样返回");
        assertEquals("原样返回", cache.getByCacheKey("screen:debug-cache-check"),
                "Web Debug must keep local cache reads and writes enabled");
        cache.shutdown();
        WebDebugMode.setEnabled(false);
        checkSlowClient();
        System.out.println("WebDebugModeTest passed");
    }

    private static void checkSlowClient() throws Exception {
        var blocked = new java.util.concurrent.CountDownLatch(1);
        var release = new java.util.concurrent.CountDownLatch(1);
        var delivered = new java.util.concurrent.CountDownLatch(1);
        var slow = new java.io.OutputStream() {
            @Override public void write(int value) throws java.io.IOException {
                blocked.countDown();
                try {
                    if (!release.await(3, java.util.concurrent.TimeUnit.SECONDS)) throw new java.io.IOException();
                } catch (InterruptedException stopped) { throw new java.io.IOException(stopped); }
            }
        };
        var fast = new java.io.ByteArrayOutputStream() {
            @Override public void flush() {
                if (toString(java.nio.charset.StandardCharsets.UTF_8).contains("fast-connection")) delivered.countDown();
            }
        };
        ConsoleBroadcaster.addClient(slow);
        try {
            assertTrue(blocked.await(2, java.util.concurrent.TimeUnit.SECONDS), "simulate blocked SSE output");
            ConsoleBroadcaster.addClient(fast);
            var publisher = Thread.ofVirtual().start(() -> ConsoleBroadcaster.broadcast("INFO", "fast-connection"));
            publisher.join(1000);
            assertTrue(!publisher.isAlive(), "blocked output must not hold the publisher");
            assertTrue(delivered.await(1, java.util.concurrent.TimeUnit.SECONDS), "other clients receive the line");
        } finally {
            release.countDown();
            ConsoleBroadcaster.removeClient(slow);
            ConsoleBroadcaster.removeClient(fast);
        }
    }

    private static void assertEquals(int expected, int actual, String message) {
        if (expected != actual) {
            throw new AssertionError(message + ": expected " + expected + ", got " + actual);
        }
    }

    private static void assertEquals(String expected, String actual, String message) {
        if (!expected.equals(actual)) {
            throw new AssertionError(message + ": expected " + expected + ", got " + actual);
        }
    }

    private static void assertTrue(boolean value, String message) {
        if (!value) {
            throw new AssertionError(message);
        }
    }
}
