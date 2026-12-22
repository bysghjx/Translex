package top.iencand.translex.client.message;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.ActiveTextCollector;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.TextAlignment;
import net.minecraft.client.gui.components.ChatComponent;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.renderer.state.gui.GuiTextRenderState;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.multiplayer.chat.GuiMessage;
import net.minecraft.network.chat.Style;
import top.iencand.translex.client.config.ModConfig;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import top.iencand.translex.client.ext.IChatHudExt;
import top.iencand.translex.client.keybinding.ModKeybindings;

/** Right-click is scoped to the open chat screen. No message text is sent or logged. */
public final class ChatCopy {
    private final Minecraft client;
    private final ChatScreen chat;
    private ChatCopyPrompt prompt;
    private GuiMessage lastCopied;
    private Component feedback;
    private long until;

    private ChatCopy(Minecraft client, ChatScreen chat) {
        this.client = client;
        this.chat = chat;
    }

    public static void attach(Minecraft client, ChatScreen chat) {
        var copy = new ChatCopy(client,chat);
        ScreenMouseEvents.afterMouseClick(chat).register((screen, click, handled) -> handled || copy.onClick(click));
        ScreenEvents.remove(chat).register(screen -> {
            if (copy.prompt != null) copy.prompt.remove();
            copy.lastCopied = null;
        });
        ScreenEvents.afterExtract(chat).register((screen, graphics, x, y, delta) -> {
            if (copy.feedback == null || System.nanoTime() >= copy.until) return;
            int width = client.font.width(copy.feedback);
            // The gap beneath the chat history leaves message hover text and action-bar notices intact.
            int top = chat.height - 29;
            graphics.fill(3, top - 3, width + 11, top + 11, 0xe0101010);
            graphics.text(client.font, copy.feedback, 7, top, 0xffffffff, true);
        });
    }

    private boolean onClick(MouseButtonEvent click) {
        if (client.gui.screen() != chat || chat.getChildAt(click.x(), click.y()).isPresent()) return false;
        var cfg = ModConfig.chatCopySettings();
        boolean left = click.button() == InputConstants.MOUSE_BUTTON_LEFT;
        if (left) {
            if (prompt == null) return false;
        } else if (click.button() != InputConstants.MOUSE_BUTTON_RIGHT || cfg.trigger().equals("off")
                || (cfg.trigger().equals("ctrl_right") && !click.hasControlDown() && !ModKeybindings.isCtrlDown())) return false;

        var hud = client.gui.hud;
        var picker = new LinePicker(client.font, (int) click.x(), (int) click.y());
        hud.getChat().captureClickableText(picker, client.getWindow().getGuiScaledHeight(),
                hud.getGuiTicks(), ChatComponent.DisplayMode.FOREGROUND);
        if (picker.hit == null) return false;
        var ext = (IChatHudExt) hud.getChat();
        var parent = ext.translex$parentOf(picker.hit);
        if (parent == null) return false;
        if (prompt != null && prompt.owns(parent)) {
            return left && select(picker.style);
        }
        if (left || !write(parent, cfg)) return false;
        if (prompt == null) prompt = ChatCopyPrompt.firstCopy(ext);
        if (prompt != null) lastCopied = parent;
        return true;
    }

    private boolean select(Style style) {
        switch (prompt.select(style)) {
            case IGNORED -> { return false; }
            case FAILED -> note("translex.copy.failed", true);
            case SAVED -> note("translex.copy.saved", false);
            case DONE -> {
                prompt = null;
                lastCopied = null;
                feedback = null;
            }
            case RECOPY -> {
                var options = ModConfig.chatCopySettings();
                if (lastCopied == null || options.trigger().equals("off") || !write(lastCopied, options))
                    note("translex.copy.saved", false);
            }
        }
        return true;
    }

    private boolean write(GuiMessage message, ModConfig.ChatCopySettings options) {
        var connection = client.getConnection();
        String text = ChatCopyText.format(message, options,
                name -> connection != null && connection.getPlayerInfo(name) != null);
        if (text.isBlank()) return false;
        client.keyboardHandler.setClipboard(text);
        note("translex.chat.copied", false);
        return true;
    }

    private void note(String key, boolean error) {
        feedback = Component.translatable(key).withColor(error ? 0xff7777 : 0x9dffac);
        until = System.nanoTime() + (error ? 3_000_000_000L : 1_000_000_000L);
    }

    /** Ask vanilla to lay out exactly the current scrolled, scaled lines, including their glyph bounds. */
    private static final class LinePicker extends ActiveTextCollector.ClickableStyleFinder {
        private final Font font;
        private final int mouseX, mouseY;
        private FormattedCharSequence hit;
        private Style style;

        LinePicker(Font font, int mouseX, int mouseY) {
            super(font, mouseX, mouseY);
            this.font = font;
            this.mouseX = mouseX;
            this.mouseY = mouseY;
        }

        @Override
        public void accept(TextAlignment alignment, int x, int y, ActiveTextCollector.Parameters parameters,
                           FormattedCharSequence line) {
            if (hit != null) return;
            int left = alignment.calculateLeft(x, font, line);
            var state = new GuiTextRenderState(font, line, parameters.pose(), left, y,
                    0xffffffff, 0, true, true, parameters.scissor());
            ActiveTextCollector.findElementUnderCursor(state, mouseX, mouseY, s -> { hit = line; style = s; });
        }
    }
}
