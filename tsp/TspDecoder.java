package tsp;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Converts parsed TSP elements back into styled text segments.
 *
 * <p>Rules (from spec §6):
 * <ul>
 *   <li>{@link TspToken}: looks up the style by ID in the {@link TspRegistry};
 *       unknown IDs fall back to {@link Style#EMPTY} in compatibility mode.</li>
 *   <li>{@link TspText}: emitted as plain text (Style.EMPTY).</li>
 * </ul>
 *
 * <h3>v1.1 checksum 校验（Level 1/2/3 Recovery）</h3>
 * 传入 {@code idHashSet}（合法 (ID:HASH) 对）+ {@code hashToIds}（HASH->可能 ID 列表）时，
 * decoder 对带 checksum 的 token 做完整性校验：
 * <ul>
 *   <li>(ID, HASH) 在集合 -> <b>Level 0 正确</b>，用 ID 查颜色</li>
 *   <li>HASH 合法且唯一匹配（去重后只有一个 ID）-> <b>Level 2 确定性修复</b>：
 *       用唯一 ID 查颜色</li>
 *   <li>HASH 合法但对应多个不同 ID -> <b>Level 3 ambiguous 不猜</b>：
 *       Style.EMPTY，调用方整段回退（不猜内容归属）</li>
 *   <li>HASH 不合法 -> <b>Level 3 invalid</b>：Style.EMPTY，整段回退</li>
 *   <li>兼容入口的无 checksum 或无校验集 -> 按 ID 查，不校验</li>
 * </ul>
 * <p>{@link #decodeStrict} 还要求完整的原文 token 次数，检查 checksum 模式、
 * 未恢复的语法错误、缺失与多余 token。调用方必须同时检查 Level 3 和 duplicate 计数。</p>
 *
 * <p>原则：能确定就修，不能确定就回退。颜色错比没翻译严重，宁可少翻也不染错色。</p>
 */
public final class TspDecoder {

    private final TspRegistry registry;
    private final Set<String> idHashSet;              // 合法 (ID:HASH) 对，null = 不校验
    private final Map<String, List<Integer>> hashToIds;  // HASH -> 可能的 ID 列表（Level 2 修复用）
    private final Map<String, Integer> expectedPairCounts; // 每个 ID:HASH（无 checksum 时为 ID）的次数

    // 单次 decode 的统计（每次 decode 重置）
    private int repairedCount;    // Level 2: HASH 唯一匹配，自动修复 ID
    private int ambiguousCount;   // Level 3: HASH 多匹配，不猜（ambiguous）
    private int invalidCount;     // Level 3: HASH 不合法 / 丢失
    private int missingCount;     // Level 3: 输入 (ID,HASH) 对在输出中缺失（AI 丢 token）
    private int duplicateCount;   // AI 重复输出了超出原文次数的同一 token

    public TspDecoder(TspRegistry registry) {
        this(registry, null, null);
    }

    /** v1.1 校验版：传入 idHashSet + hashToIds 启用 Level 1/2/3。 */
    public TspDecoder(TspRegistry registry, Set<String> idHashSet, Map<String, List<Integer>> hashToIds) {
        this(registry, idHashSet, hashToIds, null);
    }

    /**
     * v1.1 + token cardinality 校验。
     *
     * <p>checksum 只能确认 token 的内容绑定关系，不能发现 AI 将同一个 token
     * 重复输出。这里保留原文中每个 {@code (ID,HASH)} 的次数，超出的重复 token
     * 降级为无样式文本；合法的重复原文 token 仍按原文次数保留。
     * 这样既不让 AI 额外扩散颜色，也不丢失 AI 已翻译出的文字。</p>
     */
    public TspDecoder(
            TspRegistry registry,
            Set<String> idHashSet,
            Map<String, List<Integer>> hashToIds,
            Map<String, Integer> expectedPairCounts) {
        this.registry = registry;
        this.idHashSet = idHashSet;
        this.hashToIds = hashToIds;
        this.expectedPairCounts = expectedPairCounts;
    }

    public List<StyledSegment> decode(TspParser.ParseResult parseResult) {
        return decodeInternal(parseResult, false);
    }

    /** Strict validation requires complete source counts, even when checksum is disabled. */
    public List<StyledSegment> decodeStrict(TspParser.ParseResult parseResult) {
        if (expectedPairCounts == null) {
            throw new IllegalStateException("Strict decoding requires the emitted source token counts");
        }
        return decodeInternal(parseResult, true);
    }

    private List<StyledSegment> decodeInternal(TspParser.ParseResult parseResult, boolean strict) {
        repairedCount = 0;
        ambiguousCount = 0;
        invalidCount = 0;
        missingCount = 0;
        duplicateCount = 0;
        if (strict) invalidCount = parseResult.unrecoverableCount();
        // Track which (ID, HASH) pairs from idHashSet are covered by output tokens.
        // Includes Level 2 repairs: if token arrives with wrong ID but HASH fixes it,
        // the corrected (ID, HASH) is also covered.
        Set<String> covered = idHashSet != null ? new java.util.HashSet<>() : null;
        Map<String, Integer> emittedPairCounts = expectedPairCounts != null ? new HashMap<>() : null;
        List<StyledSegment> segments = new ArrayList<>();
        for (TspElement element : parseResult.elements()) {
            switch (element) {
                case TspToken token -> {
                    int resolvedId = resolveId(token, strict);
                    if (resolvedId < 0) {
                        segments.add(StyledSegment.plain(token.text()));
                        continue;
                    }
                    String pair = idHashSet != null && token.checksum() != null
                            ? resolvedId + ":" + token.checksum().toLowerCase(Locale.ROOT)
                            : Integer.toString(resolvedId);
                    if (covered != null && token.checksum() != null) covered.add(pair);
                    if (isUnexpectedDuplicate(pair, emittedPairCounts, strict || token.checksum() != null)) {
                        duplicateCount++;
                        // 保留译文文本，只移除无法证明正确归属的额外样式。
                        segments.add(StyledSegment.plain(token.text()));
                        continue;
                    }
                    Style s = registry.getStyle(resolvedId);
                    segments.add(new StyledSegment(token.text(), s));
                }
                case TspText text -> segments.add(StyledSegment.plain(text.text()));
            }
        }
        // Post-decode: detect (ID, HASH) pairs from input that are missing in output.
        // Only compatibility mode skips output with zero checksum tokens (v1.0).
        if (strict || covered != null) {
            boolean anyChecksum = false;
            for (TspToken t : parseResult.tokens()) {
                if (t.checksum() != null) { anyChecksum = true; break; }
            }
            if (strict || anyChecksum) {
                if (expectedPairCounts != null) {
                    for (var expected : expectedPairCounts.entrySet()) {
                        missingCount += Math.max(0, expected.getValue()
                                - emittedPairCounts.getOrDefault(expected.getKey(), 0));
                    }
                } else {
                    for (String expected : idHashSet) {
                        if (!covered.contains(expected)) missingCount++;
                    }
                }
            }
        }
        return segments;
    }

    private boolean isUnexpectedDuplicate(String pair, Map<String, Integer> emittedPairCounts, boolean check) {
        if (emittedPairCounts == null || !check) return false;
        Integer expected = expectedPairCounts.get(pair);
        if (expected == null) return false;
        int emitted = emittedPairCounts.merge(pair, 1, Integer::sum);
        if (emitted <= expected) return false;
        emittedPairCounts.put(pair, expected);
        return true;
    }

    /** 便捷：parse + decode。 */
    public List<StyledSegment> decodeString(String tspString) {
        TspParser parser = new TspParser();
        return decode(parser.parse(tspString));
    }

    /**
     * 解析 token 的样式，含 v1.1 checksum 校验（Level 1/2/3）。
     * 原则：能确定就修，不能确定就回退（Style.EMPTY，调用方整段回退）。
     */
    private int resolveId(TspToken token, boolean strict) {
        if (strict && ((idHashSet != null && token.checksum() == null)
                || (idHashSet == null && (token.checksum() != null
                    || !expectedPairCounts.containsKey(Integer.toString(token.id())))))) {
            invalidCount++;
            return -1;
        }
        if (idHashSet != null && token.checksum() != null) {
            String checksum = token.checksum().toLowerCase(Locale.ROOT);
            String idHash = token.id() + ":" + checksum;
            if (idHashSet.contains(idHash)) {
                // Level 0: (ID, HASH) 匹配 -> 正确
                return token.id();
            } else if (hashToIds != null && hashToIds.containsKey(checksum)) {
                // HASH 合法，检查匹配数
                List<Integer> ids = hashToIds.get(checksum).stream().distinct().toList();
                if (ids.size() == 1) {
                    // Level 2: 唯一匹配 -> 确定性修复 ID（100% 确定，不猜）
                    repairedCount++;
                    return ids.get(0);
                } else {
                    // Level 3: 多匹配（同内容不同色）-> ambiguous，不猜
                    ambiguousCount++;
                    return -1;
                }
            } else {
                // Level 3: HASH 不合法（AI 乱编 / 丢失）-> invalid
                invalidCount++;
                return -1;
            }
        }
        // 无 checksum 或无校验集 -> 现有逻辑（按 ID 查，未知 ID -> EMPTY）
        return token.id();
    }

    /** Level 2 确定性修复次数（HASH 唯一匹配，改回正确 ID）。 */
    public int getRepairedCount() { return repairedCount; }

    /** Level 3 ambiguous 次数（HASH 多匹配，不猜）。 */
    public int getAmbiguousCount() { return ambiguousCount; }

    /** Level 3 invalid 次数（HASH 不合法）。 */
    public int getInvalidCount() { return invalidCount; }

    /** Level 3 missing 次数（输入 token 在输出中缺失，AI 丢 token）。 */
    public int getMissingCount() { return missingCount; }

    /** AI 超出原文次数重复输出的 token 数量；严格入口必须拒绝这种结果。 */
    public int getDuplicateCount() { return duplicateCount; }

    /** Level 3 总异常（ambiguous + invalid + missing）。重复 token 已在输出中清洗。 */
    public int getLevel3Count() {
        return ambiguousCount + invalidCount + missingCount;
    }
}
