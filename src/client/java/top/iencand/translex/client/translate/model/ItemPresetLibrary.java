package top.iencand.translex.client.translate.model;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParser;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.network.chat.Component;
import net.minecraft.ChatFormatting;
import top.iencand.translex.client.translate.cache.TooltipTranslationContext;
import top.iencand.translex.client.translate.cache.AtomicCacheFile;
import top.iencand.translex.client.translate.TranslationPrompts;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * 永久预设库，将 SkyBlock 物品 ID 映射到完整的翻译后说明文本。
 * 用于 "permanent" 输出模式和工具提示替换 Mixin。
 *
 * <p>在内存中存储 {@code Map<String, List<String>>}，并将数据序列化到
 * {@code item_cache.json} 文件中。</p>
 */
public class ItemPresetLibrary {
    private static final Logger LOGGER = LoggerFactory.getLogger("ItemPresetLibrary");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    // -------- 存储结构：itemId → 说明行列表（字符串形式用于 JSON 序列化） --------
    private final ConcurrentHashMap<String, List<String>> items = new ConcurrentHashMap<>();
    private final ExecutorService saveExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "PresetSaver");
        t.setDaemon(true);
        return t;
    });
    private File file;
    private boolean preserveUnreadable;
    private boolean queued;
    private long revision;
    private long savedRevision;

    // Reserved keys cannot be Minecraft IDs. Store reset cutoffs with the same atomic
    // snapshot as presets, without changing the legacy Map<String, List<String>> shape.
    private static final String RESET_PREFIX = "#translex-reset-v1:";
    private final Map<String, Long> resets = new HashMap<>();
    private long lastReset;

    // -------- Mixin 使用的单例 --------
    private static volatile ItemPresetLibrary INSTANCE;

    public static ItemPresetLibrary getInstance() {
        return INSTANCE;
    }

    // ===============================================================
    // 加载 / 保存
    // ===============================================================

    public synchronized void load() {
        INSTANCE = this;
        if (file == null) file = getPresetFile();
        if (!file.exists()) return;

        try (Reader reader = new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8)) {
            var loaded = JsonParser.parseReader(reader).getAsJsonObject();
            for (var entry : loaded.entrySet()) {
                String key = entry.getKey();
                try {
                    List<String> lines = new ArrayList<>();
                    for (var element : entry.getValue().getAsJsonArray()) {
                        if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString()) {
                            throw new IllegalArgumentException("Expected a string");
                        }
                        lines.add(element.getAsString());
                    }
                    if (key.startsWith(RESET_PREFIX)) {
                        if (lines.size() != 1) throw new IllegalArgumentException("Invalid reset value");
                        long value = Long.parseLong(lines.getFirst());
                        if (value <= 0 || value == Long.MAX_VALUE) throw new IllegalArgumentException("Invalid time");
                        resets.put(key.substring(RESET_PREFIX.length()), value);
                        lastReset = Math.max(lastReset, value);
                    } else if (!lines.isEmpty()) {
                        items.put(key, List.copyOf(lines));
                    }
                } catch (RuntimeException invalidRow) {
                    // Keep readable rows usable and preserve the entire original before the next save.
                    preserveUnreadable = true;
                }
            }
            if (preserveUnreadable) LOGGER.warn("Invalid preset rows skipped. The source will be backed up on save.");
            LOGGER.info("Loaded {} item presets from {}", items.size(), file.getAbsolutePath());
        } catch (Exception e) {
            preserveUnreadable = true;
            LOGGER.error("Error loading item presets, preserving the original before replacement: {}", e.getMessage());
        }
    }

    private synchronized void saveAsync() {
        revision++;
        if (!queued && !saveExecutor.isShutdown()) {
            queued = true;
            saveExecutor.execute(this::save);
        }
    }

    private void save() {
        while (true) {
            Map<String, List<String>> snapshot;
            long saving;
            synchronized (this) {
                if (file == null) file = getPresetFile();
                saving = revision;
                snapshot = new HashMap<>(items);
                resets.forEach((key, time) -> snapshot.put(RESET_PREFIX + key, List.of(time.toString())));
            }
            try {
                AtomicCacheFile.write(file.toPath(), GSON.toJson(snapshot), preserveUnreadable);
                preserveUnreadable = false;
                savedRevision = saving;
            } catch (IOException | RuntimeException e) {
                LOGGER.error("Error saving item presets: {}", e.getMessage());
            }
            synchronized (this) {
                if (saving == revision) {
                    queued = false;
                    return;
                }
            }
        }
    }

    public void shutdown() {
        synchronized (this) {
            if (saveExecutor.isShutdown()) return;
            if (!queued && savedRevision != revision) saveExecutor.execute(this::save);
            saveExecutor.shutdown();
        }
        try {
            if (!saveExecutor.awaitTermination(2, TimeUnit.SECONDS)) {
                saveExecutor.shutdownNow();
            }
        } catch (InterruptedException interrupted) {
            saveExecutor.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }

    private static File getPresetFile() {
        File configDir = FabricLoader.getInstance().getConfigDir().toFile();
        File modDir = new File(configDir, "translex");
        modDir.mkdirs();
        return new File(modDir, "item_cache.json");
    }

    // ===============================================================
    // 访问接口 — 供 Mixin 使用
    // ===============================================================

    /**
     * 返回完整的翻译后工具提示，以 {@code List<String>} 形式（每行纯文本）。
     * 由工具提示替换 Mixin 调用，样式从原始行中获取。
     *
     * @param key 组合键 {@code itemId#v2:titleHash:loreHash}（由 TooltipKeyUtil 生成）
     */
    public List<String> getTooltip(String key) {
        if (key == null || key.isEmpty()) return null;
        return items.get(key);
    }

    /** Generated presets are context-specific; legacy/manual presets remain explicit global overrides. */
    public List<String> getTooltip(String key, TooltipTranslationContext context) {
        if (key == null || key.isEmpty()) return null;
        List<String> scoped = items.get(context.qualify(key));
        return scoped != null || !TranslationPrompts.usesChineseTerms(context.language()) ? scoped : getTooltip(key);
    }

    public void putTooltip(String key, List<String> lines, TooltipTranslationContext context) {
        if (key == null || key.isEmpty() || lines == null) return;
        putTooltip(context.qualify(key), List.copyOf(lines));
    }

    /**
     * 为指定组合键存储完整的翻译后工具提示。
     * 由 ItemTranslationPipeline 在 permanent 模式下成功翻译后调用。
     *
     * @param key 组合键 {@code itemId#v2:titleHash:loreHash}（由 TooltipKeyUtil 生成）
     */
    public synchronized void putTooltip(String key, List<String> lines) {
        if (key == null || key.isEmpty() || lines == null) return;
        items.put(key, List.copyOf(lines));
        saveAsync();
    }

    public synchronized long resetAt(String itemId) {
        return Math.max(resets.getOrDefault("", 0L), resets.getOrDefault(itemId, 0L));
    }

    /** Serialize the last reset check and publication with reset/remove, including asynchronous callbacks. */
    public synchronized boolean publishIfCurrent(String itemId, long expectedReset, Runnable publish) {
        if (resetAt(itemId) != expectedReset) return false;
        publish.run();
        return true;
    }

    private void markReset(String itemId) {
        lastReset = Math.max(System.currentTimeMillis(), lastReset + 1);
        resets.put(itemId, lastReset);
    }

    /**
     * 移除某物品 ID 下的所有 lore 变体（组合键以 {@code itemId#} 开头）。
     * 供 {@code /translex reset <itemId>} 使用。
     *
     * @return 被移除的条目数
     */
    public synchronized int removeByItemId(String itemId) {
        if (itemId == null || itemId.isEmpty()) return 0;
        String prefix = itemId + "#";
        int before = items.size();
        items.keySet().removeIf(k -> k.equals(itemId) || k.startsWith(prefix));
        int removed = before - items.size();
        markReset(itemId);
        saveAsync();
        return removed;
    }

    // ===============================================================
    // 旧版兼容 — 由 ChatRenderer / 命令路径使用
    // ===============================================================

    /** 获取预设库中的条目（合并后的字符串，用于聊天渲染） */
    public ItemPreset get(String itemId) {
        if (itemId == null || itemId.isEmpty()) return null;
        List<String> lines = items.get(itemId);
        if (lines == null || lines.isEmpty()) return null;
        return new ItemPreset(lines.get(0), lines);
    }

    /** 获取预设库中的说明文本，以灰色格式化的 List&lt;Component&gt; 返回（用于聊天渲染） */
    public List<Component> getAsText(String itemId) {
        List<String> lines = getTooltip(itemId);
        if (lines == null) return null;
        List<Component> result = new ArrayList<>(lines.size());
        for (String line : lines) {
            result.add(Component.literal(line).withStyle(ChatFormatting.GRAY));
        }
        return result;
    }

    /** 存储单字符串格式的预设（向后兼容） */
    public void put(String itemId, String nameZh, String loreZh) {
        if (itemId == null || itemId.isEmpty()) return;
        List<String> lines = (loreZh != null)
                ? Arrays.asList(loreZh.split("\n"))
                : List.of();
        putTooltip(itemId, lines);
    }

    /** 存储多行说明文本的预设 */
    public void putLines(String itemId, String nameZh, List<String> loreLines) {
        if (itemId == null || itemId.isEmpty()) return;
        putTooltip(itemId, loreLines);
    }

    /** 按 ID 移除单个物品预设 */
    public synchronized void remove(String itemId) {
        if (itemId == null) return;
        items.remove(itemId);
        saveAsync();
    }

    /** 清空所有预设 */
    public synchronized void clear() {
        items.clear();
        resets.clear();
        markReset("");
        saveAsync();
    }

    // ===============================================================
    // 物品预设内部类
    // ===============================================================

    public static class ItemPreset {
        public String name;
        public List<String> loreLines;

        public ItemPreset(String name, List<String> loreLines) {
            this.name = name;
            this.loreLines = loreLines;
        }

        public String getLore() {
            return loreLines != null ? String.join("\n", loreLines) : "";
        }
    }
}
