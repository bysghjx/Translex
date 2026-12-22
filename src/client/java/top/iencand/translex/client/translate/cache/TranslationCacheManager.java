package top.iencand.translex.client.translate.cache;

import java.io.File;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import top.iencand.translex.client.config.ModConfig;
import top.iencand.translex.client.translate.model.SkyBlockTerm;
import top.iencand.translex.client.web.ConsoleBroadcaster;

/**
 * 缓存管理器，提供词库覆盖、数字规范化键值和增量磁盘分片持久化。
 *
 * <p>查找顺序：词库 → 内存 (L1) → 磁盘分片 (L2) → AI。</p>
 */
public class TranslationCacheManager {
    private static final Pattern LEGACY_COLOR = Pattern.compile("§[0-9a-fk-or]");
    private static final Pattern LEGACY_SPACE = Pattern.compile("\\s+");
    private final TranslationCache cache;
    private final ScheduledExecutorService saveScheduler;
    private final Object lifecycleLock = new Object();
    private ScheduledFuture<?> saveTask;
    private long scheduleGeneration;
    private long scheduledIntervalMillis;
    private boolean persistenceEnabled;
    private boolean periodicEnabled;
    private boolean closed;
    private boolean dictionaryInitialized;


    private static final Map<Pattern, String> GLOSSARY_PATTERNS = buildGlossaryPatterns();

    private static Map<Pattern, String> buildGlossaryPatterns() {
        Map<Pattern, String> map = new LinkedHashMap<>();
        for (SkyBlockTerm term : SkyBlockTerm.VALUES) {
            map.put(Pattern.compile("\\b" + Pattern.quote(term.getEn()) + "\\b"), term.getZh());
        }
        return map;
    }

    private File cacheFile;

    public TranslationCacheManager() {
        this(new TranslationCache(), newSaveScheduler());
    }

    /** Package boundary for deterministic scheduling and I/O failure tests. */
    TranslationCacheManager(TranslationCache cache, ScheduledExecutorService saveScheduler) {
        this.cache = cache;
        this.saveScheduler = saveScheduler;
    }

    private static ScheduledExecutorService newSaveScheduler() {
        ScheduledThreadPoolExecutor executor = new ScheduledThreadPoolExecutor(1, runnable -> {
            Thread thread = new Thread(runnable, "Translex-CacheSave");
            thread.setDaemon(true);
            return thread;
        });
        executor.setRemoveOnCancelPolicy(true);
        return executor;
    }

    /** Remember the path even when persistence starts disabled; load only when enabled. */
    public void init(File file) {
        synchronized (lifecycleLock) {
            if (closed || file == null) return;
            File absolute = file.getAbsoluteFile();
            if (cacheFile != null && !cacheFile.equals(absolute)) {
                throw new IllegalStateException("Cannot change cache directory during a session");
            }
            cacheFile = absolute;
            applyConfig(ModConfig.get());
        }
    }

    /** Apply the listener's current snapshot without creating another save worker. */
    public void applyConfig() {
        applyConfig(ModConfig.get());
    }

    public TranslationCache.Counts counts() { return cache.counts(); }

    public void applyConfig(ModConfig config) {
        synchronized (lifecycleLock) {
            if (closed) return;
            cache.setMaxSize(config.cacheMaxEntries);
            persistenceEnabled = config.enableCachePersistence;
            periodicEnabled = config.enablePeriodicSave;
            long intervalMillis = ModConfig.clampPeriodicSaveInterval(config.periodicSaveInterval) * 50L;
            if (persistenceEnabled) ensureInitialized();
            boolean shouldSchedule = persistenceEnabled && periodicEnabled && cacheFile != null;
            if (shouldSchedule && saveTask != null && !saveTask.isDone()
                    && intervalMillis == scheduledIntervalMillis) return;
            cancelSaveTask();
            if (shouldSchedule) {
                scheduledIntervalMillis = intervalMillis;
                long generation = scheduleGeneration;
                saveTask = saveScheduler.scheduleWithFixedDelay(() -> autoSave(generation),
                        intervalMillis, intervalMillis, TimeUnit.MILLISECONDS);
            }
        }
    }

    private void ensureInitialized() {
        if (cacheFile == null) return;
        if (!cache.isInitialized()) cache.load(cacheFile);
        if (cache.isInitialized() && !dictionaryInitialized) {
            top.iencand.translex.client.translate.model.TermDictionary.get()
                    .load(new File(cacheFile.getParentFile(), "term_dict.json"));
            dictionaryInitialized = true;
        }
    }

    private void cancelSaveTask() {
        scheduleGeneration++;
        if (saveTask != null) saveTask.cancel(false);
        saveTask = null;
        scheduledIntervalMillis = 0;
    }

    // ===============================================================
    // 词库查询（公开给 TranslationSplitter 使用）
    // ===============================================================

    public String applyGlossary(String text) {
        return applyGlossaryStatic(text);
    }

    /** 静态词库替换：供不持有缓存管理器的聊天管线复用（词库为静态、无状态）。
     *  委托 TermDictionary（含 SkyBlockTerm 属性名 + 附魔名 + 专有词汇）。 */
    public static String applyGlossaryStatic(String text) {
        if (text == null) return null;
        return top.iencand.translex.client.translate.model.TermDictionary.get().apply(text);
    }

    // ===============================================================
    // 旧键规范化（保留价格等数字）
    // ===============================================================

    /**
     * 构建规范化的缓存键：去除颜色码 → 转小写 → 压缩空白。
     * 注意：不进行数字规范化，价格敏感的行必须精确匹配。
     */
    public String buildCacheKey(String original) {
        if (original == null) return "";
        String visible = original.indexOf('§') < 0 ? original : LEGACY_COLOR.matcher(original).replaceAll("");
        return LEGACY_SPACE.matcher(visible.trim().toLowerCase()).replaceAll(" ");
    }

    // ===============================================================
    // 缓存访问（模板化）
    // ===============================================================

    /** 通过预计算的缓存键查询。 */
    public String getByCacheKey(String cacheKey) {
        if (cacheKey == null || cacheKey.isEmpty()) return null;
        return cache.getByNormKey(cacheKey);
    }

    /** 用预计算的缓存键存储。 */
    public void putByCacheKey(String cacheKey, String translated) {
        if (cacheKey == null || translated == null) return;
        cache.putByNormKey(cacheKey, translated);
    }

    void removeIfUnchanged(String cacheKey, String observed) {
        cache.removeIfUnchanged(cacheKey, observed);
    }

    /** 删除指定缓存键的条目（用于清除损坏的缓存数据）。 */
    public void removeByCacheKey(String cacheKey) {
        if (cacheKey == null) return;
        cache.removeByNormKey(cacheKey);
    }

    // ===============================================================
    // 模板内词库替换（保留 &lt;sN&gt; 颜色结构）
    // ===============================================================

    private static final Pattern TEMPLATE_TAG = Pattern.compile("<s(\\d+)>(.*?)</s\\1>", Pattern.DOTALL);

    /**
     * 对带 &lt;sN&gt; 标签的模板文本应用词库替换，仅替换标签内的可见文本，
     * 保留所有标签和占位符结构，后续由当前样式协议还原。
     *
     * @param template 带样式标签的模板，如 {@code <s0>Defense: </s0><s1>{0}</s1><s2>(+30)</s2>}
     * @return 标签间内容经词库替换后的模板，如 {@code <s0>防御力: </s0><s1>{0}</s1><s2>(+30)</s2>}
     */
    public static String applyGlossaryToTemplate(String template) {
        return applyGlossaryToTemplate(template, "SN");
    }

    /** 重载：支持 TSP/HYBRID（[[ID||TEXT]]）和 SN（<sN>TEXT</sN>）两种格式。 */
    public static String applyGlossaryToTemplate(String template, String formatId) {
        return top.iencand.translex.client.translate.model.TermDictionary.get()
                .applyToTemplate(template, formatId);
    }

    /** 检查带标签的模板经词库替换后是否仍含英文（决定是否需要 AI 翻译）。 */
    public static boolean templateStillHasEnglish(String template) {
        return templateStillHasEnglish(template, "SN");
    }

    /** 重载：支持 TSP/HYBRID 和 SN 两种格式。 */
    public static boolean templateStillHasEnglish(String template, String formatId) {
        return top.iencand.translex.client.translate.model.TermDictionary.get()
                .hasEnglishRemaining(template, formatId);
    }

    // ===============================================================
    // 持久化
    // ===============================================================

    private void autoSave(long generation) {
        synchronized (lifecycleLock) {
            if (closed || !persistenceEnabled || !periodicEnabled || generation != scheduleGeneration) return;
            try {
                saveEnabledCache();
            } catch (RuntimeException exception) {
                // Scheduled executors suppress later executions after an uncaught exception.
                ConsoleBroadcaster.broadcast("ERROR", "Periodic cache save failed; retry remains scheduled: "
                        + exception.getMessage());
            }
        }
    }

    public void forceSave() {
        synchronized (lifecycleLock) {
            if (!closed && persistenceEnabled) saveEnabledCache();
        }
    }

    private boolean saveEnabledCache() {
        ensureInitialized();
        if (!cache.isInitialized()) return cacheFile == null;
        boolean shards = cache.savePendingChanges();
        boolean terms = saveInitializedDictionary();
        return shards && terms;
    }

    /** 持久化 TermDictionary 运行时词条（供 shutdown / 定时调用）。 */
    public void saveTermDictionary() {
        synchronized (lifecycleLock) {
            if (!closed && persistenceEnabled) saveInitializedDictionary();
        }
    }

    private boolean saveInitializedDictionary() {
        if (!dictionaryInitialized) return true;
        boolean saved = top.iencand.translex.client.translate.model.TermDictionary.get().save();
        if (!saved) ConsoleBroadcaster.broadcast("ERROR", "Learned terms could not be saved. Pending entries retained.");
        return saved;
    }

    public void shutdown() {
        synchronized (lifecycleLock) {
            if (closed) return;
            closed = true;
            cancelSaveTask();
            saveScheduler.shutdown();
            try {
                if (persistenceEnabled) {
                    boolean saved = saveEnabledCache();
                    ConsoleBroadcaster.broadcast(saved ? "INFO" : "ERROR", saved
                            ? "Cache saved before shutdown."
                            : "Cache save incomplete. Check the shard and dictionary errors above.");
                }
            } catch (RuntimeException exception) {
                ConsoleBroadcaster.broadcast("ERROR", "Shutdown cache save failed: " + exception.getMessage());
            } finally {
                cache.close();
            }
        }
        // Do not await a worker while holding the lock it needs to finish.
        try {
            if (!saveScheduler.awaitTermination(1, TimeUnit.SECONDS)) saveScheduler.shutdownNow();
        } catch (InterruptedException exception) {
            saveScheduler.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }
}
