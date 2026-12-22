package top.iencand.translex.client.listener;

import top.iencand.translex.client.message.ChatCopyText;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import top.iencand.translex.client.config.ButtonStyleManager;
import top.iencand.translex.client.config.ModConfig;
import top.iencand.translex.client.translate.chat.NpcDialogue;
import top.iencand.translex.client.util.I18nHelper;

import java.util.LinkedHashMap;
import java.util.Map;

/** Local actions for server text, signed player chat and failed NPC lines. */
public class ChatTranslateHandler implements MessageLookup {
    public static final String TRANSLATE_COMMAND_BASE = "translex translate";
    protected enum Mode { ID, AUTO, TEXT }

    private record ChatAction(Component original, Runnable retry) { }
    private final Map<Integer, ChatAction> messages = new LinkedHashMap<>(100, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<Integer, ChatAction> eldest) {
            return size() > 100;
        }
    };
    private static ChatTranslateHandler active;
    private final Mode mode;
    private int nextId;
    private boolean registered;

    public ChatTranslateHandler() { this(Mode.ID, true); }

    protected ChatTranslateHandler(Mode mode, boolean register) {
        this.mode = mode;
        if (register) registerEvents();
    }

    public final void registerEvents() {
        if (registered) return;
        registered = true;
        active = this;
        ClientReceiveMessageEvents.MODIFY_GAME.register((message, overlay) -> {
            if (overlay || message == null || NpcDialogue.automatic(message.getString())) return message;
            return decorate(message, null);
        });
    }

    /** Player chat is always manual, even if its text resembles a tagged NPC. */
    public static Component player(Component message) {
        return active == null ? message : active.decorate(message, null);
    }

    static Component withRetry(Component message, Runnable retry) {
        return active == null ? message : active.decorate(message, retry);
    }

    private Component decorate(Component message, Runnable retry) {
        if (!ButtonStyleManager.isButtonEnabled() || message == null || message.getString().isBlank()) return message;
        String text = message.getString();
        String escaped = text.replace("\\", "\\\\").replace("\"", "\\\"");
        String command = "/translex text \"" + escaped + "\"";
        boolean useId = retry != null || mode == Mode.ID || command.length() > 256
                || text.codePoints().anyMatch(Character::isISOControl)
                || (mode == Mode.AUTO && text.replaceAll("(?i)§[0-9a-fk-or]", "").strip().length() >= 80);
        String hover;
        if (useId) {
            int id = nextId++;
            messages.put(id, new ChatAction(message, retry));
            command = "/" + TRANSLATE_COMMAND_BASE + " " + id;
            hover = I18nHelper.translate("translex.gui.translate_button_hover", id);
        } else {
            hover = I18nHelper.translate("translex.gui.translate_button_hover_legacy");
        }
        boolean compact = ButtonStyleManager.isCompact();
        var action = new ClickEvent.RunCommand(command);
        var copyTrigger = ModConfig.chatCopySettings().trigger();
        var hint = Component.literal(hover);
        if (!"off".equals(copyTrigger)) {
            hint.append("\n").append(Component.translatable("translex.copy.hover." + copyTrigger)
                    .withStyle(ChatFormatting.GRAY));
        }
        var button = Component.literal(I18nHelper.translate(compact
                        ? "translex.gui.translate_button_compact" : "translex.gui.translate_button"))
                .withStyle(style -> style.withColor(ChatFormatting.GREEN).withClickEvent(action)
                        .withHoverEvent(new HoverEvent.ShowText(hint)));
        return ChatCopyText.withButton(compact ? Component.empty().append(message).append(" ").append(button)
                : Component.empty().append(button).append(" ").append(message), message, button, compact);
    }

    public static void clearSession() {
        if (active != null) active.messages.clear();
    }

    @Override public Component getMessageById(int id) {
        ChatAction entry = messages.get(id);
        return entry == null ? null : entry.original();
    }

    @Override public boolean retry(int id) {
        ChatAction entry = messages.get(id);
        if (entry == null || entry.retry() == null) return false;
        messages.remove(id);
        entry.retry().run();
        return true;
    }
}
