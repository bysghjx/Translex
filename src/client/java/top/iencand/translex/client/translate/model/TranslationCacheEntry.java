package top.iencand.translex.client.translate.model;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;

/**
 * 翻译缓存统一 entry：{@code format + template + registryHash + tspChecksum}。
 *
 * <p>两套协议完全隔离，通过 {@code format} 字段区分：
 * <pre>
 *   新格式：{"format":"TSP","template":"[[0||译]]","registryHash":"a83f92...","tspChecksum":true}
 *   新格式：{"format":"SN","template":"<s0>译</s0>"}
 *   旧 sN：  {"v":"<s0>译</s0>","s":{snapshots}}   ← 向后兼容，parse 当 SN
 *   纯文本： "<s0>译</s0>"                         ← 更早版本，parse 当 SN
 * </pre>
 *
 * <p>统计命中率可按 format 分开看（sN vs TSP）。切换协议时旧 format 的 entry
 * 仍能命中（按各自 format 解码），不串色。</p>
 */
public record TranslationCacheEntry(
        String format,
        String template,
        String registryHash,
        Boolean tspChecksum,
        String sourceTemplate,
        Boolean dynamicNumbers
) {

    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();

    public TranslationCacheEntry {
        if (format == null || format.isEmpty()) format = "SN";
    }

    public TranslationCacheEntry(String format, String template, String registryHash, Boolean tspChecksum,
                                 String sourceTemplate) {
        this(format, template, registryHash, tspChecksum, sourceTemplate, null);
    }

    public TranslationCacheEntry(String format, String template, String registryHash, Boolean tspChecksum) {
        this(format, template, registryHash, tspChecksum, null);
    }

    public static final String PREVIEW_PREFIX = "§e[DEBUG]§r ";

    public static boolean isPreview(String text) {
        return text != null && text.startsWith(PREVIEW_PREFIX);
    }

    /** Display presets lack the structured key, so retain the original token layout here. */
    public String forDisplay(String originalTemplate) {
        return new TranslationCacheEntry(format, template, registryHash, tspChecksum, originalTemplate).toJson();
    }

    /** 兼容旧调用方：未提供快照时由读取方按当前配置回退。 */
    public TranslationCacheEntry(String format, String template, String registryHash) {
        this(format, template, registryHash, null);
    }

    /** 序列化为缓存 JSON。 */
    public String toJson() {
        JsonObject o = new JsonObject();
        o.addProperty("format", format);
        o.addProperty("template", template);
        if (sourceTemplate != null) o.addProperty("sourceTemplate", sourceTemplate);
        if (Boolean.TRUE.equals(dynamicNumbers)) o.addProperty("dynamicNumbers", true);
        if (registryHash != null && !registryHash.isEmpty()) {
            o.addProperty("registryHash", registryHash);
        }
        // SN 不依赖该字段；旧缓存缺字段时由读取方回退当前配置。
        if (TranslationFormatRegistry.usesTspSyntax(format) && tspChecksum != null) {
            o.addProperty("tspChecksum", tspChecksum);
        }
        return GSON.toJson(o);
    }

    /**
     * 返回缓存快照中的 checksum 设置；旧缓存没有快照时回退到当前配置。
     */
    public boolean tspChecksumOr(boolean fallback) {
        return tspChecksum != null ? tspChecksum : fallback;
    }

    /**
     * 解析缓存 JSON，兼容三种格式：
     * <ol>
     *   <li>新格式 {@code {"format":"TSP","template":...,"registryHash":...}}</li>
     *   <li>旧 sN {@code {"v":"<sN>","s":{snapshots}}} -> SN，template=v，无 registryHash</li>
     *   <li>纯文本（早期版本）-> SN，template=原文</li>
     * </ol>
     *
     * @return TranslationCacheEntry，或 null（输入空/解析失败）
     */
    public static TranslationCacheEntry parse(String json) {
        if (json == null || json.isBlank()) return null;
        String trimmed = json.trim();
        // 纯文本（非 JSON）
        if (!trimmed.startsWith("{")) {
            return new TranslationCacheEntry("SN", json, null);
        }
        try {
            JsonObject o = GSON.fromJson(trimmed, JsonObject.class);
            if (o == null) return null;
            if (o.has("format")) {
                if (!o.get("format").isJsonPrimitive()
                        || !o.has("template")
                        || !o.get("template").isJsonPrimitive()
                        || !o.get("template").getAsJsonPrimitive().isString()) {
                    return null;
                }
                String fmt = o.get("format").getAsString();
                String tmpl = o.get("template").getAsString();
                String regHash = o.has("registryHash")
                        && o.get("registryHash").isJsonPrimitive()
                        ? o.get("registryHash").getAsString() : null;
                Boolean checksum = o.has("tspChecksum") && !o.get("tspChecksum").isJsonNull()
                        && o.get("tspChecksum").isJsonPrimitive()
                        ? o.get("tspChecksum").getAsBoolean()
                        : null;
                if (isPreview(tmpl)) return null;
                String original = o.has("sourceTemplate") ? o.get("sourceTemplate").getAsString() : null;
                Boolean dynamic = o.has("dynamicNumbers") && o.get("dynamicNumbers").getAsBoolean() ? Boolean.TRUE : null;
                return new TranslationCacheEntry(fmt, tmpl, regHash, checksum, original, dynamic);
            }
            // 旧 sN 格式：{"v":"<sN>","s":{snapshots}}
            if (o.has("v") && o.get("v").isJsonPrimitive()) {
                return new TranslationCacheEntry("SN", o.get("v").getAsString(), null);
            }
        } catch (Exception ignored) {}
        // JSON 是缓存协议边界，不是可直接显示的 SN 文本。
        // 未知/损坏 JSON 必须作为 cache miss 处理，避免内部对象泄漏到聊天。
        return null;
    }

    /**
     * 判断字符串是否是内部缓存载荷，而不是可以直接显示给玩家的译文。
     *
     * <p>永久预置库和行级缓存都保存序列化后的 entry；它们必须先经过
     * {@link #parse(String)} + decode，不能直接送入聊天正文。</p>
     */
    public static boolean isInternalCachePayload(String value) {
        if (value == null || value.isBlank() || !value.trim().startsWith("{")) {
            return false;
        }
        String trimmed = value.trim();
        try {
            JsonObject object = GSON.fromJson(trimmed, JsonObject.class);
            if (object == null) return false;
            return object.has("format")
                    || (object.has("schemaVersion") && object.has("key") && object.has("translation"))
                    || object.has("template")
                    || object.has("registryHash")
                    || object.has("tspChecksum")
                    || object.has("v");
        } catch (Exception ignored) {
            // A malformed object with a cache marker is still not safe to display.
            return trimmed.contains("\"format\"")
                    || (trimmed.contains("\"schemaVersion\"") && trimmed.contains("\"translation\""))
                    || trimmed.contains("\"template\"")
                    || trimmed.contains("\"registryHash\"")
                    || trimmed.contains("\"tspChecksum\"")
                    || trimmed.contains("\"v\"");
        }
    }

    /**
     * 返回可直接展示的缓存行；内部缓存 JSON 返回 {@code null}。
     */
    public static String displayTextOrNull(String value) {
        return isInternalCachePayload(value) ? null : value;
    }
}
