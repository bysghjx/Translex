package top.iencand.translex.client.translate.screen;

import net.minecraft.network.chat.Component;
import top.iencand.translex.client.translate.bossbar.BossBarTranslationGate;
import top.iencand.translex.client.translate.entity.EntityTranslationGate;
import top.iencand.translex.client.translate.ravengard.RavengardTranslationGate;
import top.iencand.translex.client.translate.model.StyledText;
import top.iencand.translex.client.translate.model.TspFormat;

import java.util.Objects;
import java.util.UUID;

public final class DynamicSessionCacheTest {
    public static void main(String[] args) {
        testRetry();
        ScreenTextGate screen = new ScreenTextGate(8);
        ScreenRenderCache renders = new ScreenRenderCache(8);
        long epoch = screen.beginScreen();
        TspFormat format = new TspFormat();
        String firstTemplate = null;
        for (int i = 0; i < 2000; i++) {
            StyledText source = StyledText.ofDynamicTooltip(Component.literal("Time remaining: " + i));
            String template = format.encode(source).template();
            if (firstTemplate == null) firstTemplate = template;
            equal(firstTemplate, template, "countdown keeps one request identity");
            var claim = screen.claim(epoch, template, template);
            equal(i == 0 ? ScreenTextGate.Claim.SUBMIT : ScreenTextGate.Claim.IN_FLIGHT,
                    claim, "changing numbers do not attach another callback");
            String translation = template.replace("Time remaining", "剩余时间");
            Component current = format.decodeStrict(translation, source, false, null, null);
            equal("剩余时间: " + i, current.getString(), "latest number restored");
            renders.put(template, "numbers=" + i, translation, current);
        }
        equal(1, screen.size(), "one countdown gate");
        equal(1, renders.size(), "one countdown render");
        Object oldScreen = screen.requestToken(firstTemplate, firstTemplate);
        EntityTranslationGate entities = new EntityTranslationGate(8);
        BossBarTranslationGate bosses = new BossBarTranslationGate(8);
        RavengardTranslationGate ravengard = new RavengardTranslationGate(8);
        ravengard.claim("first");
        Object oldRavengard = ravengard.requestToken("first");
        UUID first = new UUID(0, 1);
        entities.claim(first, "Boss", "cache");
        bosses.claim(first, "Boss", "cache");
        Object oldEntity = entities.requestToken(first);
        Object oldBoss = bosses.requestToken(first);
        for (int i = 2; i < 10002; i++) {
            UUID id = new UUID(0, i);
            entities.claim(id, "Boss", "cache");
            bosses.claim(id, "Boss", "cache");
            ravengard.claim("dialogue" + i);
            screen.claim(epoch, "label" + i, "Label");
            renders.put("label" + i, "render", "译文", Component.literal("译文"));
        }
        equal(8, entities.size(), "entity capacity after 10000 UUIDs");
        equal(8, bosses.size(), "boss capacity after 10000 UUIDs");
        equal(8, screen.size(), "screen gate capacity");
        equal(8, renders.size(), "screen render capacity");
        equal(8, ravengard.size(), "Ravengard capacity");
        ravengard.claim("first");
        check(!ravengard.complete(oldRavengard, "first"), "old Ravengard completion cannot overwrite a new request");
        entities.claim(first, "Boss", "cache");
        bosses.claim(first, "Boss", "cache");
        screen.claim(epoch, firstTemplate, firstTemplate);
        check(!entities.complete(oldEntity, first, "Boss", "cache", null, null, "旧", Component.literal("旧")), "evicted entity callback rejected after reclaim");
        check(!bosses.complete(oldBoss, first, "Boss", "cache", null, null, "旧", Component.literal("旧")), "evicted boss callback rejected after reclaim");
        check(!screen.complete(oldScreen, epoch, firstTemplate, firstTemplate), "evicted screen callback rejected after reclaim");
        Object currentEntity = entities.requestToken(first);
        Object currentBoss = bosses.requestToken(first);
        entities.clear(); bosses.clear();
        entities.claim(first, "Boss", "cache"); bosses.claim(first, "Boss", "cache");
        check(!entities.fail(currentEntity, first, "Boss", "cache", null), "old entity failure cannot poison new session");
        check(!bosses.fail(currentBoss, first, "Boss", "cache", null), "old boss failure cannot poison new session");
        Object currentScreen = screen.requestToken(firstTemplate, firstTemplate);
        screen.closeScreen(epoch);
        long reopened = screen.beginScreen();
        screen.claim(reopened, firstTemplate, firstTemplate);
        check(!screen.complete(currentScreen, epoch, firstTemplate, firstTemplate), "closed screen callback rejected");
        Object fresh = screen.requestToken(firstTemplate, firstTemplate);
        check(screen.complete(fresh, reopened, firstTemplate, firstTemplate), "fresh callback accepted");
        screen.releaseCompleted(reopened, firstTemplate, firstTemplate);
        equal(ScreenTextGate.Claim.SUBMIT, screen.claim(reopened, firstTemplate, firstTemplate), "evicted successful rendering may be requested again");
        renders = new ScreenRenderCache(2);
        renders.put("hot", "1", "hot", Component.literal("hot"));
        renders.put("cold", "1", "cold", Component.literal("cold"));
        renders.get("hot");
        renders.put("new", "1", "new", Component.literal("new"));
        check(renders.get("hot") != null && renders.get("cold") == null, "LRU keeps recently rendered content");
        System.out.println("DynamicSessionCacheTest passed (countdown, capacity, eviction, stale callbacks, LRU)");
    }

    private static void testRetry() {
        var now = new java.util.concurrent.atomic.AtomicLong();
        var item = new RavengardTranslationGate(8, now::get);
        var entity = new EntityTranslationGate(8, now::get);
        var screen = new ScreenTextGate(8, now::get);
        UUID id = new UUID(0, 1);
        long epoch = screen.beginScreen();
        for (int attempt = 0; attempt < 3; attempt++) {
            equal(EntityTranslationGate.Claim.SUBMIT, entity.claim(id, "Name", "name"), "entity retry");
            equal(ScreenTextGate.Claim.SUBMIT, screen.claim(epoch, "ui", "Name"), "screen retry");
            equal(RavengardTranslationGate.Claim.SUBMIT, item.claimMissing("name"), "item retry");
            if (attempt == 2) break;
            check(entity.fail(id, "Name", "name", null), "failed entity enter cooldown");
            check(screen.fail(epoch, "ui", "Name"), "failed UI enter cooldown");
            check(item.fail("name"), "failed item enter cooldown");
            now.addAndGet(9_999_999_999L);
            equal(EntityTranslationGate.Claim.SKIP, entity.claim(id, "Name", "name"), "entity cooldown");
            equal(ScreenTextGate.Claim.SKIP, screen.claim(epoch, "ui", "Name"), "screen cooldown");
            equal(RavengardTranslationGate.Claim.SKIP, item.claimMissing("name"), "item cooldown");
            if (attempt == 0) now.incrementAndGet();
            else {
                entity.clearFailures();
                screen.clearFailures();
                item.clearFailures();
            }
        }
        check(item.complete("name"), "successful retry");
        item.clearFailures();
        equal(RavengardTranslationGate.Claim.SKIP, item.claim("name"), "success unaffected by config reload");
        equal(RavengardTranslationGate.Claim.SUBMIT, item.claimMissing("name"), "evicted item can be fetched again");
        equal(RavengardTranslationGate.Claim.IN_FLIGHT, item.claimMissing("name"), "same item cannot race");
    }

    private static void check(boolean value, String message) { if (!value) throw new AssertionError(message); }
    private static void equal(Object expected, Object actual, String message) {
        if (!Objects.equals(expected, actual)) throw new AssertionError(message + ": " + expected + " != " + actual);
    }
}
