package top.iencand.translex.client.translate.pipeline;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import top.iencand.translex.client.config.ModConfig;
import top.iencand.translex.client.translate.TranslationPrompts;
import top.iencand.translex.client.translate.TranslationRequestContext;
import top.iencand.translex.client.translate.TranslationService;
import top.iencand.translex.client.translate.chat.NpcDialogue;
import top.iencand.translex.client.translate.render.ChatRenderer;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/** Exercise the real format, persistent cache boundary and reply queue without the game or HTTP. */
public final class NpcDialoguePipelineTest {
    public static void main(String[] args) throws Exception {
        var constructor = ModConfig.class.getDeclaredConstructor();
        constructor.setAccessible(true);
        var config = constructor.newInstance();
        var field = ModConfig.class.getDeclaredField("instance");
        field.setAccessible(true);
        field.set(null, config);
        check(config.enableNpcTranslation, "tagged dialogue enabled by default");
        check(!NpcDialogue.automatic("[NPC] Farmer: Hello!"), "missing key keeps manual route");
        config.apiKey = "test-only";
        for (String text : List.of("Alex: Hello", "<Alex> [NPC] Bob: Hi", "[VIP] Alex: Hello",
                "[NPC] : Hello", "[NPC] Bob: ", "[NPC] Bob: 123!", "[NPC] Bob: /warp market",
                "/msg [NPC] Bob: Hi", "[NPC] Bob: Hi\nAlex: text", "[1/2] Bob: Hi",
                "[NPC] Bob: " + "a".repeat(513))) {
            check(!NpcDialogue.automatic(text), "ordinary or unsupported message: " + text);
        }
        var line = Component.literal("[NP").withStyle(ChatFormatting.GOLD)
                .append(Component.literal("C] Bob: ").withStyle(s -> s.withClickEvent(new ClickEvent.RunCommand("/test"))))
                .append(Component.literal("Hello 12").withStyle(ChatFormatting.GREEN));
        var dialog = NpcDialogue.parse(line);
        check(dialog != null && dialog.prefix().getString().equals("[NPC] Bob: "), "split colored prefix");
        check(dialog.speech().getString().equals("Hello 12"), "speech only");
        check(line.getSiblings().getFirst().getStyle().getClickEvent() != null, "server actions unchanged");
        check(dialog.prefix().getSiblings().stream().noneMatch(c -> c.getStyle().getClickEvent() != null),
                "no duplicate click events");
        check(NpcDialogue.parse(Component.literal("§e[npc] §aMayor Li§f：§bHello!")).speech().getString()
                .equals("Hello!"), "legacy formatting and fullwidth punctuation");
        check(NpcDialogue.automatic("【NPC】角色：你好"), "fullwidth brackets");
        config.enableNpcTranslation = false;
        check(!NpcDialogue.automatic("[NPC] Bob: Hello"), "independent toggle");
        config.ravengardMode = true;
        check(NpcDialogue.parse(Component.literal("[1/2] Bob: Hello")).ravengard(), "Ravengard still works");
        config.ravengardMode = false;
        config.enableNpcTranslation = true;
        for (String format : List.of("HYBRID", "TSP", "sN")) {
            config.styleProtocol = format;
            verifyDelivery(config, dialog);
        }
        System.out.println("NpcDialoguePipelineTest passed");
    }

    private static void verifyDelivery(ModConfig config, NpcDialogue dialogue) {
        var service = TranslationService.withCache();
        var requests = new Requests(service);
        var output = new Output();
        var pipe = new NpcDialoguePipeline(service, tsp.RecoveryStats.getInstance(), requests, output);
        try {
            pipe.resolve(dialogue);
            pipe.resolve(dialogue);
            pipe.resolve(tagged("Guide", "Follow me"));
            check(requests.calls.size() == 2, "suppress duplicate in flight");
            String payload = requests.calls.getFirst().text;
            check(!payload.contains("Bob") && !payload.contains("NPC") && payload.contains("{0}"), "scope and numbers");
            requests.reply(1, "Follow me", "跟我来");
            check(output.lines.isEmpty(), "later response waits");
            requests.reply(0, "Hello", "你好");
            check(output.lines.equals(List.of("[NPC] Bob: 你好 12", "[NPC] Guide: 跟我来")),
                    "arrival order and speaker identity " + output.lines);
            pipe.resolve(tagged("Other", "Follow me"));
            check(output.lines.getLast().equals("[NPC] Other: 跟我来") && requests.calls.size() == 2,
                    "reuse translation with the current speaker");
            pipe.resolve(tagged("Joe", "Pay 20 coins"));
            requests.reply(2, "{0}", "250");
            check(output.lines.size() == 3, "reject damaged numbers");
            pipe.resolve(tagged("Joe", "Pay 20 coins"));
            requests.calls.get(3).result.complete(null);
            pipe.resolve(tagged("Joe", "Pay 20 coins"));
            requests.reply(4, "Pay", "支付");
            check(output.lines.getLast().equals("[NPC] Joe: 支付 20 coins"), "failure can retry");
            pipe.resolve(tagged("Joe", "Pay 30 coins"));
            check(output.lines.getLast().equals("[NPC] Joe: 支付 30 coins") && requests.calls.size() == 5,
                    "current numbers restored from cache");
            pipe.resolve(tagged("Bob", "Another"));
            config.enableNpcTranslation = false;
            requests.reply(5, "Another", "另一句");
            config.enableNpcTranslation = true;
            pipe.resolve(tagged("Bob", "Depart"));
            pipe.invalidateSession();
            requests.reply(6, "Depart", "离开");
            check(output.lines.size() == 5, "toggle and disconnect suppress late results");
        } finally {
            pipe.shutdown();
            service.shutdown();
        }
    }

    private static NpcDialogue tagged(String name, String text) {
        return NpcDialogue.parse(Component.literal("[NPC] " + name + ": " + text));
    }

    private record Call(String text, CompletableFuture<String> result) {}

    private static final class Requests extends BatchDispatcher {
        final List<Call> calls = new ArrayList<>();
        Requests(TranslationService service) {
            super(new PipelineConfig("test", 50,
                    c -> TranslationPrompts.npcDialogueSystemPrompt(c.targetLanguage, c.properNounMode),
                    c -> c.userChatPrompt, "NpcTest"), service, Runnable::run, ignored -> {}, () -> {}, () -> {});
        }
        @Override public CompletableFuture<String> submitForTranslation(String text, String format,
                String original, TranslationRequestContext context, java.util.function.BooleanSupplier needed) {
            Call call = new Call(text, new CompletableFuture<>());
            calls.add(call);
            return call.result;
        }
        void reply(int index, String old, String translated) {
            Call call = calls.get(index);
            call.result.complete(call.text.replace(old, translated));
        }
    }

    private static final class Output extends ChatRenderer {
        final List<String> lines = new ArrayList<>();
        @Override public void renderResult(String original, Component translated, String id) {
            lines.add(translated.getString());
        }
    }

    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }
}
