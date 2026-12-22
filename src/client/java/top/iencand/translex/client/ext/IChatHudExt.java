package top.iencand.translex.client.ext;

import net.minecraft.client.multiplayer.chat.GuiMessage;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import java.util.List;

/**
 * 为 {@link net.minecraft.client.gui.components.ChatComponent} 提供的扩展接口。
 * 通过 Mixin 注入实现，允许 Translex 直接访问聊天 HUD 的内部状态。
 */
public interface IChatHudExt {
    /** 获取聊天消息列表（用于消息折叠/替换） */
    List<GuiMessage> translex$getMessages();
    /** 取当前绘制行所属的完整消息，包括被换行的其他部分。 */
    GuiMessage translex$parentOf(FormattedCharSequence line);
    /** 仅在当前聊天视图中显示或收起本地复制选项。 */
    void translex$copyPrompt(Component previous, Component next);
    /** 强制刷新聊天 HUD 的渲染 */
    void translex$refreshMessages();
    /** 强制发送消息，绕过内部的拦截逻辑（如静默更新计数） */
    void translex$forceAddMessage(Component message);
}
