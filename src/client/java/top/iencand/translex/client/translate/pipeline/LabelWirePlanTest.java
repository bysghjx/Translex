package top.iencand.translex.client.translate.pipeline;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import top.iencand.translex.client.translate.TranslationParser;
import top.iencand.translex.client.translate.TranslationPrompts;
import top.iencand.translex.client.translate.TranslationRequestContext;
import top.iencand.translex.client.translate.cache.TranslationCacheKey;
import top.iencand.translex.client.translate.cache.TranslationSource;
import top.iencand.translex.client.translate.model.StyledText;
import top.iencand.translex.client.translate.model.TspFormat;
import tsp.TspEncoder;
import java.util.List;

import static top.iencand.translex.client.translate.cache.TranslationSource.*;

/** Exercise the exact pre-send and post-JSON path without credentials, a network or a running client. */
public final class LabelWirePlanTest {
    private static final String ZH = TranslationPrompts.DEFAULT_TARGET_LANGUAGE;

    public static void main(String[] args) throws Exception {
        for (var source : List.of(ENTITY_NAME, BOSSBAR_TITLE)) {
            var ctx = context(source, ZH, "keep", "", "HYBRID", true);
            var format = new TspFormat(TspEncoder.Policy.HYBRID, true);
            boolean boss = source == BOSSBAR_TITLE;
            var original = label(boss, false);
            var encoded = format.encode(original);
            String title = encoded.template();
            var key = TranslationCacheKey.fromRequest(source, title, format.id(), ctx);
            var plan = LabelWirePlan.prepare(source, ctx, List.of(title, "Wave starts {0}", "Fox"));
            check(plan != null && plan.rows().size() == 3, "eligible mixed batch");
            var row = plan.rows().getFirst();
            check(row.text().equals(boss ? "Sky Guardian" : "Ash Ranger"), "only the name goes over the wire");
            check(plan.prompt().contains("{0}") && !plan.prompt().contains("[["), "duration still protected");
            var sent = ctx.toRequest("{}", "test","test", plan.prompt());
            check(sent.systemPrompt().equals(plan.prompt()) && !plan.prompt().equals(ctx.systemPrompt()), "wire prompt isolated");
            check(key.storageKey().equals(TranslationCacheKey.fromRequest(source, title, format.id(), ctx).storageKey()),
                    "unchanged cache identity");
            String reply = row.restore(boss ? "天空守卫" : "灰烬游侠");
            check(reply.contains("[[") && reply.endsWith("❤]]"), "original style and health segment");
            var later = label(boss, true);
            check(format.encode(later).template().equals(title), "health, level and colour reuse template");
            var shown = format.decodeStrict(reply, later, false, null, null);
            check(shown != null && shown.getString().equals(boss ? "⚔ 天空守卫 47/100❤" : "[等级53] 灰烬游侠 47/100❤"),
                    "current numbers restored");
            var clock = plan.rows().get(1);
            check("还有 {0} 开始".equals(clock.restore("还有 {0} 开始")), "keep a timer in its grammatical context");
            for (var bad : List.of("静止", "缺项 {1}", "重复 {0} {0}", "多出 {0} {2}"))
                check(clock.restore(bad) == null, "invalid placeholders");
            for (var bad : List.of(" ", "§c红色", "颜色\n变了", "注入 {0}", " [[0||新增]]", "<s0>标记</s0>",
                    "文\\字", "/command", "伪造 44/50❤", " 不应清理"))
                check(row.restore(bad) == null, "unsolicited markup or stat: " + bad);
            var plain = LabelWirePlan.prepare(source, ctx, List.of("Sky Guardian {0}/{1}❤", "Sky Guardian"));
            check(!plain.prompt().contains("placeholders"), "skip absent syntax instructions");
            check(plain.rows().get(0).restore("天空守卫").equals("天空守卫 {0}/{1}❤"), "plain health restored");
            check(plain.rows().get(1).restore("天空守卫").equals("天空守卫"), "same text, independent metadata");
            for (var unsafe : List.of("[[0:0123||Red]][[1:1234||Blue]]","[[0||No checksum]]","Score: {0}/{1}",
                    "A\nB","Guide §aHere","[Guild] Ranger","Name {0} or {1}", "[[broken","R2D2"))
                check(LabelWirePlan.prepare(source,ctx,List.of("Blue Knight",unsafe)) == null,"whole batch fallback");
            for (var other : List.of(context(source, ZH, "keep", "custom", "HYBRID", true),
                    context(source, "English", "keep","","HYBRID",true),
                    context(source, ZH, "translate","","HYBRID",true),
                    context(source, ZH, "item_only","","HYBRID",true),
                    context(source, ZH, "keep","","TSP",true),
                    context(source, ZH, "keep","","HYBRID",false)))
                check(LabelWirePlan.prepare(source,other,List.of("Blue Knight"))==null,"respect existing policy");
            check(LabelWirePlan.prepare(NPC_DIALOGUE,ctx,List.of("Hello"))==null,"other sources unaffected");
        }

        var parser = new TranslationParser();
        String json = "{\"0\":\"§cTest\",\"1\":\" Good \",\"2\":\"\\u00a7eTest\"}";
        var raw = parser.parseRawDict(json, 3);
        check(raw.get(0).startsWith("§") && raw.get(2).startsWith("§") && raw.get(1).equals(" Good "), "guard before cleanup");
        check(parser.parseDict(json,3).get(0).equals("Test"),"legacy parser still cleans");
        for (String bad : List.of("{\"0\":\"a\",\"0\":\"b\"}","{\"3\":false}","[\"first\"]")) {
            try { parser.parseRawDict(bad,2); throw new AssertionError("ambiguous response"); }
            catch (TranslationParser.ParseException expected) { }
        }
        System.out.println("LabelWirePlanTest passed");
    }

    private static StyledText label(boolean boss, boolean changed) {
        String name = boss ? "⚔ Sky Guardian " : (changed ? "[Lv53] " : "[Lv30] ") + "Ash Ranger ";
        return StyledText.ofBossBar(Component.literal(name).withStyle(changed ? ChatFormatting.AQUA : ChatFormatting.GOLD)
                .append(Component.literal(changed ? "47/100❤" : "90/100❤")
                        .withStyle(changed ? ChatFormatting.RED : ChatFormatting.GREEN)));
    }

    private static TranslationRequestContext context(TranslationSource source, String lang, String proper,
                                                     String extra, String protocol, boolean checksum) {
        String full = source == BOSSBAR_TITLE ? TranslationPrompts.bossBarSystemPromptTsp(lang, proper)
                : TranslationPrompts.entitySystemPromptTsp(lang, proper);
        return new TranslationRequestContext("test","http://localhost","test","openai",256,"",0.0,
                false,false,protocol,checksum,"temporary",lang,full,extra);
    }

    private static void check(boolean flag, String message) {
        if (!flag) throw new AssertionError(message);
    }
}
