package top.iencand.translex.client.translate.cache;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.function.Supplier;
import java.util.Objects;
import java.util.function.UnaryOperator;
import net.minecraft.network.chat.Component;
import top.iencand.translex.client.translate.TranslationRequestContext;
import top.iencand.translex.client.translate.model.SnFormat;
import top.iencand.translex.client.translate.model.StyledText;
import top.iencand.translex.client.translate.model.TranslationCacheEntry;
import top.iencand.translex.client.translate.model.TranslationFormatRegistry;
import top.iencand.translex.client.web.MetricsCollector;
import top.iencand.translex.client.web.CacheDiagnostics;

/** Structured cache identity, validation, legacy migration, and storage. */
public final class StructuredTranslationCache {
    private final TranslationCacheManager manager;
    private final UnaryOperator<String> keyNormalizer;
    // Memoize immutable parses only. The underlying cache decides whether a value exists,
    // and decoding, style checks and reset timestamps still run on every lookup.
    private record Parsed(String storageKey, String raw, TranslationRecord record) {}
    private final LinkedHashMap<TranslationCacheKey, Parsed> recent = new LinkedHashMap<>(32, 0.75f, true);

    private synchronized Parsed recent(TranslationCacheKey key) {
        return recent.get(key);
    }

    private synchronized void remember(TranslationCacheKey key, String storageKey, String value, TranslationRecord record) {
        if (value.length() + storageKey.length() > 8192) return;
        recent.put(key, new Parsed(storageKey, value, record));
        if (recent.size() > 128) recent.pollFirstEntry();
    }

    public StructuredTranslationCache(TranslationCacheManager manager, UnaryOperator<String> keyNormalizer) {
        this.manager = Objects.requireNonNull(manager, "manager");
        this.keyNormalizer = Objects.requireNonNull(keyNormalizer, "keyNormalizer");
    }

    public Lookup find(TranslationCacheKey key, TranslationRequestContext context,
                       StyledText original, tsp.RecoveryStats recoveryStats, CachedEntryDecoder decoder) {
        return find(key, context, original, recoveryStats, decoder, 0L);
    }

    public Lookup find(TranslationCacheKey key, TranslationRequestContext context,
                       StyledText original, tsp.RecoveryStats recoveryStats, CachedEntryDecoder decoder,
                       long resetAt) {
        return find(key, context, original, recoveryStats, () -> legacyKeys(key, context), decoder, resetAt, null);
    }

    public Lookup find(TranslationCacheKey.Prepared prepared, TranslationRequestContext context,
                       StyledText original, tsp.RecoveryStats recoveryStats, CachedEntryDecoder decoder) {
        var key = prepared.key();
        return find(key, context, original, recoveryStats, () -> legacyKeys(key, context), decoder, 0L, prepared.storage());
    }

    private List<String> legacyKeys(TranslationCacheKey key, TranslationRequestContext context) {
        return LegacyTranslationCacheKeys.forRequest(key,
                TranslationFormatRegistry.forId(key.protocol(), key.tspChecksum()), context, keyNormalizer);
    }

    public Lookup findRavengardTooltip(TranslationCacheKey key, TranslationRequestContext context,
                                       StyledText original, String itemId, int lineIndex,
                                       tsp.RecoveryStats recoveryStats, CachedEntryDecoder decoder) {
        if (key.source() != TranslationSource.RAVENGARD_TOOLTIP) {
            throw new IllegalArgumentException("Expected Ravengard tooltip source");
        }
        return find(key, context, original, recoveryStats, () -> List.of(LegacyTranslationCacheKeys.ravengardTooltip(
                key, context, itemId, lineIndex, original.plainText())), decoder, 0L, null);
    }

    private Lookup find(TranslationCacheKey key, TranslationRequestContext context, StyledText original,
                        tsp.RecoveryStats recoveryStats, Supplier<List<String>> legacyKeys,
                        CachedEntryDecoder decoder, long resetAt, String storageKey) {
        Objects.requireNonNull(original, "original");
        Objects.requireNonNull(decoder, "decoder");
        if (!key.equals(TranslationCacheKey.fromRequest(key.source(), key.originalTemplate(), key.protocol(), context))) {
            throw new IllegalArgumentException("Cache key and request context do not match");
        }

        Parsed parsed = recent(key);
        if (storageKey == null) storageKey = parsed == null ? key.storageKey() : parsed.storageKey();
        String value = manager.getByCacheKey(storageKey);
        boolean rejected = false;
        if (value != null) {
            boolean reused = parsed != null && value.equals(parsed.raw());
            TranslationRecord record = reused ? parsed.record() : TranslationRecord.parse(value);
            if (record != null && record.key().equals(key) && (resetAt == 0 || record.createdAtMillis() > resetAt)) {
                Component decoded = restore(key, record.translation(), original, recoveryStats, decoder,
                        Boolean.TRUE.equals(record.confirmedUnchanged()));
                if (decoded != null) {
                    if (!reused) remember(key, storageKey, value, record);
                    CacheDiagnostics.get().recordLookup(key.source(), Status.VALID_HIT);
                    MetricsCollector.get().recordLocalHit();
                    return new Lookup(Status.VALID_HIT, record.translation().template(), decoded, record.translation());
                }
            }
            // A reset or an incompatible render layout is local to this lookup.
            // Preserve reusable variants and ambiguous historical originals.
            if (record == null || !record.key().equals(key)
                    || TranslationCacheEntry.isPreview(record.translation().template())
                    || (key.source() == TranslationSource.BOSSBAR_TITLE
                        && key.originalTemplate().equals(record.translation().template()))) {
                manager.removeIfUnchanged(storageKey, value);
            }
            rejected = true;
        }

        for (String oldKey : legacyKeys.get()) {
            String oldValue = manager.getByCacheKey(oldKey);
            if (oldValue == null) continue;
            TranslationCacheEntry entry = TranslationCacheEntry.parse(oldValue);
            Component decoded = restore(key, entry, original, recoveryStats, decoder, false);
            if (decoded != null) {
                TranslationCacheEntry migrated = new TranslationCacheEntry(
                        key.protocol(), entry.template(), isDynamicSource(key) ? null : entry.registryHash(), key.tspChecksum());
                put(key, migrated);
                CacheDiagnostics.get().recordLookup(key.source(), Status.LEGACY_MIGRATED);
                MetricsCollector.get().recordLocalHit();
                return new Lookup(Status.LEGACY_MIGRATED, entry.template(), decoded, migrated);
            }
            // Keep old text-only values: a later request may have a compatible style layout.
            rejected = true;
        }
        Status status = rejected ? Status.REJECTED : Status.MISS;
        CacheDiagnostics.get().recordLookup(key.source(), status);
        return new Lookup(status, null, null, null);
    }

    private static Component restore(TranslationCacheKey key, TranslationCacheEntry entry, StyledText original,
                                     tsp.RecoveryStats recoveryStats, CachedEntryDecoder decoder, boolean confirmed) {
        if (entry == null || !key.protocol().equals(entry.format())
                || (entry.tspChecksum() != null && !"SN".equals(key.protocol())
                    && entry.tspChecksum() != key.tspChecksum())
                || !TranslationRecord.hasSameNumericPlaceholders(key.originalTemplate(), entry.template())) {
            return null;
        }
        if (entry.template() == null || entry.template().isBlank()
                || TranslationCacheEntry.isPreview(entry.template())) return null;
        if (key.originalTemplate().equals(entry.template())) {
            boolean historicalFallback = switch (key.source()) {
                case ENTITY_NAME, SCREEN_TEXT, BOOK_PAGE, RAVENGARD_TOOLTIP -> !confirmed;
                case BOSSBAR_TITLE -> true;
                default -> false;
            };
            if (historicalFallback) return null;
        }
        if ("SN".equals(key.protocol()) && !SnFormat.hasSameStyleTags(key.originalTemplate(), entry.template())) return null;
        boolean item = key.source() == TranslationSource.ITEM_LINE || key.source() == TranslationSource.ITEM_PARAGRAPH;
        if (item && !TranslationFormatRegistry.forId(key.protocol(), key.tspChecksum())
                .encode(original).template().equals(key.originalTemplate())) return null;
        TranslationCacheEntry normalized = new TranslationCacheEntry(key.protocol(), entry.template(),
                isDynamicSource(key) || item ? null : entry.registryHash(), key.tspChecksum());
        return decoder.decode(normalized, original, key.source() == TranslationSource.ITEM_PARAGRAPH, recoveryStats);
    }

    private static boolean isDynamicSource(TranslationCacheKey key) {
        return switch (key.source()) {
            case ENTITY_NAME, BOSSBAR_TITLE, SCREEN_TEXT, RAVENGARD_TOOLTIP, RAVENGARD_DIALOGUE,
                    NPC_DIALOGUE -> true;
            default -> false;
        };
    }

    public void put(TranslationCacheKey key, TranslationCacheEntry entry) {
        if (TranslationCacheEntry.isPreview(entry.template())) return;
        TranslationRecord record = TranslationRecord.create(key, entry);
        manager.putByCacheKey(key.storageKey(), record.toJson());
        MetricsCollector.get().recordLocalCacheWrite();
    }

    public enum Status { MISS, VALID_HIT, REJECTED, LEGACY_MIGRATED }

    public record Lookup(Status status, String template, Component component, TranslationCacheEntry entry) {
    }

    @FunctionalInterface
    public interface CachedEntryDecoder {
        Component decode(TranslationCacheEntry entry, StyledText original, boolean isParagraph,
                         tsp.RecoveryStats recoveryStats);
    }
}
