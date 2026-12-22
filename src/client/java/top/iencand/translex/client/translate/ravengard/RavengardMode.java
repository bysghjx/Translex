package top.iencand.translex.client.translate.ravengard;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import top.iencand.translex.client.config.ModConfig;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Pure recognition and configuration gate for Ravengard-specific sources.
 *
 * <p>The mode is opt-in. Only a matching BossBar may enable automatic detection;
 * NPC dialogue recognition is intentionally kept separate and never changes
 * the global mode state.</p>
 */
public final class RavengardMode {

    private static final AtomicBoolean AUTO_DETECTED = new AtomicBoolean();
    private static final Pattern NPC_DIALOGUE = Pattern.compile(
            "^\\[\\s*\\d+\\s*/\\s*\\d+\\s*]\\s+[^:\\n]{1,64}:\\s+\\S.*$");
    private static final Pattern INTERNAL_TRACE = Pattern.compile(
            "(?i)(\\[\\[|\\]\\]|\\bHYBRID\\b|\\bTSP\\b|\\\"format\\\"|registryHash|"
                    + "TL_[A-Z_]+|^\\s*\\{)");
    private RavengardMode() {
    }

    /** Returns the opt-in runtime setting. */
    public static boolean isEnabled() {
        return ModConfig.get().ravengardMode || AUTO_DETECTED.get();
    }

    /**
     * Observes a BossBar title and enables the mode for the current client
     * session when it identifies Ravengard.
     */
    public static boolean observeBossBar(String text) {
        if (!RavengardTextGate.matchesBossBar(text)) {
            return false;
        }
        AUTO_DETECTED.set(true);
        return true;
    }

    /** Clears the session-only automatic detection state. */
    public static void clearAutoDetection() {
        AUTO_DETECTED.set(false);
    }

    /** Pure NPC dialogue shape check used by model tests and the event gate. */
    public static boolean matchesNpcDialogue(String text) {
        if (text == null || text.isBlank()) {
            return false;
        }
        String normalized = RavengardTextGate.stripFormatting(text).trim();
        if (normalized.length() > 512 || INTERNAL_TRACE.matcher(normalized).find()) {
            return false;
        }
        return NPC_DIALOGUE.matcher(normalized).matches();
    }

    /**
     * Identifies the compact Ravengard item tooltip family shown by the mod.
     * This intentionally checks visible labels instead of item ids because
     * third-party servers may use different ids for the same item family.
     */
    public static boolean matchesTooltip(List<Component> lines) {
        if (lines == null || lines.size() < 2) {
            return false;
        }
        List<String> visibleLines = new ArrayList<>(lines.size());
        for (Component line : lines) {
            visibleLines.add(line == null ? "" : line.getString());
        }
        return RavengardTextGate.matchesTooltipText(visibleLines);
    }

    /**
     * Keeps the dedicated tooltip's neutral body color separate from NPC/chat
     * rendering. Dialogue never calls this helper.
     */
    public static Component applyDefaultTextColor(Component component) {
        if (component == null) {
            return null;
        }
        MutableComponent result = Component.empty();
        component.visit((style, text) -> {
            if (!text.isEmpty()) {
                Style effective = style.getColor() == null
                        ? style.withColor(ChatFormatting.GRAY)
                        : style;
                result.append(Component.literal(text).setStyle(effective));
            }
            return Optional.empty();
        }, Style.EMPTY);
        return result;
    }

}
