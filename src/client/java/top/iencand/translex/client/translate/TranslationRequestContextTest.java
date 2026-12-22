package top.iencand.translex.client.translate;

import top.iencand.translex.client.config.ModConfig;

/**
 * 纯 JVM 回归测试：请求上下文必须在提交时复制配置，之后不受原对象修改影响。
 */
public final class TranslationRequestContextTest {

    private TranslationRequestContextTest() {
    }

    public static void main(String[] args) {
        ModConfig config = newConfig();
        TranslationRequestContext context = TranslationRequestContext.fromConfig(
                config, "system-v1", "user-v1");

        config.apiUrl = "https://new.example.invalid";
        config.modelName = "new-model";
        config.temperature = 0.9;
        config.structuredOutput = true;
        config.debug = true;
        config.userChatPrompt = "changed";
        config.styleProtocol = "SN";
        config.tspChecksum = false;
        config.outputMode = "permanent";
        config.targetLanguage = "Japanese";

        TranslationRequest request = context.toRequest("payload", "key", "display");
        assertEquals("https://old.example.invalid", request.apiUrl(), "API URL is snapshotted");
        assertEquals("old-model", request.model(), "model is snapshotted");
        assertEquals(0.2, request.temperature(), "temperature is snapshotted");
        assertTrue(!request.structuredOutput(), "structured output is snapshotted");
        assertTrue(!request.debugMode(), "debug mode is snapshotted");
        assertEquals("HYBRID", context.protocolId(), "protocol is snapshotted");
        assertTrue(context.tspChecksum(), "TSP checksum is snapshotted");
        assertEquals("chat", context.outputMode(), "output mode is snapshotted");
        assertEquals("Chinese", context.targetLanguage(), "target language is snapshotted");
        assertEquals("system-v1", request.systemPrompt(), "system prompt is snapshotted");
        assertEquals("user-v1", request.optionalUserPrompt(), "user prompt is snapshotted");
        assertEquals("payload", request.userContent(), "payload is supplied separately");

        config.styleProtocol = "TSP-FULL";
        TranslationRequestContext fullAlias = TranslationRequestContext.fromConfig(
                config, "system-v2", null);
        assertEquals("TSP", fullAlias.protocolId(),
                "TSP-FULL is canonicalized in the request snapshot");

        config.styleProtocol = "TSP-HYBRID";
        TranslationRequestContext hybridAlias = TranslationRequestContext.fromConfig(
                config, "system-v3", null);
        assertEquals("HYBRID", hybridAlias.protocolId(),
                "TSP-HYBRID is canonicalized in the request snapshot");

        config.styleProtocol = "unsupported";
        TranslationRequestContext unsupported = TranslationRequestContext.fromConfig(
                config, "system-v4", null);
        assertEquals("SN", unsupported.protocolId(),
                "unsupported protocols use the SN snapshot fallback");

        System.out.println("TranslationRequestContext tests: passed=15 failed=0");
    }

    private static ModConfig newConfig() {
        try {
            java.lang.reflect.Constructor<ModConfig> constructor =
                    ModConfig.class.getDeclaredConstructor();
            constructor.setAccessible(true);
            ModConfig config = constructor.newInstance();
            config.apiUrl = "https://old.example.invalid";
            config.modelName = "old-model";
            config.temperature = 0.2;
            config.structuredOutput = false;
            config.debug = false;
            config.styleProtocol = "HYBRID";
            config.tspChecksum = true;
            config.outputMode = "chat";
            config.targetLanguage = "Chinese";
            return config;
        } catch (ReflectiveOperationException exception) {
            throw new AssertionError("Could not create test config", exception);
        }
    }

    private static void assertEquals(Object expected, Object actual, String message) {
        if (!java.util.Objects.equals(expected, actual)) {
            throw new AssertionError(message + " (expected=" + expected + ", actual=" + actual + ")");
        }
    }

    private static void assertTrue(boolean value, String message) {
        if (!value) {
            throw new AssertionError(message);
        }
    }
}
