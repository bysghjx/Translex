package top.iencand.translex.client.listener;

/** Short messages use a quoted local text command, long ones use the session lookup. */
public final class AutoChatHandler extends ChatTranslateHandler {
    public AutoChatHandler() { super(Mode.AUTO, true); }
}
