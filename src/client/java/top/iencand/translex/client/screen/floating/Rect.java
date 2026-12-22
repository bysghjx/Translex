package top.iencand.translex.client.screen.floating;

// Adapted from BazaarFill FloatingUI. Kept in the Translex namespace for co-installation.

/** Integer screen-space rectangle; right and bottom edges are exclusive. */
public record Rect(int x, int y, int width, int height) {

    public Rect {
        if (width < 0 || height < 0) {
            throw new IllegalArgumentException("Rectangle dimensions cannot be negative");
        }
    }

    public boolean contains(double pointerX, double pointerY) {
        return pointerX >= x && pointerY >= y
                && pointerX < (double) x + width && pointerY < (double) y + height;
    }
}
