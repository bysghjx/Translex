package top.iencand.translex.client.message;

import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import top.iencand.translex.client.config.ModConfig;
import top.iencand.translex.client.ext.IChatHudExt;
import top.iencand.translex.client.util.ChatProcessor;

import java.util.HashMap;
import java.util.Map;

/**
 * 消息管理器，负责聊天消息的折叠/合并（Compact）功能。
 * 将相同内容的连续消息合并显示，并添加 (xN) 计数，减少聊天栏刷屏。
 *
 * <p>核心策略：
 * <ul>
 *   <li>同内容消息在 1 秒内重复出现 → 静默更新计数（不产生滚动动画）</li>
 *   <li>超过 1 秒再次出现 → 执行”置顶”（删除旧消息，重新添加到最底部）</li>
 *   <li>超过 compactTimeSeconds 未出现 → 清除缓存记录</li>
 * </ul>
 */
public class MessageManager {
    private final IChatHudExt chatHud;
    private final Map<String, MessageData> cache = new HashMap<>();

    public MessageManager(IChatHudExt chatHud) {
        this.chatHud = chatHud;
    }

    /**
     * 对收到的消息执行折叠处理。
     * @param message 原始消息
     * @return 处理后的消息，或 null 表示静默拦截（不显示）
     */
    public Component compactMessage(Component message) {
        ModConfig config = ModConfig.get();
        if (!config.enableChatCompact || config.compactTimeSeconds <= 0 || message == null
                || !ChatProcessor.shouldProcess(message)) return message;
        String fingerprint = ChatProcessor.getFoldFingerprint(message);
        long now = System.currentTimeMillis();
        cache.entrySet().removeIf(e -> now - e.getValue().lastTime > config.compactTimeSeconds * 1000L);
        MessageData data = cache.get(fingerprint);
        var lines = chatHud.translex$getMessages();
        if (data != null) {
            for (int i = 0; i < lines.size(); i++) {
                var old = lines.get(i);
                if (old.source() != net.minecraft.client.multiplayer.chat.GuiMessageSource.SYSTEM_SERVER
                        || !ChatProcessor.shouldProcess(old.content())
                        || !ChatProcessor.getFoldFingerprint(old.content()).equals(fingerprint)) continue;
                data.lastTime = now;
                Component counted = formatWithCount(message, ++data.count);
                if (now - data.lastPushTime > 1000) {
                    data.lastPushTime = now;
                    lines.remove(i);
                    chatHud.translex$refreshMessages();
                    return counted;
                }
                lines.set(i, new net.minecraft.client.multiplayer.chat.GuiMessage(
                        old.addedTime(), counted, old.signature(), old.source(), old.tag()));
                chatHud.translex$refreshMessages();
                return null;
            }
        }
        // Cleared or evicted lines must be inserted again, even inside the silent-update window.
        cache.put(fingerprint, new MessageData(now));
        return message;
    }

    private Component formatWithCount(Component base, int count) {
        if (count <= 1) return base;
        var counted = base.copy().append(Component.literal(" (x" + count + ")").withStyle(ModConfig.get().getCompactColor()));
        return ChatCopyText.counted(counted, base, count);
    }

    /** 清空所有折叠缓存 */
    public void clear() { cache.clear(); }

    /**
     * 单条消息的折叠状态数据。
     */
    private static class MessageData {
        int count = 1;          // 当前折叠计数
        long lastTime;          // 最后一次收到同内容消息的时间戳
        long lastPushTime;      // 最后一次执行”置顶（addMessage）”的时间戳

        MessageData(long time) {
            this.lastTime = time;
            this.lastPushTime = time; // 初始时认为已经推送过一次
        }
    }
}
