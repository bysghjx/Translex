package top.iencand.translex.client.listener;

/** Compatibility mode. Registration remains explicit for callers of the legacy API. */
public final class LegacyChatHandler extends ChatTranslateHandler {
    public static final String TRANSLATE_COMMAND_BASE = "translex text";

    public LegacyChatHandler() { super(Mode.TEXT, false); }
}
