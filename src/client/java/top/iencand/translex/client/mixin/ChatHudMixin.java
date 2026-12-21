package top.iencand.translex.client.mixin;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.ChatComponent;
import net.minecraft.client.multiplayer.chat.GuiMessage;
import net.minecraft.client.multiplayer.chat.GuiMessageSource;
import net.minecraft.client.multiplayer.chat.GuiMessageTag;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.network.chat.MessageSignature;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import top.iencand.translex.client.ext.IChatHudExt;
import top.iencand.translex.client.message.MessageManager;
import top.iencand.translex.client.listener.ChatTranslateHandler;
import top.iencand.translex.client.spam.SpamFilterData;
import top.iencand.translex.client.spam.SpamHider;
import top.iencand.translex.client.spam.SpamOverlayRenderer;

import java.util.List;

/**
 * 聊天 HUD 的 Mixin 注入点，所有消息进入聊天栏前都经过此管道。
 *
 * <p>26.x 重构：{@code ChatHud} 已更名为 {@link ChatComponent}，所有公开的
 * {@code addClientSystemMessage}/{@code addServerSystemMessage}/{@code addPlayerMessage}
 * 入口最终都委托给私有的四参数
 * {@code addMessage(Component, MessageSignature, GuiMessageSource, GuiMessageTag)}，
 * 因此拦截该私有方法即可覆盖所有入口。
 *
 * <p>处理流水线（按执行顺序）：
 * <ol>
 *   <li>{@link SpamHider} — 检查是否命中过滤规则（HIDDEN/SEPARATE）</li>
 *   <li>{@link MessageManager} — 同内容消息折叠合并计数</li>
 * </ol>
 */
@Mixin(value = ChatComponent.class, priority = Integer.MAX_VALUE)
public abstract class ChatHudMixin implements IChatHudExt {
    @Shadow @Final private List<GuiMessage> allMessages;
    @Shadow @Final private List<GuiMessage.Line> trimmedMessages;
    @Shadow private int chatScrollbarPos;
    @Shadow public abstract void scrollChat(int difference);
    @Shadow protected abstract void refreshTrimmedMessages();

    /** 系统消息入口（供 forceAddMessage 内部调用，走非拦截路径） */
    @Shadow public abstract void addClientSystemMessage(Component message);

    @Unique
    private MessageManager translex$messageManager;

    @Unique
    private boolean isInternalRedirect = false;

    @Unique private int translex$copyLineOffset;
    @Unique private static final Component TRANSLEX_CANCELLED = Component.empty();

    @Inject(method = "clearMessages", at = @At("HEAD"))
    private void translex$onClear(boolean clearHistory, CallbackInfo ci) {
        if (translex$messageManager != null) translex$messageManager.clear();
        ChatTranslateHandler.clearSession();
    }

    /**
     * 拦截私有四参数版本的 addMessage，修改 Component 参数。
     * 这是所有消息进入聊天栏的必经之路。
     *
     * <p>处理顺序：
     * <ol>
     *   <li>SpamHider 检查 — 命中则返回哨兵标记取消消息</li>
     *   <li>MessageManager 折叠 — 高频重复消息原地更新计数</li>
     * </ol>
     */
    @ModifyVariable(
            method = "addMessage(Lnet/minecraft/network/chat/Component;"
                   + "Lnet/minecraft/network/chat/MessageSignature;"
                   + "Lnet/minecraft/client/multiplayer/chat/GuiMessageSource;"
                   + "Lnet/minecraft/client/multiplayer/chat/GuiMessageTag;)V",
            at = @At("HEAD"),
            argsOnly = true
    )
    private Component translex$interceptMessage(Component message, Component original,
            MessageSignature signature, GuiMessageSource source, GuiMessageTag tag) {
        if (isInternalRedirect) return message;
        if (source == GuiMessageSource.SYSTEM_CLIENT) {
            top.iencand.translex.client.shaft.ShaftClient.local(message);
        }

        // --- 第 1 层：SpamHider 过滤 ---
        SpamFilterData.FilterState spamResult = SpamHider.getInstance().checkMessage(message);
        if (spamResult == SpamFilterData.FilterState.HIDDEN) {
            return TRANSLEX_CANCELLED;
        }
        if (spamResult == SpamFilterData.FilterState.SEPARATE) {
            SpamOverlayRenderer.getInstance().addMessage(message);
            return TRANSLEX_CANCELLED;
        }

        // --- 第 2 层：消息折叠/合并 ---
        // Only change the display component. Preserve the signed payload, player source and tag.
        if (source == GuiMessageSource.PLAYER) return ChatTranslateHandler.player(message);
        if (source != GuiMessageSource.SYSTEM_SERVER) return message;
        if (translex$messageManager == null) translex$messageManager = new MessageManager(this);
        Component processed = translex$messageManager.compactMessage(message);

        // 返回 null 表示高频静默期，用标记文本替代以触发后续取消注入
        return (processed == null) ? TRANSLEX_CANCELLED : processed;
    }

    /**
     * 拦截哨兵标记，阻止标记消息实际显示到聊天栏。
     */
    @Inject(
            method = "addMessage(Lnet/minecraft/network/chat/Component;"
                   + "Lnet/minecraft/network/chat/MessageSignature;"
                   + "Lnet/minecraft/client/multiplayer/chat/GuiMessageSource;"
                   + "Lnet/minecraft/client/multiplayer/chat/GuiMessageTag;)V",
            at = @At("HEAD"),
            cancellable = true
    )
    private void translex$cancelSilentUpdate(
            Component message,
            MessageSignature signature,
            GuiMessageSource source,
            GuiMessageTag tag,
            CallbackInfo ci) {
        if (message == TRANSLEX_CANCELLED) ci.cancel();
    }

    @Override
    public List<GuiMessage> translex$getMessages() {
        return this.allMessages;
    }

    @Override
    public GuiMessage translex$parentOf(FormattedCharSequence line) {
        for (var visible : trimmedMessages) {
            if (visible.content() == line) return visible.parent();
        }
        return null;
    }

    @Override
    public void translex$copyPrompt(Component previous, Component next) {
        // Vanilla intentionally keeps new messages below the viewport while reading history.
        // Anchor the temporary controls just before the bottom visible message instead.
        int scroll = Math.min(chatScrollbarPos, trimmedMessages.size());
        int index = 0;
        if (previous == null) {
            if (scroll > 0 && scroll < trimmedMessages.size()) {
                GuiMessage anchor = trimmedMessages.get(scroll).parent();
                while (index < allMessages.size() && allMessages.get(index) != anchor) index++;
                // Avoid inserting controls inside a wrapped message.
                while (scroll > 0 && trimmedMessages.get(scroll - 1).parent() == anchor) scroll--;
            }
            translex$copyLineOffset = Math.max(0, chatScrollbarPos - scroll);
            allMessages.add(index, new GuiMessage(Minecraft.getInstance().gui.hud.getGuiTicks(),
                    next, null, GuiMessageSource.SYSTEM_CLIENT, GuiMessageTag.systemSinglePlayer()));
        } else {
            while (index < allMessages.size() && allMessages.get(index).content() != previous) index++;
            if (index == allMessages.size()) return;
            var old = allMessages.get(index);
            if (next == null) {
                boolean atPrompt = scroll < trimmedMessages.size() && trimmedMessages.get(scroll).parent() == old;
                for (int i = scroll - 1; i >= 0; i--) {
                    if (trimmedMessages.get(i).parent() == old) scroll--;
                }
                if (atPrompt) scroll += translex$copyLineOffset;
                translex$copyLineOffset = 0;
                allMessages.remove(index);
            } else {
                allMessages.set(index, new GuiMessage(old.addedTime(), next, old.signature(), old.source(), old.tag()));
            }
        }
        chatScrollbarPos = 0;
        refreshTrimmedMessages();
        scrollChat(scroll);
    }

    @Override
    public void translex$refreshMessages() {
        this.refreshTrimmedMessages();
    }

    @Override
    public void translex$forceAddMessage(Component message) {
        this.isInternalRedirect = true;
        try {
            this.addClientSystemMessage(message);
        } finally {
            this.isInternalRedirect = false;
        }
    }
}
