package top.iencand.translex.client.translate.provider;

/** Response usage accounting for DeepSeek and OpenAI-compatible providers. */
public final class OpenAiProviderTest {
    private OpenAiProviderTest() {
    }

    public static void main(String[] args) {
        OpenAiProvider provider = new OpenAiProvider();
        AiResponse deepSeek = provider.parseResponse("""
                {"choices":[{"message":{"content":"{\\"0\\":\\"你好\\"}"}}],
                 "usage":{"prompt_tokens":120,"completion_tokens":20,"total_tokens":140,
                          "prompt_cache_hit_tokens":80,"prompt_cache_miss_tokens":40}}
                """);
        assertEquals(80L, deepSeek.cached(), "DeepSeek top-level hit tokens");
        assertEquals(120L, deepSeek.prompt(), "input tokens");
        assertTrue(deepSeek.cacheUsageKnown(), "DeepSeek reports cache usage");

        AiResponse compatible = provider.parseResponse("""
                {"choices":[{"message":{"content":"ok"}}],
                 "usage":{"prompt_tokens":50,"completion_tokens":5,
                          "prompt_tokens_details":{"cached_tokens":30}}}
                """);
        assertEquals(30L, compatible.cached(), "OpenAI-compatible nested hit tokens");
        assertTrue(compatible.cacheUsageKnown(), "compatible provider reports cache usage");

        AiResponse both = provider.parseResponse("""
                {"choices":[{"message":{"content":"ok"}}],
                 "usage":{"prompt_tokens":50,"completion_tokens":5,
                          "prompt_tokens_details":{"cached_tokens":0},
                          "prompt_cache_hit_tokens":30}}
                """);
        assertEquals(30L, both.cached(), "native DeepSeek field takes precedence");
        AiResponse unknown = provider.parseResponse("""
                {"choices":[{"message":{"content":"ok"}}],
                 "usage":{"prompt_tokens":50,"completion_tokens":5}}
                """);
        assertTrue(!unknown.cacheUsageKnown(), "missing cache field must not count as a miss");

        AiResponse anthropic = new AnthropicProvider().parseResponse("""
                {"content":[{"type":"text","text":"ok"}],
                 "usage":{"input_tokens":20,"cache_creation_input_tokens":30,
                          "cache_read_input_tokens":50,"output_tokens":5}}
                """);
        assertEquals(100L, anthropic.prompt(), "Anthropic total input includes cache creation and reads");
        assertEquals(50L, anthropic.cached(), "Anthropic cache read tokens");
        assertTrue(anthropic.cacheUsageKnown(), "Anthropic reports cache usage");
        System.out.println("OpenAiProviderTest passed");
    }

    private static void assertEquals(long expected, long actual, String message) {
        if (expected != actual) {
            throw new AssertionError(message + ": expected " + expected + ", got " + actual);
        }
    }

    private static void assertTrue(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }
}
