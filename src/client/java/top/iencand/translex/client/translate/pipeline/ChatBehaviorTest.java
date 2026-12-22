package top.iencand.translex.client.translate.pipeline;

import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.minecraft.network.chat.Component;
import top.iencand.translex.client.config.ModConfig;
import top.iencand.translex.client.listener.AutoChatHandler;
import top.iencand.translex.client.translate.TranslationSplitter;

import java.util.ArrayList;
import java.util.List;

public final class ChatBehaviorTest {
    public static void main(String[] args) throws Exception {
        var ctor = ModConfig.class.getDeclaredConstructor();
        ctor.setAccessible(true);
        ModConfig config = ctor.newInstance();
        var instance = ModConfig.class.getDeclaredField("instance");
        instance.setAccessible(true);
        instance.set(null, config);
        new AutoChatHandler();
        var event = ClientReceiveMessageEvents.MODIFY_GAME.invoker();
        Component npc = Component.literal("[NPC] Merchant: Hello");
        Component page = Component.literal("[1/2] Merchant: Hello");
        check(event.modifyReceivedGameMessage(npc, false) != npc, "no key leaves manual button");
        config.apiKey = "fixture";
        check(event.modifyReceivedGameMessage(npc, false) == npc, "original NPC message preserved");
        check(event.modifyReceivedGameMessage(page, false) != page, "manual button if page mode is off");
        config.ravengardMode = true;
        check(event.modifyReceivedGameMessage(page, false) == page, "Ravengard handles own pages");
        config.enableNpcTranslation = false;
        check(event.modifyReceivedGameMessage(npc, false) != npc, "manual fallback after toggle");
        check(event.modifyReceivedGameMessage(npc, true) == npc, "action bar excluded");
        var splitter = new TranslationSplitter();
        for (String text : List.of("Привет","你好","こんにちは","안녕하세요","Hello")) {
            check(splitter.split(text, s -> s, false).needsTranslation(), "manual Unicode input " + text);
        }
        check(!splitter.split("123% +++", s -> s, false).needsTranslation(), "numbers alone");
        var split = splitter.split("first\n---\nsecond\nthird", s -> s, false);
        check("first\n---\nsecond\nthird".equals(splitter.merge(split, "第一")), "ambiguous missing lines");
        check("first\n---\nsecond\nthird".equals(splitter.merge(split, "第一\n第三")), "missing middle line");
        check("第一\n补充\n---\nsecond\n第三".equals(splitter.mergeIndexed(split,
                java.util.Arrays.asList("第一\n补充", null, "第三"))), "reflows stay with their explicit line IDs");
        check("first\n---\nsecond\nthird".equals(splitter.merge(split, null)), "missing response");
        check("第一\n---\nsecond\n第三".equals(splitter.merge(split, "第一\n\n第三")), "empty middle line");
        for (int size : List.of(79, 80)) {
            String sample = "Alice: " + "x".repeat(size - 7);
            check("Alice: ".equals(ChatTranslationPipeline.playerPrefix(sample, "Alice"::equals)), "keep speaker");
        }
        check(ChatTranslationPipeline.playerPrefix("Quest: Win", name -> false).isEmpty(), "quest stays translatable");
        check(ChatTranslationPipeline.safeToSend("a".repeat(256)), "exact boundary");
        String longText = "x".repeat(255) + "😀!";
        check(longText.equals(ChatTranslationPipeline.cleanSayResult(longText)), "draft never split");
        for (String invalid : List.of(longText, "\n", "/command", "one\ntwo", "[DEBUG] preview", "{\"english\":\"ok\"}", "[\"ok\"]", "原文", "```json")) {
            check(!ChatTranslationPipeline.safeToSend(invalid), "unsafe draft stays local");
        }
        var queue = new OrderedChatQueue<String>();
        List<String> sent = new ArrayList<>();
        var first = queue.reserve("a", sent::add);
        var second = queue.reserve("b", sent::add);
        check(queue.reserve("a", sent::add) == null, "no repeated send while pending");
        second.accept("second");
        check(sent.isEmpty(), "wait for earlier text");
        first.accept("first");
        first.accept("duplicate");
        check(sent.equals(List.of("first", "second")), "ordered at most once");
        var old = queue.reserve("old", sent::add);
        queue.clear();
        old.accept("old");
        check(sent.size() == 2, "no stale delivery");
        System.out.println("ChatBehaviorTest passed");
    }

    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }
}
