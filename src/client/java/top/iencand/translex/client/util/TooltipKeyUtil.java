package top.iencand.translex.client.util;

import net.minecraft.world.item.ItemStack;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import top.iencand.translex.client.translate.ravengard.RavengardTooltipKey;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;

/**
 * 物品工具提示缓存键的唯一生成来源。
 *
 * <p>组合键格式：{@code itemId#v2:titleHash:loreHash}
 * <ul>
 *   <li>{@code itemId} —— SkyBlock 内部 ID（{@code ExtraAttributes.id}），无则回退原版注册 ID</li>
 *   <li>{@code loreHash} —— 对 lore 文本规范化后取 SHA-256 前 16 个十六进制字符</li>
 * </ul>
 *
 * <p>设计要点：物品翻译的「存入」（按 P 键时）与「查找」（Mixin 替换前）
 * 必须经由本类的同一套规范化逻辑，否则哈希不一致会导致缓存永远 miss。
 * temporary / permanent 两种模式、两个 tooltip Mixin、ClientStateManager
 * 全部调用本类，保证键算法一致。
 *
 * <p>服务器菜单可能用相同的物品和说明表示含义相反的操作，名称必须参与整件物品的识别。
 */
public final class TooltipKeyUtil {

    private TooltipKeyUtil() {}

    /** 颜色码正则，与 TranslationCache / TranslationCacheManager 保持一致。 */
    private static final java.util.regex.Pattern COLOR_CODE = java.util.regex.Pattern.compile("§[0-9a-fk-or]");
    private static final java.util.regex.Pattern WHITESPACE = java.util.regex.Pattern.compile("\\s+");

    /**
     * 返回物品的稳定标识：SkyBlock ID 优先，否则回退原版注册 ID。
     * 统一 temporary 与 permanent 两种模式的 itemId 兜底逻辑。
     *
     * @return 物品 ID，stack 为空时返回 null
     */
    public static String itemId(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return null;
        String sbId = ItemIdExtractor.extractSkyBlockItemId(stack);
        if (sbId != null && !sbId.isEmpty()) return sbId;
        return BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
    }

    /**
     * 生成包含原始名称和说明的缓存键，保留按物品 ID 重置的前缀。
     *
     * @param stack         物品
     * @param tooltipLines  当前完整 tooltip 行（含第 0 行物品名）
     * @return 组合键，stack 为空时返回 null
     */
    public static String buildKey(ItemStack stack, List<Component> tooltipLines) {
        String id = itemId(stack);
        if (id == null) return null;
        return displayKey(id, tooltipLines);
    }

    public static String displayKey(String id, List<Component> lines) {
        if (id == null || id.isBlank() || lines == null || lines.isEmpty() || lines.getFirst() == null) return null;
        String title = COLOR_CODE.matcher(lines.getFirst().getString()).replaceAll("");
        return id + "#v2:" + sha256Hex16(title) + ":" + loreHash(lines);
    }

    /** Only for reading description lines from older local and cloud packages. */
    public static String legacyKey(String key) {
        int marker = key == null ? -1 : key.lastIndexOf("#v2:");
        return marker <= 0 ? null : key.substring(0, marker + 1) + key.substring(key.lastIndexOf(':') + 1);
    }

    /**
     * Ravengard tooltip key: same as {@link #buildKey}, but numeric runs in
     * lore are replaced with positional markers. This lets "Damage: +250"
     * and "Damage: +375" share the translated template while preserving the
     * current value during decode.
     */
    public static String buildDynamicKey(ItemStack stack, List<Component> tooltipLines) {
        String id = itemId(stack);
        if (id == null) return null;
        return id + "#" + dynamicLoreHash(tooltipLines);
    }

    public static String dynamicLoreHash(List<Component> tooltipLines) {
        java.util.ArrayList<String> lines = new java.util.ArrayList<>();
        if (tooltipLines != null) {
            for (Component line : tooltipLines) {
                lines.add(line == null ? "" : line.getString());
            }
        }
        return RavengardTooltipKey.tooltipHash(lines);
    }

    /**
     * Returns the normalized Ravengard line template used by persistent
     * dynamic-tooltip keys. Kept here as a compatibility adapter for callers
     * that already operate on Minecraft Components.
     */
    public static String dynamicLineTemplate(Component line) {
        return RavengardTooltipKey.normalizeLine(
                line == null ? "" : line.getString());
    }

    /**
     * 对 lore 文本规范化后计算哈希。
     *
     * <p>规范化：去色码 → 每行 trim + 压缩空白 → <b>跳过第 0 行（物品名）</b>
     * → 用 {@code \n} 连接。名称有独立的指纹。说明沿用旧算法以读取旧包。
     *
     * @param tooltipLines 完整 tooltip 行（含第 0 行物品名）；null/单行时哈希空串
     * @return SHA-256 的前 16 个十六进制字符
     */
    public static String loreHash(List<Component> tooltipLines) {
        StringBuilder sb = new StringBuilder();
        if (tooltipLines != null) {
            for (int i = 1; i < tooltipLines.size(); i++) { // 跳过第 0 行（物品名）
                Component line = tooltipLines.get(i);
                if (line == null) continue;
                String visible = COLOR_CODE.matcher(line.getString()).replaceAll("").trim();
                String norm = WHITESPACE.matcher(visible).replaceAll(" ");
                if (i > 1) sb.append('\n');
                sb.append(norm);
            }
        }
        return sha256Hex16(sb.toString());
    }

    /** 计算 SHA-256 并返回前 16 个十六进制字符（64 bit，碰撞概率可忽略）。 */
    private static String sha256Hex16(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(input.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(16);
            for (int i = 0; i < 8; i++) { // 8 字节 = 16 hex 字符
                hex.append(Character.forDigit((digest[i] >> 4) & 0xF, 16));
                hex.append(Character.forDigit(digest[i] & 0xF, 16));
            }
            return hex.toString();
        } catch (Exception e) {
            // SHA-256 在标准 JDK 必定存在；万一不可用则退回 hashCode 兜底
            return Integer.toHexString(input.hashCode());
        }
    }
}
