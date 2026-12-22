package top.iencand.translex.client.screen.floating;

// Adapted from BazaarFill FloatingUI. Kept in the Translex namespace for co-installation.

/** Shared ARGB palette; rendering adapters remain free to use another theme. */
public final class WindowTheme {
    public static final int PANEL = 0xC717181B; // 78% opaque: the game stays visible behind the window
    public static final int TITLE = 0xFF26282D;
    public static final int BORDER = 0xFF34373D;
    public static final int ACCENT = 0xFF6FD98A;
    public static final int TEXT = 0xFFECECEC;
    public static final int MUTED = 0xFF9A9EA6;
    public static final int CARD = 0xEE202226;  // nearly opaque: text sits on cards
    public static final int CONTROL = 0xFF2A2C31;
    public static final int INPUT = 0xFF121316;
    public static final int PRESSED = 0xFF3A3D43;
    public static final int DISABLED = 0xFF25272B;
    public static final int INK = 0xFF0D2414;
    public static final int SHADOW = 0x50000000;
    public static final int WARNING = 0xFFFFB24D;
    public static final int LINE = 0xFF2B2D32;  // hairlines inside cards
    private WindowTheme() {}
}
