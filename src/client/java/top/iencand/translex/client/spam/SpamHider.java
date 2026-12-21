package top.iencand.translex.client.spam;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.TextColor;
import net.minecraft.ChatFormatting;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import top.iencand.translex.client.config.ModConfig;
import top.iencand.translex.client.translate.model.StyleCodec;
import top.iencand.translex.client.web.ConsoleBroadcaster;

import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import top.iencand.translex.client.translate.cache.AtomicCacheFile;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

/**
 * 聊天 Spam 过滤引擎。
 *
 * <p>源自 SkytilsMod {@code SpamHider.kt} 架构，适配 Fabric 1.21.1。
 * 拦截进入聊天栏的每条消息，依次检查所有用户定义的过滤规则，
 * 根据命中规则的状态决定消息的去向：
 *
 * <ul>
 *   <li>{@link SpamFilterData.FilterState#NORMAL} — 放行</li>
 *   <li>{@link SpamFilterData.FilterState#HIDDEN} — 丢弃</li>
 *   <li>{@link SpamFilterData.FilterState#SEPARATE} — 不进入聊天栏，转发至浮动 HUD（待实现）</li>
 * </ul>
 *
 * <h3>使用方式</h3>
 * <pre>{@code
 * SpamFilterData.FilterState result = SpamHider.getInstance().checkMessage(message);
 * if (result == SpamFilterData.FilterState.HIDDEN) {
 *     // 取消消息
 * }
 * }</pre>
 *
 * <h3>持久化</h3>
 * 过滤器存储在 {@code config/translex/spam_filters.json}，JSON 格式。
 */
public final class SpamHider {

    private static final Logger LOGGER = LoggerFactory.getLogger("TranslexSpam");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Type FILTER_LIST_TYPE = new TypeToken<List<SpamFilterData.Filter>>() {}.getType();

    private static final class Holder {
        private static final SpamHider INSTANCE = new SpamHider(FabricLoader.getInstance().getConfigDir()
                .resolve("translex").resolve("spam_filters.json"));
    }

    private record Settings(int version, boolean enabled, List<SpamFilterData.Filter> filters) { }
    private volatile Settings current = new Settings(1, true, List.of());
    private final Path file;
    private boolean preserveUnreadable;

    public static SpamHider getInstance() { return Holder.INSTANCE; }

    SpamHider(Path file) {
        this.file = file;
        loadFilters();
    }

    public SpamFilterData.FilterState checkMessage(Component message) {
        Settings state = current;
        List<SpamFilterData.Filter> filters = state.filters();
        if (!state.enabled() || message == null) {
            return SpamFilterData.FilterState.NORMAL;
        }

        // 无过滤器时快速返回（sentinel 不会被 check，因为 isInternalRedirect）
        if (filters.isEmpty()) {
            return SpamFilterData.FilterState.NORMAL;
        }

        final String plainText = message.getString().trim();

        // 跳过空消息
        if (plainText.isEmpty()) {
            return SpamFilterData.FilterState.NORMAL;
        }

        // 惰性计算：仅当存在 formatted=true 的 filter 时才做 § 码转换
        String formattedText = null;

        for (SpamFilterData.Filter filter : filters) {
            if (filter.state == SpamFilterData.FilterState.NORMAL) {
                continue;
            }

            final String input;
            if (filter.formatted) {
                if (formattedText == null) {
                    formattedText = toLegacyString(message);
                }
                input = formattedText;
            } else {
                input = plainText;
            }

            if (filter.matches(input)) {
                if (ModConfig.get().debug) {
                    String preview = plainText.length() > 60
                            ? plainText.substring(0, 57) + "..." : plainText;
                    ConsoleBroadcaster.broadcast("DEBUG",
                            "[Spam] \"" + preview + "\" → "
                            + filter.state + " (rule: " + filter.name + ")");
                }
                return filter.state;
            }
        }

        return SpamFilterData.FilterState.NORMAL;
    }

    // ================================================================
    // 过滤器 CRUD（供 Web API 使用）
    // ================================================================

    public List<SpamFilterData.Filter> getFilters() { return current.filters(); }
    public boolean isEnabled() { return current.enabled(); }

    public synchronized void addFilter(SpamFilterData.Filter filter) {
        var next = new ArrayList<>(getFilters());
        next.add(filter);
        replaceAll(next);
    }

    public synchronized void removeFilter(int index) {
        var next = new ArrayList<>(getFilters());
        if (index >= 0 && index < next.size()) {
            next.remove(index);
            replaceAll(next);
        }
    }

    public synchronized void replaceAll(List<SpamFilterData.Filter> rules) {
        save(isEnabled(), rules);
    }

    public synchronized void setEnabled(boolean enabled) { save(enabled, getFilters()); }

    public synchronized void saveFilters() { save(isEnabled(), getFilters()); }

    private void save(boolean enabled, List<SpamFilterData.Filter> rules) {
        try {
            update(enabled, rules);
        } catch (IOException | IllegalArgumentException invalid) {
            LOGGER.warn("Could not save chat filters ({})", invalid.getClass().getSimpleName());
        }
    }

    /** Validate, atomically persist, and only then publish to the client. */
    public synchronized void update(boolean enabled, List<SpamFilterData.Filter> rules) throws IOException {
        Settings next = new Settings(1, enabled, prepare(rules, false));
        AtomicCacheFile.write(file, GSON.toJson(next), preserveUnreadable);
        preserveUnreadable = false;
        current = next;
    }

    public synchronized void loadFilters() {
        if (Files.notExists(file)) return;
        try {
            var data = com.google.gson.JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8));
            boolean legacy = data.isJsonArray();
            Settings settings = legacy ? new Settings(1, true, GSON.fromJson(data, FILTER_LIST_TYPE))
                    : GSON.fromJson(data, Settings.class);
            if (settings == null || settings.version() != 1) throw new IllegalArgumentException("Invalid filter data");
            current = new Settings(1, settings.enabled(), prepare(settings.filters(), true));
            preserveUnreadable = false;
        } catch (IOException | RuntimeException invalid) {
            preserveUnreadable = true;
            LOGGER.warn("Could not load chat filters. Retaining previous settings.");
        }
    }

    private static List<SpamFilterData.Filter> prepare(List<SpamFilterData.Filter> rules, boolean loading) {
        if (rules == null) throw new IllegalArgumentException("Missing filters");
        List<SpamFilterData.Filter> next = new ArrayList<>();
        for (var source : rules) {
            if (source == null || source.type == null || source.state == null) {
                throw new IllegalArgumentException("Invalid filter");
            }
            var filter = new SpamFilterData.Filter(source.name, source.state,
                    source.patternString, source.type, source.formatted);
            if (filter.patternString == null || filter.patternString.isBlank()) {
                if (!loading) throw new IllegalArgumentException("Empty filter");
                continue;
            }
            try {
                filter.recompile();
                next.add(filter);
            } catch (java.util.regex.PatternSyntaxException invalidPattern) {
                if (!loading) throw new IllegalArgumentException("Invalid filter expression");
                LOGGER.warn("Ignoring an invalid filter expression.");
            }
        }
        return List.copyOf(next);
    }

    // ================================================================
    // Component → § 格式码字符串转换
    // ================================================================

    /**
     * 将 Minecraft {@link Component} 组件树转换为含 § 颜色码的字符串。
     *
     * <p>遍历 Component 树的每个带样式的片段，在每个片段前插入对应的 § 格式码。
     * 结果可直接用于 {@link SpamFilterData.FilterType#STARTSWITH startsWith}、
     * {@link SpamFilterData.FilterType#CONTAINS contains} 等匹配方式。
     *
     * <p>示例输出：{@code "§r§cThere are no enemies nearby!§r"}
     *
     * @param text Minecraft Component 组件
     * @return 带 § 格式码的传统样式字符串
     */
    public static String toLegacyString(Component text) {
        if (text == null) return "";

        StringBuilder sb = new StringBuilder();
        text.visit((style, string) -> {
            appendStyleCodes(sb, style);
            sb.append(string);
            return Optional.empty();
        }, Style.EMPTY);

        return sb.toString();
    }

    /**
     * 将 Style 中的颜色和格式标志写入 § 码。
     */
    private static void appendStyleCodes(StringBuilder sb, Style style) {
        TextColor color = style.getColor();
        if (color != null) {
            // 判断是否为 16 种标准颜色之一（ChatFormatting.BLACK ~ ChatFormatting.WHITE）
            ChatFormatting fmt = StyleCodec.legacyColorFormat(color);
            if (fmt != null) {
                sb.append(fmt);
            } else {
                // RGB 颜色 → §x§R§R§G§G§B§B
                int rgb = color.getValue();
                sb.append("§x");
                String hex = String.format("%06X", rgb);
                for (char c : hex.toCharArray()) {
                    sb.append('§').append(c);
                }
            }
        }
        if (style.isBold())          sb.append("§l");
        if (style.isItalic())        sb.append("§o");
        if (style.isUnderlined())    sb.append("§n");
        if (style.isStrikethrough()) sb.append("§m");
        if (style.isObfuscated())    sb.append("§k");
    }

}
