package top.iencand.translex.client.message;

import net.minecraft.client.multiplayer.chat.GuiMessage;
import net.minecraft.client.multiplayer.chat.GuiMessageSource;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import top.iencand.translex.client.config.ModConfig.ChatCopySettings;

/** Offline clipboard contract. No platform clipboard access. */
public final class ChatCopyTextTest {
    public static void main(String[] args) {
        for (boolean compact : new boolean[]{true,false}) {
            String label = compact ? "[T]" : "[翻译]";
            Component original = Component.literal("[NPC] Alex: §bTrade [T] (x2)\nNext");
            var button = Component.literal(label).withStyle(s -> s.withClickEvent(new ClickEvent.RunCommand("/hidden")));
            var display = compact ? Component.empty().append(original).append(" ").append(button)
                    : Component.empty().append(button).append(" ").append(original);
            ChatCopyText.withButton(display,original,button,compact);
            var counted = ChatCopyText.counted(display.copy().append(" (x4)"),display,4);
            for (int i=0;i<8;i++) {
                var options=new ChatCopySettings("right",(i&1)!=0,(i&2)!=0,(i&4)!=0);
                String expected = (options.keepName()?"[NPC] Alex: ":"")+"Trade [T] (x2)\nNext";
                if (options.keepButton()) expected = compact ? expected+" "+label : label+" "+expected;
                if (options.keepCount()) expected += " (x4)";
                check(counted,GuiMessageSource.SYSTEM_SERVER,options,expected);
            }
        }
        var bodyOnly = new ChatCopySettings("ctrl_right",false,false,false);
        check(Component.literal("Price: 42"),GuiMessageSource.SYSTEM_SERVER,bodyOnly,"Price: 42");
        check(Component.literal("Online: hello"),GuiMessageSource.SYSTEM_SERVER,bodyOnly,"hello");
        check(Component.literal("[2/4] Guide: Follow me"),GuiMessageSource.SYSTEM_SERVER,bodyOnly,"Follow me");
        check(Component.literal("【NPC】向导：你好"),GuiMessageSource.SYSTEM_CLIENT,bodyOnly,"你好");
        check(Component.literal("<User> [NPC] Alex: text"),GuiMessageSource.PLAYER,bodyOnly,"[NPC] Alex: text");
        check(Component.translatable("chat.type.text", Component.literal("User"),Component.literal("[T] hello")),
                GuiMessageSource.PLAYER,bodyOnly,"[T] hello");
        var plain = Component.literal("[Translate] real (x2)");
        var same = Component.literal("[Translate] real (x2)");
        ChatCopyText.body(plain,Component.literal("real"));
        check(same,GuiMessageSource.SYSTEM_SERVER,bodyOnly,"[Translate] real (x2)");
        check(plain,GuiMessageSource.SYSTEM_SERVER,bodyOnly,"real");
        System.out.println("ChatCopyTextTest passed");
    }

    private static void check(Component c, GuiMessageSource source, ChatCopySettings settings, String expected) {
        String result = ChatCopyText.format(new GuiMessage(0,c,null,source,null),settings,"Online"::equals);
        if (!expected.equals(result)) throw new AssertionError("Expected "+expected+", got "+result);
    }
}
