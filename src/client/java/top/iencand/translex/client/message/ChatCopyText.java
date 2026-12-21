package top.iencand.translex.client.message;

import com.google.common.collect.MapMaker;
import net.minecraft.ChatFormatting;
import net.minecraft.client.multiplayer.chat.GuiMessage;
import net.minecraft.client.multiplayer.chat.GuiMessageSource;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import top.iencand.translex.client.config.ModConfig.ChatCopySettings;
import top.iencand.translex.client.util.I18nHelper;

import java.util.Map;
import java.util.function.Predicate;
import java.util.regex.Pattern;

/** Keep decorations separate from player text. Never guess a button or counter from its spelling. */
public final class ChatCopyText {
    private static final Pattern NPC = Pattern.compile(
            "(?i)^\\h*(?:\\[NPC]|【NPC】|\\[\\d{1,3}/\\d{1,3}])\\h*[^:：\\[\\]\\r\\n]{1,64}[:：]\\h*(?=\\S)");
    private static final Pattern PLAYER = Pattern.compile("^<[^<>\\r\\n]{1,64}>\\h+(?=\\S)");
    private static final Pattern NAMED = Pattern.compile("^([A-Za-z0-9_]{1,16})[:：]\\h+(?=\\S)");

    private record Parts(Component body, Component button, boolean trailing, int count) {}
    // Weak keys use object identity. Values reference only children, never the owning display.
    private static final Map<Component, Parts> PARTS = new MapMaker().weakKeys().makeMap();

    private ChatCopyText() {}

    private static Parts parts(Component message) {
        Parts known = PARTS.get(message);
        return known == null ? new Parts(message, null, false, 1) : known;
    }

    public static Component body(Component display, Component body) {
        if (display != body) PARTS.put(display, new Parts(body, null, false, 1));
        return display;
    }

    public static Component withButton(Component display, Component original, Component button, boolean trailing) {
        Parts p = parts(original);
        PARTS.put(display, new Parts(p.body(), button, trailing, p.count()));
        return display;
    }

    static Component counted(Component display, Component previous, int count) {
        Parts p = parts(previous);
        PARTS.put(display, new Parts(p.body(), p.button(), p.trailing(), count));
        return display;
    }

    public static String format(GuiMessage message, ChatCopySettings options, Predicate<String> online) {
        Parts p = parts(message.content());
        String text = ChatFormatting.stripFormatting(p.body().getString());
        if (!options.keepName()) text = withoutName(p.body(), text, message.source() == GuiMessageSource.PLAYER, online);
        String button = p.button() == null ? "" : ChatFormatting.stripFormatting(p.button().getString());
        return compose(text, button, p.trailing(), p.count(), options);
    }

    private static String withoutName(Component original, String text, boolean player, Predicate<String> online) {
        if (player && original.getContents() instanceof TranslatableContents tr
                && "chat.type.text".equals(tr.getKey()) && tr.getArgs().length == 2
                && original.getSiblings().isEmpty()) {
            Object content = tr.getArgs()[1];
            if (content instanceof Component c) return ChatFormatting.stripFormatting(c.getString());
            if (content instanceof String s) return ChatFormatting.stripFormatting(s);
        }
        var angle = PLAYER.matcher(text);
        if (angle.find()) return text.substring(angle.end());
        if (!player) {
            var npc = NPC.matcher(text);
            if (npc.find()) return text.substring(npc.end());
        }
        var named = NAMED.matcher(text);
        if (named.find() && (player || online.test(named.group(1)))) return text.substring(named.end());
        return text;
    }

    private static String compose(String text, String button, boolean trailing, int count, ChatCopySettings options) {
        if (options.keepButton() && !button.isBlank()) {
            text = trailing ? text + " " + button : button + " " + text;
        }
        return options.keepCount() && count > 1 ? text + " (x" + count + ")" : text;
    }

    public static String preview(ChatCopySettings options, boolean compact, boolean buttons) {
        if ("off".equals(options.trigger())) return I18nHelper.translate("translex.copy.disabled");
        String text = (options.keepName() ? "[NPC] Alex: " : "") + I18nHelper.translate("translex.copy.example");
        String button = buttons ? I18nHelper.translate(compact
                ? "translex.gui.translate_button_compact" : "translex.gui.translate_button") : "";
        return compose(text, button, compact, 3, options);
    }
}
