package top.iencand.translex.client.translate.chat;

import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.util.StringDecomposer;
import top.iencand.translex.client.config.LocalSecretStore;
import top.iencand.translex.client.config.ModConfig;
import top.iencand.translex.client.translate.ravengard.RavengardMode;
import top.iencand.translex.client.translate.ravengard.RavengardTextGate;
import top.iencand.translex.client.util.ComponentUtil;
import top.iencand.translex.client.web.WebDebugMode;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Only an explicit tag or an active Ravengard page can consume the manual translation button. */
public record NpcDialogue(Component prefix, Component speech, boolean ravengard) {
    private static final Pattern TAGGED = Pattern.compile(
            "(?i)^\\h*(?:\\[NPC]|【NPC】)\\h*([^:：\\[\\]\\r\\n]{1,64})[:：]\\h*(\\S.*)$");
    private static final Pattern COLOR = Pattern.compile("(?i)§[0-9a-fk-or]");

    public static boolean automatic(String text) {
        if (text == null || text.isBlank() || text.length() > 1024) return false;
        ModConfig cfg = ModConfig.get();
        if (!LocalSecretStore.isConfigured(cfg.apiKey) && !WebDebugMode.isEnabled()) return false;
        if (ModConfig.npcTranslationActive() && tagged(text) != null) return true;
        return RavengardMode.isEnabled() && RavengardTextGate.matchesNpcDialogue(text);
    }

    private static Matcher tagged(String text) {
        if (text.indexOf('[') < 0 && text.indexOf('【') < 0) return null;
        String visible = text.indexOf('§') < 0 ? text : COLOR.matcher(text).replaceAll("");
        if (visible.length() > 512 || visible.contains("[[") || visible.contains("]]")) return null;
        Matcher match = TAGGED.matcher(visible);
        if (!match.matches() || match.group(1).isBlank() || match.group(2).startsWith("/")
                || match.group(2).codePoints().noneMatch(Character::isLetter)) return null;
        return match;
    }

    public static NpcDialogue parse(Component message) {
        String text = message.getString();
        if (!automatic(text)) return null;
        Matcher match = tagged(text);
        if (match == null) return new NpcDialogue(Component.empty(), message, true);
        int start = match.start(2);
        // Component styles can change in the middle of the tag, the name or a numeric run.
        // Only copy visual styles. Clicks and hovers remain on the server's original message.
        Component prefix = part(message, start, true);
        Component speech = part(message, start, false);
        if (!speech.getString().equals(match.group(2))) return null;
        return new NpcDialogue(prefix, speech, false);
    }

    private static Component part(Component message, int split, boolean prefix) {
        return ComponentUtil.fromFormattedCharSequence(sink -> {
            int[] position = {0};
            return StringDecomposer.iterateFormatted(message, Style.EMPTY, (index, style, point) -> {
                int offset = position[0];
                position[0] += Character.charCount(point);
                if ((offset < split) != prefix) return true;
                Style visual = style.withClickEvent(null).withHoverEvent(null).withInsertion(null);
                return sink.accept(offset, visual, point);
            });
        });
    }
}
