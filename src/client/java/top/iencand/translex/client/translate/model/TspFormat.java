package top.iencand.translex.client.translate.model;

import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import top.iencand.translex.client.web.ConsoleBroadcaster;
import top.iencand.translex.client.web.WebDebugMode;
import tsp.*;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Minecraft compatibility adapter for the platform-neutral TSP/HYBRID codec.
 * Protocol validation stays in TspProtocolCodec; this adapter owns rendering,
 * current numeric values, display fallback, logging and RecoveryStats.
 * The wire format still carries color only, preserving existing behavior.
 */
public final class TspFormat implements TranslationFormat {
    private static final Logger LOGGER = LoggerFactory.getLogger("Translex/TspFormat");

    /** 编码策略：FULL（所有非默认色 token）/ HYBRID（只保护高风险内容）。 */
    private final TspEncoder.Policy policy;

    /** 是否启用 [[ID:HASH||TEXT]] 校验（开关：vs [[ID||TEXT]]）。由构造传入，不再直读 ModConfig。 */
    private final boolean withChecksum;
    private final TspProtocolCodec codec;

    /** 默认 Full TSP。Hybrid 用 TspFormat(TspEncoder.Policy.HYBRID)。 */
    public TspFormat() { this(TspEncoder.Policy.FULL, true); }

    public TspFormat(TspEncoder.Policy policy) { this(policy, true); }

    public TspFormat(TspEncoder.Policy policy, boolean withChecksum) {
        this.policy = policy;
        this.withChecksum = withChecksum;
        this.codec = new TspProtocolCodec(policy, withChecksum);
    }

    /** {@code [[ID||TEXT]]} 或 {@code [[ID:HASH||TEXT]]} token，用于 stripFormatTags（缓存键）。 */
    private static final Pattern TSP_TAG = Pattern.compile(
            "\\[\\[\\d+(?::[0-9a-fA-F]+)?\\|\\|(.*?)\\]\\]", Pattern.DOTALL);

    @Override
    public String id() {
        return policy == TspEncoder.Policy.HYBRID ? "HYBRID" : "TSP";
    }

    @Override
    public boolean usesTspSyntax() {
        return true;
    }

    @Override
    public Encoded encode(StyledText text) {
        TspProtocolCodec.Encoding encoded = codec.encode(text.protectedDocument());
        return new Encoded(encoded.template(), encoded.registryHash());
    }

    @Override
    public Component decode(String template, StyledText original, boolean isParagraph, String registryHash) {
        return decode(template, original, isParagraph, registryHash, null);
    }

    @Override
    public Component decode(String template, StyledText original, boolean isParagraph, String registryHash, RecoveryStats stats) {
        return decodeInternal(template, original, isParagraph, registryHash, stats, true);
    }

    @Override
    public Component decodeStrict(String template, StyledText original, boolean isParagraph,
                                  String registryHash, RecoveryStats stats) {
        return decodeInternal(template, original, isParagraph, registryHash, stats, false);
    }

    private Component decodeInternal(String template, StyledText original, boolean isParagraph,
                                     String registryHash, RecoveryStats stats,
                                     boolean allowSmartFallback) {
        debugLog("TSP decode start: format=" + id()
                + " checksum=" + withChecksum
                + " paragraph=" + isParagraph
                + " templateChars=" + (template == null ? 0 : template.length())
                + " originalChars=" + (original == null ? 0 : original.plainText().length())
                + " registryHash=" + preview(registryHash));
        TspDecodeResult recovery = codec.decode(template, original.protectedDocument(),
                registryHash, !allowSmartFallback);
        if (recovery.reasons().contains(TspDecodeResult.RejectionReason.REGISTRY_MISMATCH)) {
            LOGGER.warn("TSP cache registry mismatch: expected={} current={}",
                    registryHash, recovery.currentRegistryHash());
            ConsoleBroadcaster.broadcast("WARN",
                    "TSP cache registry mismatch: expected=" + registryHash
                            + " current=" + recovery.currentRegistryHash());
            return null;
        }

        TspDecodeResult.Counts counts = recovery.counts();
        List<StyledSegment> decoded = recovery.segments();
        tsp.Style defaultStyle = recovery.defaultStyle();
        boolean invalidPlaceholders = recovery.reasons().contains(TspDecodeResult.RejectionReason.NUMERIC_PLACEHOLDERS);
        boolean emptyResponse = recovery.reasons().contains(TspDecodeResult.RejectionReason.EMPTY_RESPONSE);
        boolean rejected = recovery.status() == TspDecodeResult.Status.REJECTED;
        debugLog("TSP recovery: parsedSegments=" + decoded.size()
                + " repaired=" + counts.repaired()
                + " ambiguous=" + counts.ambiguous()
                + " invalid=" + counts.invalid()
                + " missing=" + counts.missing()
                + " duplicate=" + counts.duplicate()
                + " invalidPlaceholders=" + invalidPlaceholders
                + " emptyResponse=" + emptyResponse
                + " level3=" + counts.level3());

        // v1.1 Metrics: 记 recovery 事件到 RecoveryStats
        if (stats != null) {
            stats.recordTspDecode(counts.repaired(), counts.ambiguous(),
                    counts.invalid(), counts.missing(),
                    rejected);
        }

        // Level 3 / cardinality error → smart fallback (strip tokens, show translation + original).
        // Missing token 也必须 fallback，否则 AI 丢掉一段原文时会静默生成残缺译文。
        if (rejected) {
            LOGGER.info("TSP fallback: ambiguous={} invalid={} missing={} duplicate={} invalidPlaceholders={} emptyResponse={}",
                    counts.ambiguous(), counts.invalid(),
                    counts.missing(), counts.duplicate(), invalidPlaceholders, emptyResponse);
            ConsoleBroadcaster.broadcast("WARN",
                    "TSP fallback: ambiguous=" + counts.ambiguous()
                            + " invalid=" + counts.invalid()
                            + " missing=" + counts.missing()
                            + " duplicate=" + counts.duplicate()
                            + " invalidPlaceholders=" + invalidPlaceholders
                            + " emptyResponse=" + emptyResponse);
            return allowSmartFallback
                    ? smartFallback(template, original, isParagraph, recovery.fallbackStyle())
                    : null;
        }
        if (counts.missing() > 0) {
            LOGGER.debug("TSP missing: {} token(s) dropped by AI", counts.missing());
            debugLog("TSP missing: " + counts.missing() + " token(s) dropped by AI");
        }
        if (counts.repaired() > 0) {
            LOGGER.info("TSP repaired: {} token(s) (Level 2)", counts.repaired());
            debugLog("TSP repaired: " + counts.repaired() + " token(s) (Level 2)");
        }

        // fillNumbers：{0} -> vals[0]（数字从 original 提取，跟 encode 一致）
        // Hybrid: plain 段（默认色裸文本）染上 defaultStyle，避免渲染成白色
        List<StyledSegment> filled = new ArrayList<>();
        for (StyledSegment seg : decoded) {
            tsp.Style style = seg.style();
            if (style.isEmpty() && defaultStyle != null && !defaultStyle.isEmpty()) {
                style = defaultStyle;  // Hybrid 裸文本段染默认色
            }
            filled.add(new StyledSegment(seg.text(), style));
        }

        Component result = original.renderTsp(filled, isParagraph);
        debugLog("TSP decode complete: outputChars=" + result.getString().length()
                + " outputPreview=" + preview(result.getString()));
        return result;
    }

    private static void debugLog(String message) {
        if (WebDebugMode.isEnabled()) {
            ConsoleBroadcaster.broadcast("DEBUG", message);
        }
    }

    private static String preview(String value) {
        if (value == null || value.isEmpty()) return "<empty>";
        String compact = value.replace('\n', ' ').replace('\r', ' ');
        return compact.length() <= 240 ? compact : compact.substring(0, 240) + "...";
    }

    @Override
    public String stripFormatTags(String template) {
        return TSP_TAG.matcher(template).replaceAll("$1");
    }

    /**
     * Strip ALL TSP tokens from the AI output, recovering human-readable text.
     * Uses the parser (with nested flatten recovery) so nested/malformed tokens
     * also get their text content extracted where possible.
     */
    private static String stripAllTspTokens(String template) {
        return TspProtocolCodec.stripAllTokens(template);
    }

    /**
     * Smart fallback: instead of fully reverting to original, keep the AI's
     * human-readable translation (strip [[...]] markers) with the body text color,
     * and append the original text in gray as reference.
     */
    private Component smartFallback(String template, StyledText original, boolean isParagraph,
                                     tsp.Style bodyTspStyle) {
        String translated = stripAllTspTokens(template);
        String originalText = original.plainText();

        MutableComponent result = Component.empty();

        if (!translated.isEmpty()) {
            Component body = isParagraph
                    ? original.renderTsp(List.of(new StyledSegment(translated, bodyTspStyle)), true)
                    : Component.literal(original.restoreNumbers(translated))
                            .setStyle(StyledText.toMcStyle(bodyTspStyle));
            result.append(body);
        }
        if (!originalText.isBlank()) {
            if (!translated.isEmpty()) result.append(Component.literal(" "));
            String annotation = "(原文: " + originalText + ")";
            if (isParagraph) annotation = StyledText.normalizeParagraph(annotation);
            result.append(Component.literal(annotation)
                    .withStyle(net.minecraft.ChatFormatting.GRAY));
        } else if (translated.isEmpty()) {
            // Nothing salvageable — render original as-is
            return original.component();
        }

        return result;
    }

}
