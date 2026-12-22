package top.iencand.translex.client.translate.cache;

import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import top.iencand.translex.client.config.ModConfig;
import top.iencand.translex.client.translate.TranslationRequestContext;
import top.iencand.translex.client.translate.TranslationService;
import top.iencand.translex.client.translate.model.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

public final class RemainingSourceCacheTest {
    private static final List<TranslationSource> SOURCES = List.of(TranslationSource.BOOK_PAGE,
            TranslationSource.RAVENGARD_DIALOGUE, TranslationSource.NPC_DIALOGUE, TranslationSource.RAVENGARD_TOOLTIP,
            TranslationSource.ITEM_LINE, TranslationSource.ITEM_PARAGRAPH);

    public static void main(String[] args) throws Exception {
        for (String protocol : List.of("SN", "TSP", "HYBRID")) {
            for (boolean checksum : List.of(false, true)) testSources(protocol, checksum);
        }
        testLegacy();
        testRestart();
        System.out.println("RemainingSourceCacheTest passed (isolation, strict restore, legacy migration, restart)");
    }

    private static TranslationRequestContext context(String language, String protocol, boolean checksum) {
        return new TranslationRequestContext("secret", "https://unused.invalid", "test", "openai", 500,
                "version", 0.2, false, false, protocol, checksum, "chat", language, "prompt:" + language, null);
    }

    private static StyledText source() {
        return StyledText.ofBossBar(Component.literal("Health 10").setStyle(Style.EMPTY.withColor(0xFF5555)));
    }

    private static TranslationCacheKey key(TranslationSource source, StyledText text, TranslationRequestContext ctx) {
        var format = TranslationFormatRegistry.forId(ctx.protocolId(), ctx.tspChecksum());
        return TranslationCacheKey.fromRequest(source, format.encode(text).template(), format.id(), ctx);
    }

    private static TranslationCacheEntry entry(TranslationCacheKey key, StyledText text) {
        var format = TranslationFormatRegistry.forId(key.protocol(), key.tspChecksum());
        return new TranslationCacheEntry(key.protocol(), key.originalTemplate().replace("Health", "生命"),
                format.encode(text).registryHash(), key.tspChecksum());
    }

    private static void testSources(String protocol, boolean checksum) {
        var service = TranslationService.withCache();
        try {
            var ctx = context("zh_cn", protocol, checksum);
            StyledText text = source();
            for (TranslationSource source : SOURCES) {
                var key = key(source, text, ctx);
                service.putCached(key, entry(key, text));
                var hit = service.findCached(key, ctx, text, null);
                equal(TranslationService.CacheLookupStatus.VALID_HIT, hit.status(), "typed hit " + source + protocol);
                equal("生命 10", hit.component().getString(), "translation restored");
                var otherLanguage = context("ja_jp", protocol, checksum);
                check(!service.findCached(key(source, text, otherLanguage), otherLanguage, text, null).hit(), "language isolated");
                for (TranslationSource other : SOURCES) {
                    if (source != other) check(!key.storageKey().equals(key(other, text, ctx).storageKey()), "source identities differ");
                }
            }
            var line = key(TranslationSource.ITEM_LINE, text, ctx);
            var paragraph = key(TranslationSource.ITEM_PARAGRAPH, text, ctx);
            service.putCached(paragraph.storageKey(), service.getCached(line.storageKey()));
            equal(TranslationService.CacheLookupStatus.REJECTED,
                    service.findCached(paragraph, ctx, text, null).status(), "line record cannot be used as paragraph");
            if (!"SN".equals(protocol)) {
                var book = key(TranslationSource.BOOK_PAGE, text, ctx);
                TranslationCacheEntry broken = new TranslationCacheEntry(protocol, entry(book, text).template(), "wrong", checksum);
                service.putCached(book, broken);
                check(!service.findCached(book, ctx, text, null).hit(), "book keeps registry validation");
                var dialogue = key(TranslationSource.RAVENGARD_DIALOGUE, text, ctx);
                StyledText current = StyledText.ofBossBar(Component.literal("Health 99").setStyle(Style.EMPTY.withColor(0x55FF55)));
                equal("生命 99", service.findCached(dialogue, ctx, current, null).component().getString(), "dynamic dialogue restores current numbers/colors");
            } else {
                service.putCached(line, new TranslationCacheEntry("SN", "生命 {0}", null, false));
                check(!service.findCached(line, ctx, text, null).hit(), "SN missing style tags rejected");
            }
        } finally { service.shutdown(); }
    }

    private static void testLegacy() {
        var service = TranslationService.withCache();
        try {
            var ctx = context("zh_cn", "TSP-HYBRID", true);
            var text = source();
            for (TranslationSource source : List.of(TranslationSource.BOOK_PAGE, TranslationSource.RAVENGARD_DIALOGUE)) {
                var key = key(source, text, ctx);
                var format = TranslationFormatRegistry.forId(key.protocol(), true);
                String oldKey = LegacyTranslationCacheKeys.forRequest(key, format, ctx, service::buildCacheKey).getFirst();
                service.putCached(oldKey, entry(key, text).toJson());
                equal(TranslationService.CacheLookupStatus.LEGACY_MIGRATED,
                        service.findCached(key, ctx, text, null).status(), "legacy source migrated " + source);
                check(service.getCached(oldKey) != null, "legacy record preserved");
                check(TranslationRecord.parse(service.getCached(key.storageKey())) != null, "versioned record written");
            }
            var tooltip = key(TranslationSource.RAVENGARD_TOOLTIP, text, ctx);
            String legacyTooltip = LegacyTranslationCacheKeys.ravengardTooltip(tooltip, ctx, "test:blade", 2, text.plainText());
            service.putCached(legacyTooltip, entry(tooltip, text).toJson());
            check(!service.findRavengardTooltipCached(tooltip, ctx, text, "test:other", 2, null).hit(), "old tooltip item identity enforced");
            check(!service.findRavengardTooltipCached(tooltip, ctx, text, "test:blade", 3, null).hit(), "old tooltip line index enforced");
            equal(TranslationService.CacheLookupStatus.LEGACY_MIGRATED,
                    service.findRavengardTooltipCached(tooltip, ctx, text, "test:blade", 2, null).status(), "old tooltip migrated");
            var item = key(TranslationSource.ITEM_LINE, text, ctx);
            String unprefixed = service.buildCacheKey(TranslationFormatRegistry.forId("HYBRID", true).stripFormatTags(item.originalTemplate()));
            service.putCached(unprefixed, entry(item, text).toJson());
            check(!service.findCached(item, ctx, text, null).hit(), "ambiguous item record not guessed");
            check(service.getCached(unprefixed) != null, "ambiguous item record preserved");
        } finally { service.shutdown(); }
    }

    private static void testRestart() throws Exception {
        var field = ModConfig.class.getDeclaredField("instance"); field.setAccessible(true);
        Object previous = field.get(null);
        var ctor = ModConfig.class.getDeclaredConstructor(); ctor.setAccessible(true);
        field.set(null, ctor.newInstance());
        Path root = Files.createTempDirectory("translex-remaining-sources-");
        try {
            var ctx = context("zh_cn", "HYBRID", true);
            var text = source();
            var writer = TranslationService.withCache();
            try {
                writer.initializeCache(root.resolve("cache").toFile());
                for (var source : SOURCES) {
                    var key = key(source, text, ctx);
                    writer.putCached(key, entry(key, text));
                }
            } finally { writer.shutdown(); }
            var reader = TranslationService.withCache();
            try {
                reader.initializeCache(root.resolve("cache").toFile());
                for (var source : SOURCES) check(reader.findCached(key(source, text, ctx), ctx, text, null).hit(), "restart " + source);
            } finally { reader.shutdown(); }
        } finally {
            field.set(null, previous);
            try (var paths = Files.walk(root)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
            }
        }
    }

    private static void check(boolean condition, String message) { if (!condition) throw new AssertionError(message); }
    private static void equal(Object expected, Object actual, String message) {
        if (!Objects.equals(expected, actual)) throw new AssertionError(message + ": " + expected + " != " + actual);
    }
}
