package top.iencand.translex.client.translate.cache;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import top.iencand.translex.client.config.ModConfig;
import top.iencand.translex.client.translate.TranslationRequestContext;
import top.iencand.translex.client.translate.TranslationService;
import top.iencand.translex.client.translate.model.StyledText;
import top.iencand.translex.client.translate.model.TranslationCacheEntry;
import top.iencand.translex.client.translate.model.TranslationFormat;
import top.iencand.translex.client.translate.model.TranslationFormatRegistry;
import top.iencand.translex.client.web.MetricsCollector;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.Objects;

/** Pure JVM identity, strict restore, legacy migration and disk restart regressions. */
public final class TranslationCacheIdentityTest {
    public static void main(String[] args) throws Exception {
        testIdentity();
        testRecords();
        testLookupAndMigration();
        testFallbackAndReset();
        testRestart();
        System.out.println("TranslationCacheIdentityTest passed (identity, records, lookup/migration, restart)");
    }

    private static TranslationRequestContext context(String language, String prompt, String protocol, boolean checksum) {
        return new TranslationRequestContext("private-key", "https://private.invalid", "model", "openai",
                500, "version", 0.2, false, false, protocol, checksum, "chat", language, prompt, null);
    }

    private static TranslationCacheKey key(TranslationSource source, StyledText text, TranslationRequestContext context) {
        TranslationFormat format = TranslationFormatRegistry.forId(context.protocolId(), context.tspChecksum());
        return TranslationCacheKey.fromRequest(source, format.encode(text).template(), format.id(), context);
    }

    private static void testIdentity() {
        StyledText first = StyledText.ofBossBar(Component.literal("19,344 Playing"));
        StyledText second = StyledText.ofBossBar(Component.literal("19,349 Playing"));
        TranslationRequestContext context = context("zh_cn", "prompt", "HYBRID", true);
        TranslationCacheKey entity = key(TranslationSource.ENTITY_NAME, first, context);
        equal(entity, key(TranslationSource.ENTITY_NAME, second, context), "numbers do not change identity");
        check(!entity.storageKey().equals(key(TranslationSource.BOSSBAR_TITLE, first, context).storageKey()),
                "sources are isolated");
        check(!entity.storageKey().equals(key(TranslationSource.ENTITY_NAME, first,
                context("ja_jp", "prompt", "HYBRID", true)).storageKey()), "languages are isolated");
        check(!entity.storageKey().equals(key(TranslationSource.ENTITY_NAME, first,
                context("zh_cn", "prompt", "TSP", true)).storageKey()), "protocols are isolated");
        check(!entity.storageKey().equals(key(TranslationSource.ENTITY_NAME, first,
                context("zh_cn", "prompt", "HYBRID", false)).storageKey()), "checksums are isolated");
        equal("Aa".hashCode(), "BB".hashCode(), "fixture has a Java hash collision");
        check(!key(TranslationSource.ENTITY_NAME, first, context("zh_cn", "Aa", "HYBRID", true)).storageKey()
                .equals(key(TranslationSource.ENTITY_NAME, first, context("zh_cn", "BB", "HYBRID", true)).storageKey()),
                "prompt identity does not use Java hashCode");
        check(!entity.storageKey().equals(key(TranslationSource.ENTITY_NAME,
                StyledText.ofBossBar(Component.literal("19,344 playing")), context).storageKey()),
                "source case is preserved");
        TranslationCacheKey withDelimiters = TranslationCacheKey.fromRequest(TranslationSource.SCREEN_TEXT,
                "a:\"b\"\n[c]", "HYBRID", context("zh:cn", "x\ny", "HYBRID", true));
        equal(withDelimiters, TranslationRecord.parse(TranslationRecord.create(withDelimiters,
                new TranslationCacheEntry("HYBRID", "译文", null, true)).toJson()).key(), "JSON fields round trip");
        check(!entity.storageKey().contains("private-key") && !entity.storageKey().contains("private.invalid"),
                "connection secrets stay out of keys");
    }

    private static void testRecords() {
        for (String protocol : new String[]{"SN", "TSP", "HYBRID"}) {
            for (boolean checksum : new boolean[]{false, true}) {
                StyledText text = StyledText.ofBossBar(Component.literal("10 Playing"));
                TranslationCacheKey key = key(TranslationSource.SCREEN_TEXT, text,
                        context("zh_cn", "prompt", protocol, checksum));
                TranslationCacheEntry entry = new TranslationCacheEntry(protocol,
                        key.originalTemplate().replace("Playing", "正在游玩"), null, key.tspChecksum());
                TranslationRecord record = TranslationRecord.create(key, entry);
                equal(record, TranslationRecord.parse(record.toJson()), "record round trip " + protocol + checksum);
                check(TranslationCacheEntry.displayTextOrNull(record.toJson()) == null, "record is internal payload");
                JsonObject json = JsonParser.parseString(record.toJson()).getAsJsonObject();
                json.addProperty("schemaVersion", 2);
                check(TranslationRecord.parse(json.toString()) == null, "unknown record schema rejected");
                json.addProperty("schemaVersion", 1);
                json.getAsJsonObject("key").addProperty("keyVersion", 4294967297L);
                check(TranslationRecord.parse(json.toString()) == null, "integer overflow rejected");
                json.getAsJsonObject("key").addProperty("keyVersion", 1);
                json.getAsJsonObject("key").addProperty("tspChecksum", "false");
                check(TranslationRecord.parse(json.toString()) == null, "string boolean rejected");
                json.getAsJsonObject("key").addProperty("tspChecksum", key.tspChecksum());
                json.getAsJsonObject("translation").addProperty("template", "译文丢了数字");
                check(TranslationRecord.parse(json.toString()) == null, "missing numeric placeholder rejected");
            }
        }
        check(!TranslationRecord.hasSameNumericPlaceholders("{0}", "{0} {0}"), "duplicate placeholder rejected");
        check(!TranslationRecord.hasSameNumericPlaceholders("{0}", "{1}"), "unknown numeric slot rejected");
        check(TranslationRecord.hasSameNumericPlaceholders("{0} {1}", "{1} {0}"), "translation may reorder slots");
        check(TranslationRecord.parse("broken") == null, "invalid JSON rejected");
    }

    private static void testLookupAndMigration() {
        TranslationService service = TranslationService.withCache();
        try {
            StyledText text = StyledText.ofBossBar(Component.literal("10 Playing"));
            TranslationRequestContext context = context("zh_cn", "prompt", "HYBRID", true);
            TranslationCacheKey entity = key(TranslationSource.ENTITY_NAME, text, context);
            TranslationCacheEntry entry = new TranslationCacheEntry("HYBRID", "{0} 正在游玩", null, true);
            service.putCached(entity, entry);
            long before = MetricsCollector.get().getLocalHits();
            equal(TranslationService.CacheLookupStatus.VALID_HIT,
                    service.findDynamicCached(entity, context, text, null).status(), "typed record valid");
            equal(before + 1, MetricsCollector.get().getLocalHits(), "only valid restore counts as a hit");
            StyledText current = StyledText.ofBossBar(Component.literal("11 Playing"));
            equal("11 正在游玩", service.findDynamicCached(entity, context, current, null).component().getString(),
                    "current number restored");
            service.putCached(entity, new TranslationCacheEntry("HYBRID", "{0} 人在线", null, true));
            equal("11 人在线", service.findDynamicCached(entity, context, current, null).component().getString(),
                    "memoized parse observes replacement of same key");
            service.putCached(entity, entry);
            StyledText coloredSource = StyledText.ofBossBar(Component.literal("10 Playing")
                    .setStyle(Style.EMPTY.withColor(0xFF5555)));
            StyledText coloredCurrent = StyledText.ofBossBar(Component.literal("11 Playing")
                    .setStyle(Style.EMPTY.withColor(0x55FF55)));
            before = MetricsCollector.get().getLocalHits();
            equal(TranslationService.CacheLookupStatus.REJECTED,
                    service.findDynamicCached(entity, context, coloredCurrent, null).status(),
                    "unstyled cache cannot bypass a changed token layout");
            equal(before, MetricsCollector.get().getLocalHits(), "failed strict restore is not counted as a hit");
            service.putCached(entity, entry);
            TranslationCacheKey coloredKey = key(TranslationSource.ENTITY_NAME, coloredSource, context);
            equal(coloredKey, key(TranslationSource.ENTITY_NAME, coloredCurrent, context),
                    "same token layout with current colors keeps identity");
            service.putCached(coloredKey, new TranslationCacheEntry("HYBRID",
                    coloredKey.originalTemplate().replace("Playing", "正在游玩"), null, true));
            Component restoredColor = service.findDynamicCached(coloredKey, context, coloredCurrent, null).component();
            equal("11 正在游玩", restoredColor.getString(), "styled template restores current number");
            equal("#55FF55", StyledText.of(restoredColor).protectedDocument().segments().getFirst()
                    .style().colorHex(), "styled template restores current color");
            TranslationCacheKey boss = key(TranslationSource.BOSSBAR_TITLE, text, context);
            equal(TranslationService.CacheLookupStatus.MISS,
                    service.findDynamicCached(boss, context, text, null).status(), "no cross-source hit");
            service.putCached(boss.storageKey(), service.getCached(entity.storageKey()));
            before = MetricsCollector.get().getLocalHits();
            equal(TranslationService.CacheLookupStatus.REJECTED,
                    service.findDynamicCached(boss, context, text, null).status(), "misplaced record rejected");
            equal(before, MetricsCollector.get().getLocalHits(), "rejected record is not counted as hit");

            TranslationCacheEntry original = new TranslationCacheEntry("HYBRID", boss.originalTemplate(), null, true);
            service.putCached(boss, original);
            equal(TranslationService.CacheLookupStatus.REJECTED,
                    service.findDynamicCached(boss, context, text, null).status(), "old BossBar fallback is rejected");
            check(service.getCached(boss.storageKey()) == null, "old structured BossBar fallback is removed");
            String oldBossKey = LegacyTranslationCacheKeys.forRequest(boss,
                    TranslationFormatRegistry.forId(boss.protocol(), boss.tspChecksum()), context,
                    service::buildCacheKey).getFirst();
            service.putCached(oldBossKey, original.toJson());
            equal(TranslationService.CacheLookupStatus.REJECTED,
                    service.findDynamicCached(boss, context, text, null).status(), "legacy BossBar fallback is rejected");
            check(service.getCached(boss.storageKey()) == null, "old BossBar fallback is not migrated");
            service.removeCached(oldBossKey);
            service.putCached(boss, entry);
            equal("11 正在游玩", service.findDynamicCached(boss, context, current, null).component().getString(),
                    "valid BossBar translation keeps current numeric values");
            service.putCached(entity, original);
            equal(TranslationService.CacheLookupStatus.VALID_HIT,
                    service.findDynamicCached(entity, context, text, null).status(), "same-text entity records remain valid");

            for (TranslationSource source : new TranslationSource[]{TranslationSource.ENTITY_NAME,
                    TranslationSource.BOSSBAR_TITLE, TranslationSource.SCREEN_TEXT}) {
                TranslationCacheKey requested = key(source, text, context);
                service.removeCached(requested.storageKey());
                String prefix = source == TranslationSource.ENTITY_NAME ? "entity:"
                        : source == TranslationSource.BOSSBAR_TITLE ? "bossbar:" : "screen:";
                String oldKey = prefix + Integer.toHexString(Objects.hash("prompt", null, "HYBRID", true))
                        + ":" + service.buildCacheKey(requested.originalTemplate());
                service.putCached(oldKey, entry.toJson());
                equal(TranslationService.CacheLookupStatus.LEGACY_MIGRATED,
                        service.findDynamicCached(requested, context, text, null).status(), "legacy migration " + source);
                TranslationRecord migrated = TranslationRecord.parse(service.getCached(requested.storageKey()));
                equal(requested, migrated.key(), "migration writes full identity");
                check(service.getCached(oldKey) != null, "migration preserves old entry");
                service.removeCached(oldKey);
                equal(TranslationService.CacheLookupStatus.VALID_HIT,
                        service.findDynamicCached(requested, context, current, null).status(), "migrated key works alone");
                service.removeCached(requested.storageKey());
                service.putCached(oldKey, new TranslationCacheEntry("TSP", entry.template(), null, true).toJson());
                equal(TranslationService.CacheLookupStatus.REJECTED,
                        service.findDynamicCached(requested, context, text, null).status(), "legacy wrong protocol rejected");
                check(service.getCached(oldKey) != null, "incompatible legacy value preserved");
                service.putCached(oldKey, new TranslationCacheEntry("HYBRID", entry.template(), null, false).toJson());
                equal(TranslationService.CacheLookupStatus.REJECTED,
                        service.findDynamicCached(requested, context, text, null).status(), "legacy wrong checksum rejected");
                service.removeCached(oldKey);
            }
            // Entity's oldest key removed style tags. Validate its actual styled Veteran response.
            StyledText veteran = StyledText.ofBossBar(Component.empty()
                    .append(Component.literal("✦ ").setStyle(Style.EMPTY.withColor(0xFFFF55)))
                    .append(Component.literal("1-Year Hypixel Veteran").setStyle(Style.EMPTY.withColor(0x55FF55))));
            TranslationCacheKey veteranKey = key(TranslationSource.ENTITY_NAME, veteran, context);
            String textOnlyKey = "entity:" + Integer.toHexString(Objects.hash("prompt", null, "HYBRID", true))
                    + ":" + service.buildCacheKey("✦ {0}-Year Hypixel Veteran");
            service.putCached(textOnlyKey, new TranslationCacheEntry("HYBRID",
                    "[[0:6e61||✦ ]][[1:d1e4||{0}年Hypixel老兵]]", null, true).toJson());
            equal(TranslationService.CacheLookupStatus.LEGACY_MIGRATED,
                    service.findDynamicCached(veteranKey, context, veteran, null).status(), "old entity text-only migration");
            StyledText otherLayout = StyledText.ofBossBar(Component.literal("✦ 1-Year Hypixel Veteran")
                    .setStyle(Style.EMPTY.withColor(0xFFFF55)));
            check(!service.findDynamicCached(key(TranslationSource.ENTITY_NAME, otherLayout, context),
                    context, otherLayout, null).hit(), "legacy layout mismatch is a miss");
            check(service.getCached(textOnlyKey) != null, "layout mismatch preserves original legacy record");
        } finally { service.shutdown(); }
    }

    private static void testFallbackAndReset() {
        TranslationService service = TranslationService.withCache();
        try {
            var context = context("zh_cn", "repair", "HYBRID", true);
            StyledText text = StyledText.of(Component.literal("Riven"));
            for (TranslationSource source : new TranslationSource[]{TranslationSource.ENTITY_NAME,
                    TranslationSource.SCREEN_TEXT, TranslationSource.BOOK_PAGE, TranslationSource.RAVENGARD_TOOLTIP}) {
                TranslationCacheKey key = key(source, text, context);
                var same = new TranslationCacheEntry("HYBRID", key.originalTemplate(), null, true);
                var old = JsonParser.parseString(TranslationRecord.create(key, same).toJson()).getAsJsonObject();
                old.remove("confirmedUnchanged");
                service.putCached(key.storageKey(), old.toString());
                check(!service.findCached(key, context, text, null).hit(), "unconfirmed original rejected " + source);
                equal(old.toString(), service.getCached(key.storageKey()), "ambiguous history preserved " + source);
                old.addProperty("confirmedUnchanged", "true");
                check(TranslationRecord.parse(old.toString()) == null, "string flag cannot confirm a translation");
                service.removeCached(key.storageKey());
                for (String legacy : LegacyTranslationCacheKeys.forRequest(key,
                        TranslationFormatRegistry.forId("HYBRID", true), context, service::buildCacheKey)) {
                    service.putCached(legacy, same.toJson());
                    check(!service.findCached(key, context, text, null).hit(), "legacy fallback rejected " + source);
                    service.removeCached(legacy);
                }
                service.putCached(key, same);
                check(service.findCached(key, context, text, null).hit(), "real unchanged name allowed " + source);
            }

            TranslationCacheKey npc = key(TranslationSource.NPC_DIALOGUE, text, context);
            var preview = new TranslationCacheEntry("HYBRID", TranslationCacheEntry.PREVIEW_PREFIX + "Riven", null, true);
            service.putCached(npc, preview);
            check(service.getCached(npc.storageKey()) == null, "debug preview is never stored");
            service.putCached(npc.storageKey(), TranslationRecord.create(npc, preview).toJson());
            check(!service.findCached(npc, context, text, null).hit(), "old debug preview cannot be reused");
            check(service.getCached(npc.storageKey()) == null, "known preview is removed on access");
            check(TranslationCacheEntry.parse(preview.toJson()) == null, "preview cannot enter display cache");
            check(!TranslationCacheEntry.isPreview("[DEBUG] Riven"), "a plain text label is not a simulated reply");

            TranslationCacheKey line = key(TranslationSource.ITEM_LINE, text, context);
            var translated = new TranslationCacheEntry("HYBRID", "锐雯", null, true);
            TranslationRecord record = TranslationRecord.create(line, translated);
            service.putCached(line.storageKey(), record.toJson());
            check(!service.findItemCached(line, context, text, null, record.createdAtMillis()).hit(),
                    "reset rejects existing records even in the same millisecond");
            check(service.findItemCached(line, context, text, null, 0).hit(), "other items still share the line");
            check(service.findItemCached(line, context, text, null, record.createdAtMillis() - 1).hit(),
                    "a newer translation is reusable");
        } finally { service.shutdown(); }
    }

    private static void testRestart() throws Exception {
        Path root = Files.createTempDirectory("translex-cache-identity-");
        java.lang.reflect.Field instance = ModConfig.class.getDeclaredField("instance");
        instance.setAccessible(true);
        Object previous = instance.get(null);
        var constructor = ModConfig.class.getDeclaredConstructor();
        constructor.setAccessible(true);
        ModConfig config = constructor.newInstance();
        config.cacheMaxEntries = 100;
        instance.set(null, config);
        TranslationRequestContext context = context("zh_cn", "prompt", "HYBRID", true);
        StyledText first = StyledText.ofBossBar(Component.literal("10 Playing"));
        TranslationCacheKey firstKey = key(TranslationSource.ENTITY_NAME, first, context);
        try {
            TranslationService writer = TranslationService.withCache();
            try {
                writer.initializeCache(root.resolve("cache").toFile());
                writer.putCached(firstKey, new TranslationCacheEntry("HYBRID", "{0} 正在游玩", null, true));
                for (int i = 0; i < 120; i++) {
                    StyledText other = StyledText.ofBossBar(Component.literal("Playing " + (char) ('A' + i / 26)
                            + (char) ('A' + i % 26)));
                    TranslationCacheKey otherKey = key(TranslationSource.ENTITY_NAME, other, context);
                    writer.putCached(otherKey, new TranslationCacheEntry("HYBRID",
                            otherKey.originalTemplate().replace("Playing", "正在游玩"), null, true));
                }
            } finally { writer.shutdown(); }
            TranslationService reader = TranslationService.withCache();
            try {
                reader.initializeCache(root.resolve("cache").toFile());
                StyledText current = StyledText.ofBossBar(Component.literal("12 Playing"));
                equal("12 正在游玩", reader.findDynamicCached(firstKey, context, current, null).component().getString(),
                        "versioned record survives L1 eviction and disk restart");
                TranslationRequestContext otherLanguage = context("ja_jp", "prompt", "HYBRID", true);
                check(!reader.findDynamicCached(key(TranslationSource.ENTITY_NAME, current, otherLanguage),
                        otherLanguage, current, null).hit(), "language change after restart does not reuse record");
            } finally { reader.shutdown(); }
        } finally {
            instance.set(null, previous);
            try (var paths = Files.walk(root)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
            }
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static void equal(Object expected, Object actual, String message) {
        if (!Objects.equals(expected, actual)) throw new AssertionError(message + ": expected=" + expected + ", actual=" + actual);
    }
}
