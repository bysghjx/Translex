package top.iencand.translex.client.translate;

import java.util.Objects;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import top.iencand.translex.client.translate.cache.TranslationCacheManager;
import top.iencand.translex.client.translate.cache.TranslationCacheKey;
import top.iencand.translex.client.translate.cache.StructuredTranslationCache;
import top.iencand.translex.client.translate.model.TranslationCacheEntry;
import top.iencand.translex.client.translate.model.TranslationFormat;
import top.iencand.translex.client.translate.model.TranslationFormatRegistry;
import top.iencand.translex.client.translate.model.StyledText;
import top.iencand.translex.client.web.MetricsCollector;
import net.minecraft.network.chat.Component;

/**
 * Shared translation service boundary used by the chat and item pipelines.
 *
 * <p>The service owns the shared transport and persistent translation cache
 * boundary. Pipeline code can therefore use one lifecycle without needing to
 * know which concrete cache manager performs the storage.</p>
 */
public final class TranslationService {

    private static final Logger LOGGER = LoggerFactory.getLogger("Translex/TranslationService");
    private final TranslationRequester requester;
    private final TranslationCacheManager cacheManager;
    private final StructuredTranslationCache structuredCache;
    private final SharedTranslationRequests requests;
    private final java.util.concurrent.atomic.AtomicBoolean shutdown = new java.util.concurrent.atomic.AtomicBoolean();

    public TranslationService() {
        this(new TranslationRequester(), null);
    }

    TranslationService(TranslationRequester requester) {
        this(requester, null);
    }

    TranslationService(TranslationRequester requester, TranslationCacheManager cacheManager) {
        this.requester = requester;
        this.requests = new SharedTranslationRequests(requester);
        this.cacheManager = cacheManager;
        this.structuredCache = cacheManager == null ? null
                : new StructuredTranslationCache(cacheManager, cacheManager::buildCacheKey);
    }

    /** 创建拥有持久缓存生命周期的共享服务实例。 */
    public static TranslationService withCache() {
        return new TranslationService(new TranslationRequester(), new TranslationCacheManager());
    }

    private TranslationCacheManager requireCacheManager() {
        return Objects.requireNonNull(
                cacheManager,
                "This TranslationService instance does not own a cache");
    }

    public void request(TranslationRequest request, Consumer<TranslationResult> callback) {
        requestCancellable(request, callback);
    }

    /** Adds one independently cancellable subscriber to a shared translation request. */
    public RequestHandle requestCancellable(
            TranslationRequest request, Consumer<TranslationResult> callback) {
        return requestCancellable(request, null, callback);
    }

    /** Only the request that starts the shared transport records physical sends. */
    public RequestHandle requestCancellable(TranslationRequest request, java.util.function.IntConsumer onSend,
                                            Consumer<TranslationResult> callback) {
        return requestTracked(request, new RequestPolicy(() -> true, onSend, null, null), callback);
    }

    public record RequestPolicy(java.util.function.BooleanSupplier needed,
                                java.util.function.IntConsumer onSend, String format, String lines, RequestRows rows,
                                java.util.function.Supplier<RequestPriority> priority, RequestUsage usage) {
        public RequestPolicy(java.util.function.BooleanSupplier needed, java.util.function.IntConsumer onSend,
                             String format, String lines) {
            this(needed, onSend, format, lines, null);
        }
        public RequestPolicy(java.util.function.BooleanSupplier needed, java.util.function.IntConsumer onSend,
                             String format, String lines, RequestRows rows) {
            this(needed, onSend, format, lines, rows, () -> RequestPriority.MANUAL, RequestUsage.DIRECT);
        }
    }

    void setBackgroundBudget(int tokens) { requester.budget().configure(tokens); }
    public boolean backgroundPaused(RequestUsage.Source source) { return requester.budget().paused(source); }

    void whileDispatchPaused(Runnable action) { requester.scheduler().whilePaused(action); }

    public void refreshPriority() { requester.refreshPriority(); }

    public RequestHandle requestTracked(TranslationRequest request, RequestPolicy policy,
                                        Consumer<TranslationResult> callback) {
        return requests.requestTracked(request, policy, callback);
    }

    public void testConnection(
            String apiKey,
            String apiUrl,
            String model,
            String providerId,
            int maxTokens,
            String anthropicVersion,
            Consumer<ConnectionTestResult> callback) {
        requester.testConnection(
                apiKey,
                apiUrl,
                model,
                providerId,
                maxTokens,
                anthropicVersion,
                result -> callback.accept(new ConnectionTestResult(result.success(), result.message())));
    }

    /**
     * Resolve a protocol id at the shared service boundary.
     *
     * <p>Callers keep their existing protocol-specific rendering and fallback
     * behavior, while canonicalization, legacy aliases, capability checks and
     * checksum-sensitive format construction stay in one place.</p>
     */
    public String canonicalProtocolId(String protocolId) {
        return TranslationFormatRegistry.canonicalId(protocolId);
    }

    /**
     * Resolves a protocol at the public service boundary.
     *
     * <p>Known ids and legacy aliases retain their canonical identity:
     * {@code SN}, {@code TSP}/{@code TSP-FULL}, and
     * {@code HYBRID}/{@code TSP-HYBRID}. Unknown values are normalized to
     * {@code SN}, matching the existing format fallback while preventing an
     * unsupported id from leaking into task or cache metadata.</p>
     */
    public String resolveProtocolId(String protocolId) {
        return TranslationFormatRegistry.resolveId(protocolId);
    }

    /** Returns whether the input is a supported protocol id or legacy alias. */
    public boolean isSupportedProtocol(String protocolId) {
        String canonical = canonicalProtocolId(protocolId);
        return "SN".equals(canonical)
                || "TSP".equals(canonical)
                || "HYBRID".equals(canonical);
    }

    /** Returns whether the selected protocol uses the TSP token grammar. */
    public boolean usesTspSyntax(String protocolId) {
        return TranslationFormatRegistry.usesTspSyntax(protocolId);
    }

    /**
     * Creates the protocol implementation using an explicit configuration
     * snapshot. This overload deliberately never reads active ModConfig.
     */
    public TranslationFormat formatFor(String protocolId, boolean tspChecksum) {
        return TranslationFormatRegistry.forId(resolveProtocolId(protocolId), tspChecksum);
    }

    /**
     * Decodes a final translation with the task's protocol snapshot.
     *
     * <p>This is intentionally different from cache restoration: an async
     * result which cannot be decoded must render the original text, while a
     * cache entry which cannot be decoded must be treated as a cache miss and
     * requested again. Keeping that distinction at the call sites avoids
     * changing cache behavior while sharing the final-result fallback.</p>
     */
    public DecodeResult decodeOrFallback(
            String protocolId,
            boolean tspChecksum,
            String template,
            StyledText original,
            boolean isParagraph,
            String registryHash,
            tsp.RecoveryStats recoveryStats) {
        Objects.requireNonNull(original, "original");
        TranslationFormat format = formatFor(protocolId, tspChecksum);
        Component decoded = format.decode(
                template, original, isParagraph, registryHash, recoveryStats);
        return decoded == null
                ? new DecodeResult(original.component(), false)
                : new DecodeResult(decoded, true);
    }

    /**
     * Strict variant for cache-backed pipelines. Protocol recovery fallbacks
     * are display-only and must not be stored as successful translations.
     */
    public DecodeResult decodeStrictOrFallback(
            String protocolId,
            boolean tspChecksum,
            String template,
            StyledText original,
            boolean isParagraph,
            String registryHash,
            tsp.RecoveryStats recoveryStats) {
        Objects.requireNonNull(original, "original");
        TranslationFormat format = formatFor(protocolId, tspChecksum);
        Component decoded = format.decodeStrict(
                template, original, isParagraph, registryHash, recoveryStats);
        return decoded == null
                ? new DecodeResult(original.component(), false)
                : new DecodeResult(decoded, true);
    }

    /**
     * Result of the final translation decode boundary.
     *
     * @param component decoded output, or the original component on fallback
     * @param decoded whether the translated template decoded successfully
     */
    public record DecodeResult(Component component, boolean decoded) {
    }

    /**
     * Restores one cached translation using the cache entry's protocol and
     * checksum snapshot. Any malformed entry or decode failure falls back to
     * the original component so a cache problem cannot damage the tooltip.
     */
    public static Component restoreCached(
            TranslationCacheEntry entry,
            Component original,
            boolean isParagraph,
            boolean tspChecksumFallback) {
        if (original == null || entry == null) {
            return original;
        }
        try {
            if (entry.registryHash() != null && !entry.registryHash().isEmpty()
                    && entry.template() != null && entry.template().isEmpty()) {
                LOGGER.warn("Cached translation has empty template: format={}", entry.format());
            }
            TranslationFormat format = TranslationFormatRegistry.forId(
                    entry.format(), entry.tspChecksumOr(tspChecksumFallback));
            Component decoded = format.decode(
                    entry.template(), original, isParagraph, entry.registryHash());
            if (decoded == null) {
                LOGGER.warn("Cached translation decode failed: format={} paragraph={} registryHash={}",
                        entry.format(), isParagraph, entry.registryHash());
            }
            return decoded != null ? decoded : original;
        } catch (RuntimeException exception) {
            LOGGER.warn("Cached translation restore failed: format={} paragraph={}",
                    entry.format(), isParagraph, exception);
            return original;
        }
    }

    /**
     * Strict static restore for render mixins. Smart fallback is a diagnostic
     * display result, never a valid cached translation.
     */
    public static Component restoreCachedStrict(
            TranslationCacheEntry entry,
            Component original,
            boolean isParagraph,
            boolean tspChecksumFallback) {
        return restoreCachedStrict(
                entry, StyledText.of(original), isParagraph, tspChecksumFallback);
    }

    /**
     * Strict static restore for callers that need a source-specific numeric
     * protection policy. Dynamic tooltips protect numeric runs embedded in
     * labels, so they must be restored with the same {@link StyledText}
     * adapter that encoded them.
     */
    public static Component restoreCachedStrict(
            TranslationCacheEntry entry,
            StyledText original,
            boolean isParagraph,
            boolean tspChecksumFallback) {
        if (original == null || entry == null) {
            return null;
        }
        try {
            TranslationFormat format = TranslationFormatRegistry.forId(
                    entry.format(), entry.tspChecksumOr(tspChecksumFallback));
            if (TranslationCacheEntry.isPreview(entry.template())) return null;
            String registry = entry.registryHash();
            if (entry.sourceTemplate() != null) {
                // Same wire text (including tag layout) can be rendered with today's colors.
                if (!entry.sourceTemplate().equals(format.encode(original).template())) return null;
                registry = null;
            }
            return format.decodeStrict(
                    entry.template(), original, isParagraph,
                    registry, null);
        } catch (RuntimeException exception) {
            LOGGER.warn("Strict cached translation restore failed: format={} paragraph={}",
                    entry.format(), isParagraph, exception);
            return null;
        }
    }

    /**
     * Restores a cache entry through the shared service boundary.
     *
     * <p>This overload is the preferred path for active translation pipelines:
     * it uses the entry's protocol/checksum snapshot and can feed recovery
     * statistics to TSP. It returns {@code null} on decode failure so callers
     * can treat the entry as a cache miss. The static overload remains for
     * legacy render mixins that do not own a service instance yet and keeps
     * its original-component fallback behavior.</p>
     */
    public Component restoreCached(
            TranslationCacheEntry entry,
            Component original,
            boolean isParagraph,
            boolean tspChecksumFallback,
            tsp.RecoveryStats recoveryStats) {
        if (original == null || entry == null) {
            return original;
        }
        return restoreCached(
                entry, StyledText.of(original), isParagraph,
                tspChecksumFallback, recoveryStats);
    }

    /** StyledText-native overload used by the item pipeline. */
    public Component restoreCached(
            TranslationCacheEntry entry,
            StyledText original,
            boolean isParagraph,
            boolean tspChecksumFallback,
            tsp.RecoveryStats recoveryStats) {
        if (original == null || entry == null) {
            return original == null ? null : original.component();
        }
        try {
            TranslationFormat format = formatFor(
                    entry.format(), entry.tspChecksumOr(tspChecksumFallback));
            Component decoded = format.decode(
                    entry.template(), original, isParagraph,
                    entry.registryHash(), recoveryStats);
            if (decoded == null) {
                LOGGER.warn("Cached translation decode failed: format={} paragraph={} registryHash={}",
                        entry.format(), isParagraph, entry.registryHash());
            }
            return decoded;
        } catch (RuntimeException exception) {
            LOGGER.warn("Cached translation restore failed: format={} paragraph={}",
                    entry.format(), isParagraph, exception);
            return null;
        }
    }

    /** Strict cache restore used where display fallbacks must be cache misses. */
    public Component restoreCachedStrict(
            TranslationCacheEntry entry,
            StyledText original,
            boolean isParagraph,
            boolean tspChecksumFallback,
            tsp.RecoveryStats recoveryStats) {
        if (original == null || entry == null) {
            return original == null ? null : original.component();
        }
        try {
            TranslationFormat format = formatFor(
                    entry.format(), entry.tspChecksumOr(tspChecksumFallback));
            Component decoded = format.decodeStrict(
                    entry.template(), original, isParagraph,
                    entry.registryHash(), recoveryStats);
            if (decoded == null) {
                LOGGER.warn("Strict cached translation decode failed: format={} paragraph={} registryHash={}",
                        entry.format(), isParagraph, entry.registryHash());
            }
            return decoded;
        } catch (RuntimeException exception) {
            LOGGER.warn("Strict cached translation restore failed: format={} paragraph={}",
                    entry.format(), isParagraph, exception);
            return null;
        }
    }

    /** 初始化共享持久缓存。 */
    public void initializeCache(java.io.File file) {
        if (file != null) {
            requireCacheManager().init(file);
        }
    }

    /** 配置重载时刷新缓存容量、持久化开关和保存计划。 */
    public void applyCacheConfig() {
        requireCacheManager().applyConfig();
    }

    /** 返回兼容旧调用方的缓存管理器视图。 */
    public TranslationCacheManager cacheManager() {
        return requireCacheManager();
    }

    /** 规范化缓存键。 */
    public String buildCacheKey(String original) {
        return requireCacheManager().buildCacheKey(original);
    }

    public enum CacheLookupStatus { MISS, VALID_HIT, REJECTED, LEGACY_MIGRATED }

    public record CacheLookup(CacheLookupStatus status, String template, Component component, TranslationCacheEntry entry) {
        public boolean hit() { return component != null; }
    }

    public CacheLookup findDynamicCached(TranslationCacheKey.Prepared prepared, TranslationRequestContext context,
                                         StyledText original, tsp.RecoveryStats recoveryStats) {
        return mapCacheLookup(requireStructuredCache().find(prepared, context, original, recoveryStats,
                this::decodeCachedEntry));
    }

    /** Compatibility name for the first migrated dynamic sources. */
    public CacheLookup findDynamicCached(TranslationCacheKey key, TranslationRequestContext context,
                                         StyledText original, tsp.RecoveryStats recoveryStats) {
        return findCached(key, context, original, recoveryStats);
    }

    public CacheLookup findCached(TranslationCacheKey key, TranslationRequestContext context,
                                  StyledText original, tsp.RecoveryStats recoveryStats) {
        return mapCacheLookup(requireStructuredCache().find(key, context, original, recoveryStats,
                this::decodeCachedEntry));
    }

    public CacheLookup findItemCached(TranslationCacheKey key, TranslationRequestContext context,
                                      StyledText original, tsp.RecoveryStats stats, long resetAt) {
        return mapCacheLookup(requireStructuredCache().find(key, context, original, stats,
                this::decodeCachedEntry, resetAt));
    }

    public CacheLookup findRavengardTooltipCached(TranslationCacheKey key, TranslationRequestContext context,
                                                  StyledText original, String itemId, int lineIndex,
                                                  tsp.RecoveryStats recoveryStats) {
        return mapCacheLookup(requireStructuredCache().findRavengardTooltip(
                key, context, original, itemId, lineIndex, recoveryStats, this::decodeCachedEntry));
    }

    private CacheLookup mapCacheLookup(StructuredTranslationCache.Lookup lookup) {
        return new CacheLookup(CacheLookupStatus.valueOf(lookup.status().name()),
                lookup.template(), lookup.component(), lookup.entry());
    }

    private Component decodeCachedEntry(TranslationCacheEntry entry, StyledText original,
                                        boolean isParagraph, tsp.RecoveryStats recoveryStats) {
        return restoreCachedStrict(entry, original, isParagraph,
                entry.tspChecksumOr(false), recoveryStats);
    }

    private StructuredTranslationCache requireStructuredCache() {
        return Objects.requireNonNull(structuredCache,
                "This TranslationService instance does not own a cache");
    }

    /** Stores a validated versioned record; legacy callers keep using the string overload. */
    public void putCached(TranslationCacheKey key, TranslationCacheEntry entry) {
        requireStructuredCache().put(key, entry);
    }

    /** 按规范化键查询缓存。 */
    public String getCached(String cacheKey) {
        String cached = requireCacheManager().getByCacheKey(cacheKey);
        if (cached != null) MetricsCollector.get().recordLocalHit();
        return cached;
    }

    /** 按规范化键写入缓存。 */
    public void putCached(String cacheKey, String translated) {
        requireCacheManager().putByCacheKey(cacheKey, translated);
        if (cacheKey != null && translated != null) {
            MetricsCollector.get().recordLocalCacheWrite();
        }
    }

    /** 删除损坏或失效的缓存项。 */
    public void removeCached(String cacheKey) {
        requireCacheManager().removeByCacheKey(cacheKey);
    }

    public void shutdown() {
        if (!shutdown.compareAndSet(false, true)) return;
        try {
            requests.shutdown();
        } finally {
            if (cacheManager != null) cacheManager.shutdown();
        }
    }
}
