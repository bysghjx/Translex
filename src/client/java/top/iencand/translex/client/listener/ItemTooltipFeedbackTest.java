package top.iencand.translex.client.listener;

import java.nio.file.Files;
import java.util.concurrent.atomic.AtomicLong;
import top.iencand.translex.client.translate.ItemTranslationOutcome;
import top.iencand.translex.client.translate.TranslationResult;
import static top.iencand.translex.client.listener.ItemTooltipFeedback.Status.*;

/** Offline checks with a controllable monotonic clock. */
public final class ItemTooltipFeedbackTest {
    public static void main(String[] args) throws Exception {
        var time = new AtomicLong();
        var ui = new ItemTooltipFeedback(time::get);
        check(ui.status(1, "a", false, false, "auto") == NONE, "no immediate hint");
        time.set(499);
        check(ui.status(1, "a", false, false, "auto") == NONE, "no flash");
        time.set(500);
        check(ui.status(1, "a", false, false, "auto") == HINT, "half-second hint");
        check(ui.status(1, "a", true, false, "auto") == NONE, "no hint on translation");
        check(ui.status(1, "a", false, true, "always") == NONE, "clean original");
        check(ui.status(2, "a", false, false, "always") == NONE, "different slot restarts timer");
        var a = ui.begin("a", false);
        check(ui.begin("a", false) == null, "coalesce repeated keys");
        check(ui.status(2, "a", true, false, "off") == BUSY, "refresh keeps progress");
        check(ui.status(2, "a", false, true, "off") == NONE, "Alt hides even progress");
        check(ui.status(2, "b", false, false, "auto") == NONE, "changed lore never inherits status");
        var b = ui.begin("b", false);
        check(ui.status(2, "a", false, false, "off") == BUSY, "move back to pending item");
        b.accept(ItemTranslationOutcome.FAILED);
        time.addAndGet(5000);
        check(ui.status(3, "b", false, false, "off") == FAILED, "failure despite disabled hints");
        time.addAndGet(2500);
        check(ui.status(3, "b", false, false, "off") == NONE, "failure expires");
        ui.begin("b", false).accept(ItemTranslationOutcome.MISSING_KEY);
        check(ui.status(3, "b", false, false, "off") == MISSING_KEY, "missing key");
        ui.clear();
        var next = ui.begin("a", false);
        a.accept(ItemTranslationOutcome.SUCCESS);
        check(ui.status(1, "a", false, false, "auto") == BUSY, "closed screen completion discarded");
        next.accept(ItemTranslationOutcome.SUCCESS);
        next.accept(ItemTranslationOutcome.SUCCESS);
        time.addAndGet(500);
        check(ui.status(1, "a", false, false, "always") == NONE, "no success footer");
        ui.begin("a", false).accept(ItemTranslationOutcome.SUCCESS);
        ui.begin("b", false).accept(ItemTranslationOutcome.SUCCESS);
        ui.status(3, "c", false, false, "auto");
        time.addAndGet(500);
        check(ui.status(3, "c", false, false, "auto") == HINT, "only two successes counted");
        ui.begin("c", false).accept(ItemTranslationOutcome.SUCCESS);
        ui.begin("d", true).accept(ItemTranslationOutcome.TIMEOUT);
        check(ui.forced("d"), "a failed forced refresh must show the bypass shortcut");
        check(ItemTranslationOutcome.fromStatus(TranslationResult.Status.INVALID_KEY) == ItemTranslationOutcome.INVALID_KEY, "bad key");
        check(ItemTranslationOutcome.fromStatus(TranslationResult.Status.RATE_LIMITED) == ItemTranslationOutcome.RATE_LIMITED, "rate limit");
        check(ItemTranslationOutcome.fromStatus(TranslationResult.Status.TIMEOUT) == ItemTranslationOutcome.TIMEOUT, "timeout");
        check(ui.status(3, "d", false, true, "auto") == NONE, "Alt pauses unread failure");
        time.addAndGet(4500);
        check(ui.status(3, "d", false, false, "auto") == TIMEOUT, "timeout first shown on release");
        time.addAndGet(1000);
        ui.leave();
        time.addAndGet(4000);
        check(ui.status(3, "d", false, false, "auto") == TIMEOUT, "only visible time counted");
        time.addAndGet(1500);
        check(ui.status(3, "d", false, false, "auto") == NONE, "visible for 2.5 seconds total");
        check(!ItemTooltipFeedback.fits(23, 9, 240) && ItemTooltipFeedback.fits(18, 9, 240),
                "long tooltips use a badge");
        check(!ItemTooltipFeedback.fits(35, 9, 360), "high GUI scale guard");
        ui.clear();
        var file = Files.createTempFile("translex-item-hints", ".txt");
        try {
            ui.save(file);
            var restarted = new ItemTooltipFeedback(time::get);
            restarted.load(file);
            restarted.status(4, "d", false, false, "auto");
            time.addAndGet(500);
            check(restarted.status(4, "d", false, false, "auto") == NONE, "intro stays hidden");
            check(restarted.status(4, "d", false, false, "always") == HINT, "manual re-enable");
            check(restarted.status(4, "d", false, false, "off") == NONE, "manual off");
        } finally {
            Files.deleteIfExists(file);
        }
        System.out.println("ItemTooltipFeedbackTest passed");
    }

    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }
}
