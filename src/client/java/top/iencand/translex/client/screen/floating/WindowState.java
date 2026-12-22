package top.iencand.translex.client.screen.floating;

// Adapted from BazaarFill FloatingUI. Kept in the Translex namespace for co-installation.

import java.util.Objects;

/** View-independent window geometry and pointer gestures, with no rendering dependencies. */
public final class WindowState {

    public static final int TITLE_HEIGHT = 22;
    public static final int RESIZE_HANDLE_SIZE = 12;

    public enum Handle { NONE, MOVE, NORTH, NORTH_EAST, EAST, SOUTH_EAST, SOUTH, SOUTH_WEST, WEST, NORTH_WEST }
    public static final int EDGE_SIZE = 4;

    private final Rect defaultRect;
    private final int minWidth;
    private final int minHeight;
    private Rect current;
    private Rect gestureStart;
    private double pointerStartX;
    private double pointerStartY;
    private Handle gesture = Handle.NONE;

    public WindowState(Rect defaultRect, int minWidth, int minHeight) {
        this.defaultRect = Objects.requireNonNull(defaultRect, "defaultRect");
        if (minWidth <= 0 || minHeight <= 0) {
            throw new IllegalArgumentException("Minimum dimensions must be positive");
        }
        this.minWidth = minWidth;
        this.minHeight = minHeight;
        this.current = defaultRect;
    }

    /** Fits the current geometry to the viewport, even when it is smaller than the minimum. */
    public Rect bounds(int viewWidth, int viewHeight) {
        current = fit(current, viewWidth, viewHeight);
        return current;
    }

    /** Last stored geometry, without applying a viewport change. */
    public Rect rawBounds() {
        return current;
    }

    /** Restores saved geometry; the next bounds call applies the current viewport. */
    public void setBounds(Rect bounds) {
        current = Objects.requireNonNull(bounds, "bounds");
        end();
    }

    public void reset() {
        setBounds(defaultRect);
    }

    /** Hit testing is shared by gestures and cursor feedback. Corners win over edges/title. */
    public Handle handleAt(double x, double y, int viewWidth, int viewHeight) {
        Rect r = bounds(viewWidth, viewHeight);
        if (!r.contains(x, y)) return Handle.NONE;
        boolean left = x < r.x() + Math.min(RESIZE_HANDLE_SIZE, r.width());
        boolean right = x >= (double) r.x() + r.width() - Math.min(RESIZE_HANDLE_SIZE, r.width());
        boolean top = y < r.y() + Math.min(RESIZE_HANDLE_SIZE, r.height());
        boolean bottom = y >= (double) r.y() + r.height() - Math.min(RESIZE_HANDLE_SIZE, r.height());
        if (right && bottom) return Handle.SOUTH_EAST;
        if (left && bottom) return Handle.SOUTH_WEST;
        if (right && top) return Handle.NORTH_EAST;
        if (left && top) return Handle.NORTH_WEST;
        if (x < r.x() + EDGE_SIZE) return Handle.WEST;
        if (x >= (double) r.x() + r.width() - EDGE_SIZE) return Handle.EAST;
        if (y < r.y() + EDGE_SIZE) return Handle.NORTH;
        if (y >= (double) r.y() + r.height() - EDGE_SIZE) return Handle.SOUTH;
        return y < r.y() + Math.min(TITLE_HEIGHT, r.height()) ? Handle.MOVE : Handle.NONE;
    }

    public Handle pointerHandle(double x, double y, int viewWidth, int viewHeight) {
        return active() ? gesture : handleAt(x, y, viewWidth, viewHeight);
    }

    /** Callers filter mouse buttons and give resize borders priority over content buttons. */
    public boolean begin(double pointerX, double pointerY, int viewWidth, int viewHeight) {
        end();
        gesture = handleAt(pointerX, pointerY, viewWidth, viewHeight);
        if (!active()) return false;
        gestureStart = current;
        pointerStartX = pointerX;
        pointerStartY = pointerY;
        return true;
    }

    /** Updates the active gesture. Returns true only when the geometry changed. */
    public boolean update(double pointerX, double pointerY, int viewWidth, int viewHeight) {
        if (!active() || !Double.isFinite(pointerX) || !Double.isFinite(pointerY)) {
            return false;
        }
        int width = Math.max(0, viewWidth);
        int height = Math.max(0, viewHeight);
        Rect start = fit(gestureStart, width, height);
        double dx = pointerX - pointerStartX;
        double dy = pointerY - pointerStartY;
        Rect next;
        if (gesture == Handle.MOVE) {
            next = new Rect(clamp((double) gestureStart.x() + dx, 0, width - start.width()),
                    clamp((double) gestureStart.y() + dy, 0, height - start.height()),
                    start.width(), start.height());
        } else {
            int left = start.x(), top = start.y();
            int right = left + start.width(), bottom = top + start.height();
            boolean west = gesture == Handle.WEST || gesture == Handle.NORTH_WEST || gesture == Handle.SOUTH_WEST;
            boolean east = gesture == Handle.EAST || gesture == Handle.NORTH_EAST || gesture == Handle.SOUTH_EAST;
            boolean north = gesture == Handle.NORTH || gesture == Handle.NORTH_EAST || gesture == Handle.NORTH_WEST;
            boolean south = gesture == Handle.SOUTH || gesture == Handle.SOUTH_EAST || gesture == Handle.SOUTH_WEST;
            if (west) left = clamp((double) start.x() + dx, 0, right - Math.min(minWidth, right));
            if (east) right = clamp((double) start.x() + start.width() + dx, left + Math.min(minWidth, width - left), width);
            if (north) top = clamp((double) start.y() + dy, 0, bottom - Math.min(minHeight, bottom));
            if (south) bottom = clamp((double) start.y() + start.height() + dy, top + Math.min(minHeight, height - top), height);
            next = new Rect(left, top, right - left, bottom - top);
        }
        boolean changed = !current.equals(next);
        current = next;
        return changed;
    }

    public void end() {
        gesture = Handle.NONE;
        gestureStart = null;
    }

    public boolean active() {
        return gesture != Handle.NONE;
    }

    private Rect fit(Rect rect, int viewWidth, int viewHeight) {
        int width = Math.max(0, viewWidth);
        int height = Math.max(0, viewHeight);
        int fittedWidth = Math.min(width, Math.max(minWidth, rect.width()));
        int fittedHeight = Math.min(height, Math.max(minHeight, rect.height()));
        return new Rect(clamp(rect.x(), 0, width - fittedWidth),
                clamp(rect.y(), 0, height - fittedHeight), fittedWidth, fittedHeight);
    }

    private static int clamp(double value, int min, int max) {
        return (int) Math.round(Math.max(min, Math.min(max, value)));
    }
}
