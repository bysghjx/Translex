package top.iencand.translex.client.message;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.ChatFormatting;
import net.minecraft.client.multiplayer.chat.GuiMessage;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import top.iencand.translex.client.config.ModConfig;
import top.iencand.translex.client.ext.IChatHudExt;

import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.util.IdentityHashMap;
import java.util.Map;

/** One local, replaceable prompt. Its controls never run commands or send chat packets. */
final class ChatCopyPrompt {
    enum Result { SAVED, RECOPY, DONE, FAILED, IGNORED }
    private enum Choice { NAME, COUNT, BUTTON, RIGHT, CTRL, OFF, DONE }

    private static boolean checked;
    private final IChatHudExt hud;
    private final Map<HoverEvent, Choice> actions = new IdentityHashMap<>();
    private Component row;

    private ChatCopyPrompt(IChatHudExt hud) { this.hud = hud; }

    static ChatCopyPrompt firstCopy(IChatHudExt hud) {
        if (checked) return null;
        checked = true;
        var marker = FabricLoader.getInstance().getConfigDir().resolve("translex/chat-copy-hint.seen");
        try {
            Files.createFile(marker);
        } catch (FileAlreadyExistsException shownBefore) {
            return null;
        } catch (IOException unavailable) {
            // A read-only directory still gets at most one prompt per session.
        }
        var prompt = new ChatCopyPrompt(hud);
        prompt.row = prompt.render();
        hud.translex$copyPrompt(null, prompt.row);
        return prompt;
    }

    boolean owns(GuiMessage message) { return message.content() == row; }

    private Component render() {
        actions.clear();
        var cfg = ModConfig.chatCopySettings();
        var result = Component.empty();
        result.append(Component.translatable("translex.copy.hint.keep").withStyle(ChatFormatting.AQUA));
        option(result, Choice.NAME, "name", cfg.keepName(), true);
        option(result, Choice.COUNT, "count", cfg.keepCount(), true);
        option(result, Choice.BUTTON, "button", cfg.keepButton(), true);
        result.append("\n").append(Component.translatable("translex.copy.hint.trigger").withStyle(ChatFormatting.AQUA));
        option(result, Choice.RIGHT, "right", cfg.trigger().equals("right"), false);
        option(result, Choice.CTRL, "ctrl_right", cfg.trigger().equals("ctrl_right"), false);
        option(result, Choice.OFF, "off", cfg.trigger().equals("off"), false);
        option(result, Choice.DONE, "done", false, false);
        return result;
    }

    private void option(MutableComponent text, Choice choice, String key, boolean active, boolean check) {
        String label = check || choice == Choice.DONE ? "translex.copy.hint." : "translex.copy.trigger.";
        String help = choice == Choice.DONE ? "done" : (check ? "toggle" : "choose");
        var hover = new HoverEvent.ShowText(Component.translatable("translex.copy.help." + help));
        actions.put(hover, choice);
        var button = Component.literal(check ? (active ? "[✓ " : "[− ") : "[")
                .append(Component.translatable(label + key)).append("]");
        var color = choice == Choice.DONE ? ChatFormatting.GOLD : active ? ChatFormatting.GREEN : ChatFormatting.GRAY;
        text.append(" ").append(button.withStyle(style -> style.withHoverEvent(hover).withColor(color)));
    }

    Result select(Style hit) {
        Choice choice = actions.get(hit.getHoverEvent());
        if (choice == null) return Result.IGNORED;
        if (choice == Choice.DONE) {
            remove();
            return Result.DONE;
        }
        var draft = ModConfig.createDraft();
        var cfg = draft.config();
        switch (choice) {
            case NAME -> cfg.chatCopyKeepName = !cfg.chatCopyKeepName;
            case COUNT -> cfg.chatCopyKeepCount = !cfg.chatCopyKeepCount;
            case BUTTON -> cfg.chatCopyKeepButton = !cfg.chatCopyKeepButton;
            case RIGHT -> cfg.chatCopyTrigger = "right";
            case CTRL -> cfg.chatCopyTrigger = "ctrl_right";
            case OFF -> cfg.chatCopyTrigger = "off";
        }
        if (!ModConfig.commitDraft(draft).saved()) return Result.FAILED;

        Component old = row;
        row = render();
        hud.translex$copyPrompt(old, row);
        return switch (choice) {
            case NAME, COUNT, BUTTON -> Result.RECOPY;
            default -> Result.SAVED;
        };
    }

    void remove() {
        actions.clear();
        hud.translex$copyPrompt(row, null);
    }
}
