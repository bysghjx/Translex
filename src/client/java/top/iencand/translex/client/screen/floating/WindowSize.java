package top.iencand.translex.client.screen.floating;

/** BazaarFill FloatingUI presets kept local so both mods can be installed together. */
public enum WindowSize {
    SMALL(130, 150), MEDIUM(130, 150), LARGE(240, 200);

    private final int minWidth, minHeight;
    WindowSize(int minWidth, int minHeight) { this.minWidth = minWidth; this.minHeight = minHeight; }

    public Rect defaultBounds(int width, int height) {
        return switch (this) {
            case SMALL -> new Rect(width / 2 + 110, 36, Math.clamp(width / 2 - 118, 130, 190), 172);
            case MEDIUM -> new Rect(8, Math.max(8, (height - 280) / 2), 190, 280);
            case LARGE -> {
                int w = Math.clamp(width - 24, 1, 570), h = Math.clamp(height - 32, 1, 440);
                yield new Rect(Math.max(8, width - w - 16), 16, w, h);
            }
        };
    }

    public WindowState create(int width, int height) {
        return new WindowState(defaultBounds(width, height), minWidth, minHeight);
    }
}
