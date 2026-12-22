package top.iencand.translex.client.screen.floating;

/** Whole-row scrolling keeps clipped controls out of hit testing and keyboard navigation. */
public record FormLayout(Rect panel, int total, int first, int perPage, int step) {
    public static final int MIN_WIDTH = 302;
    public static final int MIN_HEIGHT = 165;

    public static Rect centered(int width, int height) {
        int w = Math.max(1, Math.min(466, width - 14));
        int h = Math.max(1, Math.min(292, height - 12));
        return new Rect((width - w) / 2, (height - h) / 2, w, h);
    }

    public static FormLayout of(Rect panel, int rows, int offset) {
        int available = Math.max(1, panel.height() - 94);
        int step = Math.clamp(available / 6, 21, 28);
        int visible = Math.max(1, available / step);
        return new FormLayout(panel, rows, Math.clamp(offset, 0, Math.max(0, rows - visible)), visible, step);
    }

    public boolean visible(int row) { return row >= first && row < first + perPage; }
    public int top() { return panel.y() + 52; }
    public int left() { return panel.x() + 10; }
    public int statusY() { return panel.y() + panel.height() - 41; }
    public int maxScroll() { return Math.max(0, total - perPage); }
    public int width() { return panel.width() - 20; }
    public int contentWidth() { return width() - (maxScroll() > 0 ? 9 : 0); }
    public int rowHeight() { return Math.min(21, step - 4); }
    public int y(int row) { return top() + (row - first) * step; }
    public int trackHeight() { return perPage * step - 4; }
    public int thumbHeight() { return Math.max(12, trackHeight() * perPage / Math.max(total, perPage)); }
    public int thumbY() { return top() + first * (trackHeight() - thumbHeight()) / Math.max(1, maxScroll()); }
    public int positionForThumb(double topY) {
        return (int) Math.round((topY - top()) * maxScroll() / Math.max(1, trackHeight() - thumbHeight()));
    }
    public boolean onScrollBar(double x, double y) {
        return maxScroll() > 0 && x >= left() + width() - 7 && x < left() + width() + 3
                && y >= top() && y < top() + trackHeight();
    }
}
