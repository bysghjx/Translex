package top.iencand.translex.client.translate;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/** No wall-clock sleeps and no real network. */
public final class TranslationSchedulerTest {
    private final AtomicLong clock = new AtomicLong();
    private final TranslationRequesterLifecycleTest.ManualScheduler timer = new TranslationRequesterLifecycleTest.ManualScheduler();
    private final TranslationScheduler scheduler = new TranslationScheduler(timer, clock::get);
    private final TranslationScheduler.Endpoint a = new TranslationScheduler.Endpoint("openai", "primary", "fixture-a");
    private final TranslationScheduler.Endpoint b = new TranslationScheduler.Endpoint("openai", "secondary", "fixture-b");
    private final List<String> starts = new ArrayList<>();
    private final AtomicInteger discarded = new AtomicInteger();
    private final AtomicInteger rejected = new AtomicInteger();

    public static void main(String[] args) throws Exception {
        new TranslationSchedulerTest().fairness();
        new TranslationSchedulerTest().limited();
        new TranslationSchedulerTest().bounded();
        new TranslationSchedulerTest().releaseOnce();
        new TranslationSchedulerTest().disconnect();
        new TranslationSchedulerTest().budget();
        budgetAtTransport();
        System.out.println("TranslationSchedulerTest passed");
    }

    private TranslationScheduler.Ticket add(String id, TranslationScheduler.Endpoint endpoint, RequestPriority priority) {
        var ticket = scheduler.new Ticket(endpoint, () -> priority, () -> true, () -> starts.add(id),
                discarded::incrementAndGet, rejected::incrementAndGet);
        ticket.submit();
        return ticket;
    }

    private void fairness() {
        var manual = new ArrayList<TranslationScheduler.Ticket>();
        for (int i = 0; i < 4; i++) manual.add(add("start" + i, a, RequestPriority.MANUAL));
        var background = add("oldest", a, RequestPriority.BACKGROUND);
        for (int i = 0; i < 12; i++) manual.add(add("next" + i, a, RequestPriority.MANUAL));
        for (int i = 0; i < 8; i++) {
            manual.get(i).release();
            check(scheduler.active() == 4, "queue failed to fill");
        }
        check(starts.indexOf("oldest") >= 4 && starts.indexOf("oldest") <= 8, "oldest never ran");
        check(starts.indexOf("next0") < starts.indexOf("next1"), "same priority out of order");
        manual.forEach(TranslationScheduler.Ticket::release);
        background.release();
        check(scheduler.active() == 0 && scheduler.waiting() == 0, "leak");
    }

    private void limited() {
        var limited = add("limited", a, RequestPriority.VISIBLE);
        limited.release(1000);
        var task1 = add("resume", a, RequestPriority.MANUAL);
        var task2 = add("after", a, RequestPriority.MANUAL);
        var other = add("other", b, RequestPriority.BACKGROUND);
        check(starts.equals(List.of("limited", "other")), "pause must be isolated");
        check(scheduler.active() == 1 && scheduler.waiting() == 2, "cooldown consumed slots");
        clock.addAndGet(TimeUnit.SECONDS.toNanos(1));
        timer.runNext();
        check(starts.equals(List.of("limited", "other", "resume")), "one probe on recovery");
        task1.release();
        check(starts.getLast().equals("after"), "subsequent traffic released");
        task2.release();
        other.release();
        check(scheduler.active() == 0 && scheduler.waiting() == 0, "leak");
    }

    private void bounded() {
        var live = new AtomicBoolean(true);
        var all = new ArrayList<TranslationScheduler.Ticket>();
        for (int i = 0; i < 4; i++) all.add(add("active", a, RequestPriority.MANUAL));
        for (int i = 0; i < TranslationScheduler.AUTOMATIC_QUEUE; i++) {
            var t = scheduler.new Ticket(a, () -> RequestPriority.BACKGROUND, live::get,
                    () -> starts.add("waiting"), discarded::incrementAndGet, rejected::incrementAndGet);
            t.submit();
            all.add(t);
        }
        add("excess", a, RequestPriority.BACKGROUND);
        check(discarded.get() == 1 && scheduler.waiting() == TranslationScheduler.AUTOMATIC_QUEUE, "cap");
        live.set(false);
        all.add(add("player", a, RequestPriority.MANUAL));
        check(scheduler.waiting() == 1 && discarded.get() == TranslationScheduler.AUTOMATIC_QUEUE + 1, "drop expired work");
        for (int i = 0; i < TranslationScheduler.CAPACITY; i++) all.add(add("many", a, RequestPriority.MANUAL));
        check(rejected.get() == 1 && scheduler.waiting() == TranslationScheduler.CAPACITY, "report manual overload");
        scheduler.close();
        all.forEach(TranslationScheduler.Ticket::release);
        check(scheduler.waiting() == 0 && scheduler.active() == 0 && starts.size() == 4, "shutdown leaked work");
    }

    private void disconnect() {
        var current = new ArrayList<TranslationScheduler.Ticket>();
        for (int i = 0; i < 6; i++) current.add(add("old-session", a, RequestPriority.BACKGROUND));
        check(starts.size() == 3 && scheduler.waiting() == 3, "old session is busy");
        scheduler.whilePaused(() -> {
            current.forEach(TranslationScheduler.Ticket::release);
            check(starts.size() == 3, "releasing a permit cannot start a stale request");
        });
        check(scheduler.waiting() == 0 && scheduler.active() == 0 && starts.size() == 3, "discard old session");
        var fresh = add("new-session", a, RequestPriority.MANUAL);
        check(starts.getLast().equals("new-session"), "reconnect resumes scheduling");
        fresh.release();
    }

    private void releaseOnce() {
        var invalid = scheduler.new Ticket(a, () -> RequestPriority.MANUAL, () -> true,
                () -> { throw new IllegalStateException("simulated dispatch failure"); },
                discarded::incrementAndGet, rejected::incrementAndGet);
        invalid.submit();
        invalid.release();
        invalid.release(2000);
        check(scheduler.active() == 0 && rejected.get() == 1, "failed start released twice");
        var valid = add("next", a, RequestPriority.NPC);
        check(starts.equals(List.of("next")), "late callback affected route");
        valid.release();
    }

    private void budget() {
        var caps = new BackgroundTokenBudget(clock::get);
        var label = RequestUsage.Source.ENTITY;
        var preheat = RequestUsage.Source.TOOLTIP;
        check(caps.reserve(label, RequestPriority.BACKGROUND, 9999999) != null, "limit off by default");
        caps.configure(300);
        var reservation = caps.reserve(label, RequestPriority.BACKGROUND, 215);
        check(reservation != null, "first charge");
        check(caps.reserve(preheat, RequestPriority.BACKGROUND, 100) == null, "shared input allowance");
        check(caps.paused(preheat) && !caps.paused(label), "only excess source paused");
        check(caps.reserve(preheat, RequestPriority.MANUAL, 4000) != null, "manual always admitted");
        check(caps.reserve(RequestUsage.Source.NPC, RequestPriority.NPC, 4000) != null, "NPC unaffected");
        caps.refund(reservation);
        check(caps.reserve(preheat, RequestPriority.BACKGROUND, 300) != null, "failed enqueue refunded");
        check(caps.reserve(label, RequestPriority.BACKGROUND, 1) == null, "no more tokens");
        clock.addAndGet(TimeUnit.MINUTES.toNanos(1));
        check(!caps.paused(label) && caps.reserve(label, RequestPriority.BACKGROUND, 300) != null, "next window");
        caps.configure(0);
        check(caps.reserve(label, RequestPriority.BACKGROUND, 9999999) != null, "disable while running");
    }

    private static void budgetAtTransport() throws Exception {
        try (var h = new TranslationRequesterLifecycleTest.Harness()) {
            var request = new TranslationRequest("fixture", "https://test.invalid/v1", "fake", "openai", 100,
                    "", "Translate names", "", "{\"0\":\"Guardian\"}", "batch", "row");
            var auto = new TranslationService.RequestPolicy(() -> true, null, "HYBRID", null, null,
                    () -> RequestPriority.BACKGROUND, new RequestUsage(RequestUsage.Source.ENTITY, 1, false));
            var results = new ArrayList<TranslationResult>();
            h.service.setBackgroundBudget(1);
            h.service.requestTracked(request, auto, results::add);
            check(h.queued() == 0 && h.active() == 0 && results.size() == 1
                    && results.getFirst().status() == TranslationResult.Status.BUDGET_PAUSED,
                    "refused automatic request uses no call or permit");
            h.service.request(request, results::add);
            h.service.request(request, results::add);
            h.next().respond(200, "{\"choices\":[{\"message\":{\"content\":\"done\"}}]}", null);
            check(results.size() == 3 && !results.getLast().isError(), "direct subscribers bypass budget");
            var totals = top.iencand.translex.client.web.CacheDiagnostics.get().snapshot().getAsJsonObject("traffic");
            check(totals.getAsJsonObject("ENTITY").get("paused").getAsInt() == 1, "budget report");
            check(!totals.getAsJsonObject("OTHER").has("reported")
                    && totals.getAsJsonObject("OTHER").get("first").getAsInt() == 1, "shared request counted once");
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
