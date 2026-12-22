package top.iencand.translex.client.listener;

import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.chat.GuiMessage;
import net.minecraft.client.multiplayer.chat.GuiMessageSource;
import net.minecraft.network.chat.Component;
import top.iencand.translex.client.ext.IChatHudExt;
import top.iencand.translex.client.translate.TranslationManager;
import top.iencand.translex.client.translate.chat.NpcDialogue;
import top.iencand.translex.client.spam.SpamFilterData;
import top.iencand.translex.client.spam.SpamHider;

/**
 * 在普通聊天按钮处理器之前捕获显式 [NPC] 和已启用的 Ravengard 对话。
 * 返回原消息，避免改变服务器消息内容；译文由专用管线追加显示。
 */
public final class NpcChatHandler {

    private final TranslationManager translationManager;

    public NpcChatHandler(TranslationManager translationManager) {
        this.translationManager = translationManager;
    }

    public void registerEvents() {
        ClientReceiveMessageEvents.MODIFY_GAME.register((message, overlay) -> {
            if (!overlay && message != null) {
                NpcDialogue dialogue = NpcDialogue.parse(message);
                if (dialogue != null && SpamHider.getInstance().checkMessage(message)
                        == SpamFilterData.FilterState.NORMAL) {
                    // The server message must be visible first, including on a cache hit.
                    Minecraft client = Minecraft.getInstance();
                    var connection = client.getConnection();
                    if (connection != null) client.schedule(() -> {
                        if (client.getConnection() == connection && NpcDialogue.automatic(message.getString())) {
                            translate(client, connection, message, dialogue);
                        }
                    });
                }
            }
            return message;
        });
    }
    private void translate(Minecraft client, ClientPacketListener connection, Component source, NpcDialogue dialogue) {
        translationManager.translateNpcDialogue(dialogue, () -> {
            if (client.getConnection() != connection) return;
            var hud = (IChatHudExt) client.gui.hud.getChat();
            var lines = hud.translex$getMessages();
            for (int i = 0; i < lines.size(); i++) {
                GuiMessage original = lines.get(i);
                if (original.source() != GuiMessageSource.SYSTEM_SERVER
                        || !original.content().getString().equals(source.getString())) continue;
                // Keep the original object and its server-provided interactions intact.
                var button = ChatTranslateHandler.withRetry(original.content(), () -> {
                    if (client.getConnection() != connection) return;
                    for (int j = 0; j < lines.size(); j++) {
                        var row = lines.get(j);
                        if (row.source() != original.source() || row.addedTime() != original.addedTime()
                                || !row.content().getSiblings().contains(original.content())) continue;
                        lines.set(j, original);
                        hud.translex$refreshMessages();
                        if (NpcDialogue.automatic(source.getString())) {
                            translate(client, connection, source, dialogue);
                        } else {
                            translationManager.translateChatMessageAsync(source.getString(), "manual");
                        }
                        break;
                    }
                });
                if (button != original.content()) {
                    lines.set(i, new GuiMessage(original.addedTime(), button, original.signature(),
                            original.source(), original.tag()));
                    hud.translex$refreshMessages();
                }
                break;
            }
        });
    }
}
