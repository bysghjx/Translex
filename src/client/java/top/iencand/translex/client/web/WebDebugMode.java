package top.iencand.translex.client.web;

/**
 * WebUI 专用的运行时 Debug 开关。
 *
 * <p>该状态不写入 ModConfig/TOML，也不依赖游戏内的 Debug 命令。
 * WebUI 通过 {@code /api/debug/mode} 立即切换它。</p>
 */
public final class WebDebugMode {
    private static volatile boolean enabled;

    private WebDebugMode() {
    }

    public static boolean isEnabled() {
        return enabled;
    }

    public static void setEnabled(boolean value) {
        enabled = value;
    }
}
