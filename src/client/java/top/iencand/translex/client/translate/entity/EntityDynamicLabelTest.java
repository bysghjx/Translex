package top.iencand.translex.client.translate.entity;

import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.TextColor;
import top.iencand.translex.client.translate.model.StyledText;
import top.iencand.translex.client.translate.model.TranslationFormat;
import top.iencand.translex.client.translate.model.TranslationCacheEntry;
import top.iencand.translex.client.translate.model.TspFormat;
import top.iencand.translex.client.translate.cache.TranslationCacheManager;
import top.iencand.translex.client.translate.cache.TranslationCache;
import top.iencand.translex.client.translate.TranslationService;
import top.iencand.translex.client.translate.TranslationRequestContext;
import top.iencand.translex.client.translate.cache.LegacyTranslationCacheKeys;
import top.iencand.translex.client.translate.cache.TranslationCacheKey;
import top.iencand.translex.client.translate.cache.TranslationSource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/**
 * Pure JVM regression coverage for dynamic entity labels.
 *
 * <p>Entity labels can contain a changing number alongside translatable text.
 * Their encoded template must stay stable so the entity pipeline can reuse
 * the local cache and batch multiple labels without requesting every tick.</p>
 */
public final class EntityDynamicLabelTest {

    private EntityDynamicLabelTest() {
    }

    public static void main(String[] args) throws Exception {
        Component first = Component.literal("19,344 Playing");
        Component second = Component.literal("19,349 Playing");

        StyledText firstText = StyledText.ofBossBar(first);
        StyledText secondText = StyledText.ofBossBar(second);
        assertEquals(List.of("19,344"), firstText.numericValues(),
                "first dynamic value");
        assertEquals(List.of("19,349"), secondText.numericValues(),
                "updated dynamic value");

        TranslationFormat format =
                new TspFormat(tsp.TspEncoder.Policy.HYBRID, true);
        TranslationFormat.Encoded firstEncoded = format.encode(firstText);
        TranslationFormat.Encoded secondEncoded = format.encode(secondText);
        assertEquals(firstEncoded.template(), secondEncoded.template(),
                "dynamic entity template is stable");
        TranslationCacheManager cacheKeys = new TranslationCacheManager();
        assertEquals(cacheKeys.buildCacheKey(firstEncoded.template()),
                cacheKeys.buildCacheKey(secondEncoded.template()),
                "changing numbers retain a shared styled cache key");
        assertFalse(cacheKeys.buildCacheKey("[[0:a980||✦ {0}-Year Hypixel Veteran]]")
                        .equals(cacheKeys.buildCacheKey(
                                "[[0:6e61||✦ ]][[1:d1e4||{0}-Year Hypixel Veteran]]")),
                "distinct style segments must not collide in the cache");
        cacheKeys.shutdown();
        assertEquals(firstEncoded.registryHash(), secondEncoded.registryHash(),
                "dynamic entity registry is stable");

        MutableComponent veteranSix = Component.empty()
                .append(Component.literal("✦ ").setStyle(Style.EMPTY.withColor(TextColor.fromRgb(0xFFFF55))))
                .append(Component.literal("6-Year Hypixel Veteran")
                        .setStyle(Style.EMPTY.withColor(TextColor.fromRgb(0x55FF55))));
        MutableComponent veteranOne = Component.empty()
                .append(Component.literal("✦ ").setStyle(Style.EMPTY.withColor(TextColor.fromRgb(0xFFFF55))))
                .append(Component.literal("1-Year Hypixel Veteran")
                        .setStyle(Style.EMPTY.withColor(TextColor.fromRgb(0x55FF55))));
        StyledText veteranSixText = StyledText.ofBossBar(veteranSix);
        StyledText veteranOneText = StyledText.ofBossBar(veteranOne);
        TranslationFormat.Encoded veteranSixEncoded = format.encode(veteranSixText);
        TranslationFormat.Encoded veteranOneEncoded = format.encode(veteranOneText);
        assertEquals("[[0:6e61||✦ ]][[1:d1e4||{0}-Year Hypixel Veteran]]",
                veteranSixEncoded.template(), "Veteran request matches the reported encoded payload");
        assertEquals(veteranSixEncoded.template(), veteranOneEncoded.template(),
                "6-Year and 1-Year Veteran share the same encoded request");
        String veteranTranslation = "[[0:6e61||✦ ]][[1:d1e4||{0}年Hypixel老兵]]";
        Component veteranDecoded = format.decodeStrict(veteranTranslation,
                veteranOneText, false, veteranOneEncoded.registryHash(), null);
        assertTrue(veteranDecoded != null, "actual Veteran response decodes strictly");
        assertEquals("✦ 1年Hypixel老兵", veteranDecoded.getString(),
                "actual Veteran response restores the current number");

        TranslationService migrationService = TranslationService.withCache();
        try {
            var context = new TranslationRequestContext("fixture", "http://localhost", "fake", "openai",
                    512, "", 0, false, false, "HYBRID", true, "permanent", "zh_cn", "prompt", null);
            var key = TranslationCacheKey.fromRequest(TranslationSource.ENTITY_NAME,
                    veteranOneEncoded.template(), format.id(), context);
            String oldKey = LegacyTranslationCacheKeys.forRequest(key, format, context,
                    migrationService::buildCacheKey).getLast();
            String newKey = key.storageKey();
            assertFalse(oldKey.equals(newKey), "style-aware upgrade changed the entity cache key");
            String oldEntry = new TranslationCacheEntry(
                    "HYBRID", veteranTranslation, null, true).toJson();
            Path tempRoot = Files.createTempDirectory("translex-entity-cache-");
            Path oldCacheDir = tempRoot.resolve("translation_cache.json");
            Files.createDirectories(oldCacheDir);
            TranslationCache disk = new TranslationCache();
            int shard = disk.getShardId(oldKey);
            disk.saveShard(oldCacheDir.toFile(), shard, Map.of(oldKey, oldEntry));
            TranslationCache reopened = new TranslationCache();
            reopened.load(oldCacheDir.toFile());
            assertEquals(oldEntry, reopened.getByNormKey(oldKey),
                    "pre-upgrade entity cache survives a disk reload");
            Files.deleteIfExists(oldCacheDir.resolve("shard_" + shard + ".json"));
            Files.deleteIfExists(oldCacheDir);
            Files.deleteIfExists(tempRoot);
            migrationService.putCached(oldKey, reopened.getByNormKey(oldKey));
            reopened.close();
            var migrated = migrationService.findDynamicCached(key, context, veteranOneText, null);
            assertEquals(TranslationService.CacheLookupStatus.LEGACY_MIGRATED, migrated.status(),
                    "the production reader migrated the old entry");
            assertEquals("✦ 1年Hypixel老兵",
                    migrated.component().getString(),
                    "legacy cache serves the one-year name after upgrade");
            assertTrue(migrationService.getCached(newKey) != null,
                    "validated legacy entry is migrated to the style-aware key");
            migrationService.removeCached(oldKey);
            assertTrue(migrationService.findDynamicCached(key, context, veteranOneText, null).hit(),
                    "migrated entry works without the old key");

            StyledText differentLayout = StyledText.ofBossBar(
                    Component.literal("✦ 1-Year Hypixel Veteran")
                            .setStyle(Style.EMPTY.withColor(TextColor.fromRgb(0xFFFF55))));
            var differentKey = TranslationCacheKey.fromRequest(TranslationSource.ENTITY_NAME,
                    format.encode(differentLayout).template(), format.id(), context);
            migrationService.putCached(oldKey, new TranslationCacheEntry(
                    "HYBRID", veteranTranslation, null, true).toJson());
            assertFalse(migrationService.findDynamicCached(differentKey, context, differentLayout, null).hit(),
                    "legacy translation is not reused for a different style layout");
            assertTrue(migrationService.getCached(oldKey) != null,
                    "an incompatible legacy entry remains available for its original layout");
        } finally {
            migrationService.shutdown();
        }
        assertTrue(firstEncoded.template().contains("Playing"),
                "entity label text remains translatable");

        String translated = firstEncoded.template().replace("Playing", "正在游玩");
        assertEquals("19,344 正在游玩",
                firstText.restoreNumbers(translated),
                "first number is restored");
        assertEquals("19,349 正在游玩",
                secondText.restoreNumbers(translated),
                "latest number is restored");

        StyledText level99 = StyledText.ofBossBar(
                Component.literal("[Lvl 99] Megalodon"));
        StyledText level100 = StyledText.ofBossBar(
                Component.literal("[Lvl 100] Megalodon"));
        TranslationFormat.Encoded level99Encoded = format.encode(level99);
        TranslationFormat.Encoded level100Encoded = format.encode(level100);
        assertEquals(level99Encoded.template(), level100Encoded.template(),
                "entity levels share one translation template");
        String translatedLevel = level99Encoded.template()
                .replace("Lvl", "等级")
                .replace("Megalodon", "巨齿鲨");
        assertEquals("[等级 99] 巨齿鲨", level99.restoreNumbers(translatedLevel),
                "level 99 uses its own current number");
        assertEquals("[等级 100] 巨齿鲨", level100.restoreNumbers(translatedLevel),
                "level 100 uses its own current number");

        MutableComponent nameplate = Component.empty()
                .append(Component.literal("[Lvl 7] "))
                .append(Component.literal("Puff")
                        .setStyle(Style.EMPTY.withColor(TextColor.fromRgb(0x55FFFF))))
                .append(Component.literal(" (0)/(1)♥"));
        StyledText nameplateText = StyledText.ofBossBar(nameplate);
        TranslationFormat.Encoded nameplateEncoded = format.encode(nameplateText);
        String translatedNameplate = nameplateEncoded.template()
                .replace("Lvl", "等级")
                .replace("Puff", "泡菜");
        Component decodedNameplate = format.decodeStrict(
                translatedNameplate, nameplateText, false,
                nameplateEncoded.registryHash(), null);
        assertTrue(decodedNameplate != null,
                "entity nameplate with level and health decodes strictly");
        assertEquals("[等级 7] 泡菜 (0)/(1)♥",
                decodedNameplate.getString(),
                "entity nameplate keeps dynamic values and symbols");

        String brokenNameplate = translatedNameplate + " [[0:dead||Puff]]";
        assertTrue(format.decodeStrict(
                        brokenNameplate, nameplateText, false,
                        nameplateEncoded.registryHash(), null) == null,
                "broken entity nameplate protocol result is rejected");

        MutableComponent red = Component.literal("Playing")
                .setStyle(Style.EMPTY.withColor(TextColor.fromRgb(0xFF5555)));
        MutableComponent blue = Component.literal("Playing")
                .setStyle(Style.EMPTY.withColor(TextColor.fromRgb(0x5555FF)));
        StyledText redText = StyledText.ofBossBar(red);
        StyledText blueText = StyledText.ofBossBar(blue);
        TranslationFormat.Encoded redEncoded = format.encode(redText);
        TranslationFormat.Encoded blueEncoded = format.encode(blueText);
        assertEquals(redEncoded.template(), blueEncoded.template(),
                "color-only entity update keeps template stable");
        assertFalse(redEncoded.registryHash().equals(blueEncoded.registryHash()),
                "color-only entity update changes the render registry");

        String colorTranslated = redEncoded.template().replace("Playing", "正在游玩");
        assertTrue(format.decode(colorTranslated, blueText, false, null) != null,
                "dynamic cache entry ignores stale color registry");
        assertTrue(format.decode(colorTranslated, blueText, false, redEncoded.registryHash()) == null,
                "strict registry validation remains available when requested");

        TranslationCacheEntry oldEntry = new TranslationCacheEntry(
                "HYBRID", colorTranslated, redEncoded.registryHash(), true);
        TranslationCacheEntry dynamicEntry = new TranslationCacheEntry(
                oldEntry.format(), oldEntry.template(), null, oldEntry.tspChecksum());
        assertTrue(!dynamicEntry.toJson().contains("registryHash"),
                "dynamic cache entry does not persist color registry");

        System.out.println("EntityDynamicLabelTest passed");
    }

    private static void assertTrue(boolean value, String message) {
        if (!value) {
            throw new AssertionError(message);
        }
    }

    private static void assertFalse(boolean value, String message) {
        if (value) {
            throw new AssertionError(message);
        }
    }

    private static void assertEquals(Object expected, Object actual, String message) {
        if (!expected.equals(actual)) {
            throw new AssertionError(
                    message + ": expected=" + expected + ", actual=" + actual);
        }
    }
}
