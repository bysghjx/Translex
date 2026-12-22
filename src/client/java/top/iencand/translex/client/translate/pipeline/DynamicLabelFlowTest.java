package top.iencand.translex.client.translate.pipeline;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import top.iencand.translex.client.config.ModConfig;
import top.iencand.translex.client.translate.cache.DynamicLabelGate;
import top.iencand.translex.client.translate.cache.TranslationSource;
import top.iencand.translex.client.translate.entity.EntityTranslationGate;
import top.iencand.translex.client.translate.model.StyledText;
import top.iencand.translex.client.translate.model.TspFormat;
import tsp.TspEncoder;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/** Deterministic coverage of timing and identity. The client probe covers the actual render hooks. */
public final class DynamicLabelFlowTest {
    private static final long MS = TimeUnit.MILLISECONDS.toNanos(1);

    public static void main(String[] args) throws Exception {
        testQueue();
        testVisibilityAndRecovery();
        testQueuedVisibility();
        testRotation();
        testNumbers();
        testRenderSnapshot();
        System.out.println("DynamicLabelFlowTest passed");
    }

    private static void testQueue() {
        var window = new LabelBatchWindow(900, TranslationSource.ENTITY_NAME, () -> true);
        window.enqueue(0);
        check(window.remaining(0) == 225 * MS, "isolated labels have a short initial window");
        for (int i = 1; i < 10; i++) {
            long now = i * 45 * MS;
            check(window.remaining(now) > 0, "a growing group stays in one batch");
            window.enqueue(now);
        }
        check(window.remaining(599 * MS) == MS, "collect a growing batch");
        check(window.remaining(600 * MS) == 0, "maximum collection window");
        window.dispatched(600 * MS);
        window.enqueue(610 * MS);
        check(window.remaining(620 * MS) == 880 * MS, "sustained input has a bounded dispatch rate");
        check(window.remaining(1500 * MS) == 0, "next burst can be sent");
        window.reset();
        for (int i = 0; i < 100; i++) window.enqueue((2000 + i * 5L) * MS);
        check(window.remaining(2600 * MS) == 0, "continuous arrivals cannot starve the first batch");
    }

    private static void testVisibilityAndRecovery() {
        var now = new AtomicLong();
        var gate = new EntityTranslationGate(16, now::get);
        check(gate.probe("label", true, true) == DynamicLabelGate.Probe.READ_CACHE, "cache available on first frame");
        gate.observeMiss("label");
        now.addAndGet(120 * MS);
        check(gate.probe("label", true, true) == DynamicLabelGate.Probe.WAIT, "still visible");
        now.addAndGet(140 * MS - 1);
        check(gate.probe("label", true, true) == DynamicLabelGate.Probe.WAIT, "skip frame flicker");
        now.incrementAndGet();
        check(gate.probe("label", true, true) == DynamicLabelGate.Probe.SUBMIT, "stable label qualifies");
        now.addAndGet(700 * MS);
        check(gate.probe("label", true, true) == DynamicLabelGate.Probe.READ_CACHE, "isolated glimpses expire");
        gate.unavailable("label");
        check(gate.probe("label", false, true) == DynamicLabelGate.Probe.WAIT, "no repeated reads without credentials");
        check(gate.probe("label", true, true) == DynamicLabelGate.Probe.READ_CACHE, "credentials wake the label");
        for (int delay : new int[]{10, 20, 40, 80, 120, 120}) {
            UUID id = UUID.randomUUID();
            gate.observeMiss("label");
            now.addAndGet(90 * MS);
            check(gate.claim(id, "Source", "label") == DynamicLabelGate.Claim.SUBMIT, "retry with new UUID");
            check(gate.probe("label", true, true) == DynamicLabelGate.Probe.WAIT, "a second UUID shares the request");
            check(gate.fail(gate.requestToken(id), id, "Source", "label", null), "failure accepted");
            now.addAndGet(TimeUnit.SECONDS.toNanos(delay) - 1);
            check(gate.probe("label", true, true) == DynamicLabelGate.Probe.WAIT, "throttle for " + delay);
            check(gate.probe("other", true, true) == DynamicLabelGate.Probe.READ_CACHE, "other names remain independent");
            now.incrementAndGet();
            check(gate.probe("label", true, true) == DynamicLabelGate.Probe.READ_CACHE, "cooldown expires");
        }
        var last = UUID.randomUUID();
        gate.claim(last, "Source", "label");
        gate.fail(last, "Source", "label", null);
        gate.clearFailures();
        check(gate.probe("label", true, true) == DynamicLabelGate.Probe.READ_CACHE, "settings refresh clears failures");
    }

    private static void testQueuedVisibility() {
        var clock = new AtomicLong();
        var gate = new EntityTranslationGate(16, clock::get);
        var id = UUID.randomUUID();
        gate.observeMiss("flash");
        clock.set(150 * MS);
        check(gate.probe("flash", true, true) == DynamicLabelGate.Probe.WAIT, "150ms flash stays local");
        clock.set(350 * MS);
        check(gate.probe("flash", true, true) == DynamicLabelGate.Probe.WAIT, "separate glimpses do not accumulate");
        clock.set(500 * MS);
        check(gate.probe("flash", true, true) == DynamicLabelGate.Probe.WAIT, "new interval must be continuous");
        clock.set(610 * MS);
        check(gate.probe("flash", true, true) == DynamicLabelGate.Probe.SUBMIT, "stable again");
        check(gate.claim(id, "Flicker", "flash") == DynamicLabelGate.Claim.SUBMIT, "single request");
        Object token = gate.requestToken(id);
        clock.set(760 * MS);
        check(gate.needed(token, "flash"), "tolerate frame jitter");
        check(gate.probe("flash", true, true) == DynamicLabelGate.Probe.WAIT, "still queued, same template visible");
        clock.set(910 * MS);
        check(gate.needed(token, "flash"), "another render kept the template live");
        clock.set(930 * MS);
        check(!gate.needed(token, "flash"), "drop expired task before sending");
        gate.discard(token, id, "flash");
        check(gate.probe("flash", true, true) == DynamicLabelGate.Probe.READ_CACHE, "no failure penalty for disappearance");
        gate.observeMiss("explicit");
        check(gate.probe("explicit", true, false) == DynamicLabelGate.Probe.SUBMIT, "confirmed access bypasses delay");
        gate.claim(id, "Known", "explicit");
        token = gate.requestToken(id);
        clock.addAndGet(5000 * MS);
        check(gate.needed(token, "explicit"), "confirmed request survives a queue wait");
        gate.clear();
        check(!gate.needed(token, "explicit"), "old world cannot request a retry");
        gate.observeMiss("slow");
        clock.addAndGet(200 * MS);
        check(gate.probe("slow", true, true, 200 * MS) == DynamicLabelGate.Probe.WAIT, "two frames at 5 FPS");
        clock.addAndGet(200 * MS);
        check(gate.probe("slow", true, true, 200 * MS) == DynamicLabelGate.Probe.SUBMIT, "5 FPS stays eligible");
        clock.addAndGet(500 * MS);
        check(gate.probe("slow", true, true, 500 * MS) == DynamicLabelGate.Probe.WAIT, "bounded frame grace");
    }

    private static void testRotation() {
        var gate = new EntityTranslationGate(4);
        var id = UUID.randomUUID();
        gate.claim(id, "First", "a");
        Object a = gate.requestToken(id);
        gate.claim(id, "Second", "b");
        Object b = gate.requestToken(id);
        check(gate.finishTemplate(a, "a", "第一"), "old title is reusable by its own template");
        check(!gate.complete(a, id, "First", "a", null, null, "第一", Component.literal("第一")), "never overwrite current title");
        check("第一".equals(gate.translatedTemplate("a")), "shared result present");
        check(gate.requestToken(id) == b, "new title still owns its slot");
        gate.clear();
        check(!gate.finishTemplate(b, "b", "第二"), "old world reply discarded");
        check(gate.translatedTemplate("a") == null, "world change clears in-memory shared results");
        for (int i = 0; i < 100; i++) {
            String key = "id" + i;
            gate.claim(id, "Name", key);
            gate.finishTemplate(gate.requestToken(id), key, "译文");
            gate.observeMiss("miss" + i);
        }
        check(gate.translatedTemplate("id0") == null && gate.translatedTemplate("id99") != null, "bounded template cache");
    }

    private static void testNumbers() {
        for (var policy : List.of(TspEncoder.Policy.FULL, TspEncoder.Policy.HYBRID)) {
            for (boolean checksum : List.of(true, false)) {
                var format = new TspFormat(policy, checksum);
                var first = StyledText.ofBossBar(Component.literal("[Lvl77] Wave 1h02m37s HP1250/2000").withStyle(ChatFormatting.RED));
                var next = StyledText.ofBossBar(Component.literal("[Lvl18] Wave 2m01s HP7/200").withStyle(ChatFormatting.AQUA));
                var before = format.encode(first);
                var after = format.encode(next);
                check(first.numericValues().equals(List.of("77", "1h02m37s", "1250", "2000")), "compact numbers protected");
                check(before.template().equals(after.template()), "time and digit count do not change identity");
                var shown = format.decodeStrict(before.template().replace("Wave", "波次"), next, false, null, null);
                check(shown != null && shown.getString().equals("[Lvl18] 波次 2m01s HP7/200"), "render current values");
            }
        }
        check(StyledText.ofBossBar(Component.literal("Player123 R2D2 Guard5")).numericValues().isEmpty(), "numeric names intact");
    }

    private static void testRenderSnapshot() throws Exception {
        var create = ModConfig.class.getDeclaredConstructor();
        create.setAccessible(true);
        var config = create.newInstance();
        var cache = new LabelRenderCache(2);
        var id = UUID.randomUUID();
        var text = Component.literal("White Bear").withStyle(ChatFormatting.GOLD);
        var reply = Component.literal("白熊");
        var prompt = PipelineConfig.labelPrompt((language, policy) -> language + ":" + policy);
        String initial = prompt.apply(config);
        check(initial == prompt.apply(config), "one label prompt per language and noun mode");
        config.properNounMode = "translated";
        check(!initial.equals(prompt.apply(config)), "setting change rebuilds prompt");
        cache.waiting(id, text, config, "pending");
        check("pending".equals(cache.find(id, text.copy(), config).pendingKey()), "same pending label can reuse its key");
        cache.remember(id, text, config, reply);
        check(cache.find(id, text.copy(), config).result() == reply, "equal new text object hits");
        text.withStyle(ChatFormatting.AQUA);
        check(cache.find(id, text, config) == null, "in-place color changes are detected");
        cache.remember(id, text, config, reply);
        text.append(" 20");
        check(cache.find(id, text, config) == null, "in-place content changes are detected");
        cache.remember(id, text, config, reply);
        config.targetLanguage = "Japanese";
        check(cache.find(id, text, config) == null, "language change cannot reuse a rendered component");
        cache.remember(id, text, config, reply);
        config.userChatPrompt = "Updated";
        check(cache.find(id, text, config) == null, "prompt change cannot reuse a rendered component");
        cache.clear();
        check(cache.find(id, text, config) == null, "session ended");
    }

    private static void check(boolean valid, String message) {
        if (!valid) throw new AssertionError(message);
    }
}
