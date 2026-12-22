package top.iencand.translex.client.translate.pipeline;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import okio.Buffer;
import top.iencand.translex.client.translate.TranslationPrompts;
import top.iencand.translex.client.translate.TranslationRequestContext;
import top.iencand.translex.client.translate.TranslationRequesterLifecycleTest.FakeCall;
import top.iencand.translex.client.translate.TranslationRequesterLifecycleTest.Harness;
import top.iencand.translex.client.translate.cache.TranslationSource;

import java.net.ConnectException;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import top.iencand.translex.client.translate.RequestPriority;
import top.iencand.translex.client.translate.TranslationResult;
import top.iencand.translex.client.translate.TranslationService;
import top.iencand.translex.client.translate.RequestRows;

public final class BatchSchedulingTest {
    private static final Gson JSON = new Gson();
    public static void main(String[] args) throws Exception {
        for (var source : List.of(TranslationSource.BOSSBAR_TITLE, TranslationSource.ENTITY_NAME)) {
            for (int status : new int[]{429, 503, 0}) {
                filteredRetry(source, status, List.of(9));
                filteredRetry(source, status, List.of(1, 4, 7));
                filteredRetry(source, status, List.of());
            }
        }
        saturatedPipelines();
        promoteWarmup();
        sharedRows();
        collision(false);
        collision(true);
        System.out.println("BatchSchedulingTest passed");
    }

    private static BatchDispatcher labels(Harness h, TranslationSource source, AtomicInteger tasks) {
        var cfg = new PipelineConfig("TEST", 900, c -> "", c -> "", "LabelTest", source == TranslationSource.BOSSBAR_TITLE
                ? RequestPriority.VISIBLE : RequestPriority.BACKGROUND);
        return new BatchDispatcher(cfg, h.service, Runnable::run, ignored -> {},
                tasks::incrementAndGet, tasks::decrementAndGet, new LabelBatchWindow(900, source, () -> true));
    }

    private static TranslationRequestContext context(TranslationSource source) {
        String lang = TranslationPrompts.DEFAULT_TARGET_LANGUAGE;
        String prompt = source == TranslationSource.BOSSBAR_TITLE
                ? TranslationPrompts.bossBarSystemPromptTsp(lang, "keep")
                : TranslationPrompts.entitySystemPromptTsp(lang, "keep");
        return new TranslationRequestContext("fixture", "https://test.invalid/v1", "model", "openai",
                2000, "", 0, false, false, "HYBRID", true, "permanent", lang, prompt, "");
    }

    private static JsonObject payload(FakeCall call) throws Exception {
        Buffer body = new Buffer();
        call.request().body().writeTo(body);
        var messages = JsonParser.parseString(body.readUtf8()).getAsJsonObject().getAsJsonArray("messages");
        return JsonParser.parseString(messages.get(messages.size()-1).getAsJsonObject()
                .get("content").getAsString()).getAsJsonObject();
    }

    private static void reply(FakeCall call, JsonObject rows) {
        call.respond(200, JSON.toJson(Map.of("choices", List.of(Map.of("message",
                Map.of("content", rows.toString()))))), null);
    }

    private static void filteredRetry(TranslationSource source, int code, List<Integer> kept) throws Exception {
        try (var h = new Harness()) {
            AtomicInteger tasks = new AtomicInteger();
            var dispatcher = labels(h, source, tasks);
            try {
                var ctx = context(source);
                var live = new BitSet();
                live.set(0, 10);
                var replies = new ArrayList<CompletableFuture<String>>();
                for (int i = 0; i < 10; i++) {
                    String name = "[[0:abcd||Guardian " + (char)('A' + i) + "]]";
                    final int row = i;
                    replies.add(dispatcher.submitForTranslation(name, "HYBRID", name, ctx, () -> live.get(row)));
                }
                dispatcher.flushNow();
                var first = h.next();
                check(payload(first).size() == 10, "expected 10 initial labels");
                if (code == 0) first.fail(new ConnectException("offline test"));
                else first.respond(code, "busy", "0");
                check(h.retries() == 1, "exactly one retry timer");
                live.clear();
                kept.forEach(live::set);
                h.retry();
                if (!kept.isEmpty()) {
                    var retry = h.next();
                    var rows = payload(retry);
                    check(rows.size() == kept.size(), "expected " + kept.size() + " retry rows, got " + rows.size());
                    var translated = new JsonObject();
                    for (int i = 0; i < kept.size(); i++) {
                        char letter = (char)('A' + kept.get(i));
                        check(rows.get("" + i).getAsString().equals("Guardian " + letter), "wrong row mapping");
                        translated.addProperty("" + i, "守卫" + letter);
                    }
                    reply(retry, translated);
                }
                for (int i = 0; i < replies.size(); i++) {
                    var row = replies.get(i);
                    if (kept.contains(i)) check(("[[0:abcd||守卫" + (char)('A' + i) + "]]").equals(row.get(2, TimeUnit.SECONDS)), "wrong response");
                    else check(row.isCancelled() || (row.isDone() && row.getNow(null) == null), "expired row got data");
                }
                check(h.queued() == 0 && h.retries() == 0 && tasks.get() == 0, "leaked call, retry or activity");
            } finally { dispatcher.shutdown(); }
        }
    }

    private static void waitFor(java.util.function.BooleanSupplier condition) throws Exception {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(4);
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() >= end) throw new AssertionError("timed out waiting for scheduler state");
            Thread.sleep(2);
        }
    }

    private static BatchDispatcher items(Harness h, AtomicInteger tasks) {
        var config = new PipelineConfig("TEST", 900, c -> "", c -> "", "ItemTest", RequestPriority.BACKGROUND);
        return new BatchDispatcher(config, h.service, Runnable::run, ignored -> {},
                tasks::incrementAndGet, tasks::decrementAndGet);
    }

    private static void saturatedPipelines() throws Exception {
        try (var h = new Harness()) {
            var active = new AtomicInteger();
            var boss = labels(h, TranslationSource.BOSSBAR_TITLE, active);
            var entity = labels(h, TranslationSource.ENTITY_NAME, active);
            var item = items(h, active);
            try {
                for (int source = 0; source < 2; source++) {
                    var batch = source == 0 ? boss : entity;
                    var ctx = context(source == 0 ? TranslationSource.BOSSBAR_TITLE : TranslationSource.ENTITY_NAME);
                    for (int i = 0; i < 250; i++) {
                        String name = (source == 0 ? "Boss " : "Entity ") + (char)('A' + i / 26) + (char)('A' + i % 26);
                        batch.submitForTranslation(name, "HYBRID", name, ctx);
                    }
                    batch.flushNow();
                }
                waitFor(() -> h.waiting() == 7 && h.queued() == 3);
                check(h.automatic() == 3 && h.active() == 3, "three shared background slots");
                for (int i = 0; i < 3; i++) check(payload(h.next()).size() == 50, "unexpected background batch");
                var manual = item.submitForItem("Manual", "HYBRID", "Manual", null,
                        context(TranslationSource.ENTITY_NAME), true);
                item.flushNow();
                FakeCall now = h.next();
                check(h.active() == 4 && h.automatic() == 3 && h.waiting() == 7, "reserved fourth slot");
                check(payload(now).get("0").getAsString().equals("Manual"), "manual overtakes queue");
                System.out.println("250+250+1 active=" + h.active() + " automatic=" + h.automatic() + " waiting=" + h.waiting());
                reply(now, JsonParser.parseString("{\"0\":\"手动\"}").getAsJsonObject());
                check("手动".equals(manual.get(3, TimeUnit.SECONDS)), "manual result");
                check(h.active() == 3 && h.queued() == 0, "automatic work cannot borrow the manual slot");
            } finally {
                item.shutdown();
                boss.shutdown();
                entity.shutdown();
            }
            check(h.active() == 0 && h.waiting() == 0 && active.get() == 0, "all slots and activities released");
        }
    }

    private static void promoteWarmup() throws Exception {
        try (var h = new Harness()) {
            var active = new AtomicInteger();
            var item = items(h, active);
            try {
                var ctx = context(TranslationSource.ENTITY_NAME);
                for (int i = 0; i < 3; i++) {
                    item.submitForItem("Holding" + i, "HYBRID", null, null, ctx, false);
                    item.flushNow();
                    h.next();
                }
                var queued = item.submitForItem("Rune", "HYBRID", null, null, ctx, false);
                item.flushNow();
                waitFor(() -> h.waiting() == 1);
                var user = item.submitForItem("Rune", "HYBRID", null, null, ctx, true);
                check(queued == user, "manual joins earlier warmup");
                var call = h.next();
                check(h.active() == 4 && h.waiting() == 0, "promoted without another input");
                reply(call, JsonParser.parseString("{\"0\":\"符文\"}").getAsJsonObject());
                check("符文".equals(user.get(3, TimeUnit.SECONDS)) && h.queued() == 0, "one send");
            } finally { item.shutdown(); }
        }
    }

    private static TranslationService.RequestPolicy rows(BitSet seen, RequestRows mapping) {
        return new TranslationService.RequestPolicy(() -> !seen.isEmpty(), null, null, null, mapping);
    }

    /** A joined request must not use the first subscriber's visibility or style registry for both. */
    private static void sharedRows() throws Exception {
        try (var h = new Harness()) {
            var ctx = context(TranslationSource.ENTITY_NAME);
            String full = "{\"0\":\"A\",\"1\":\"B\",\"2\":\"C\"}";
            BitSet left = new BitSet(), right = new BitSet(), leftDropped = new BitSet(), rightDropped = new BitSet();
            left.set(0, 3);
            right.set(0, 3);
            var a = new RequestRows(3, left::get, leftDropped::set);
            var b = new RequestRows(3, right::get, rightDropped::set);
            List<TranslationResult> results = new ArrayList<>();
            h.service.requestTracked(ctx.toRequest(full, "a", "A"), rows(left, a), results::add);
            h.service.requestTracked(ctx.toRequest(full, "b", "B"), rows(right, b), results::add);
            h.next().respond(503, "wait", "0");
            left.clear(0, 2);
            right.clear(1, 3);
            h.retry();
            var retry = h.next();
            check(payload(retry).toString().equals("{\"0\":\"A\",\"1\":\"C\"}"), "union of live rows");
            check(a.select(List.of("red A", "red B", "red C")).equals(List.of("red A", "red C"))
                    && b.select(List.of("blue A", "blue B", "blue C")).equals(List.of("blue A", "blue C")),
                    "independent metadata");
            check(leftDropped.get(0) && rightDropped.get(2), "expired rows not delivered to inactive subscriber");
            h.service.request(ctx.toRequest(full, "all", "new"), results::add);
            var newFull = h.next();
            check(payload(newFull).size() == 3, "old key cannot join shortened request");
            reply(retry, new JsonObject());
            reply(newFull, new JsonObject());
            check(results.size() == 3 && h.queued() == 0, "one terminal per subscriber");
        }
    }

    private static void collision(boolean cancel) throws Exception {
        try (var h = new Harness()) {
            var ctx = context(TranslationSource.BOSSBAR_TITLE);
            BitSet live = new BitSet(), expired = new BitSet();
            live.set(0, 2);
            List<TranslationResult> results = new ArrayList<>();
            var handle = h.service.requestTracked(ctx.toRequest("{\"0\":\"X\",\"1\":\"Y\"}", "both", "both"),
                    rows(live, new RequestRows(2, live::get, expired::set)), results::add);
            h.next().respond(503, "busy", "0");
            live.clear(0);
            h.service.request(ctx.toRequest("{\"0\":\"Y\"}", "one", "one"), results::add);
            var inFlight = h.next();
            h.retry();
            check(h.queued() == 0, "filtered retry joins matching in-flight request");
            if (cancel) check(handle.cancel() && !inFlight.isCanceled(), "joined subscription independently cancelled");
            reply(inFlight, new JsonObject());
            check(results.size() == 2 && results.stream().filter(TranslationResult::isError).count() == (cancel ? 1 : 0),
                    "one outcome per merged subscription");
            check(!handle.cancel(), "joined subscription completed");
        }
    }

    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }
}
