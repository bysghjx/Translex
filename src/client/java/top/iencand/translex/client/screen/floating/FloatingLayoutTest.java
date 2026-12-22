package top.iencand.translex.client.screen.floating;

import java.nio.file.Files;
import java.util.Map;

/** Headless checks for floating-window geometry, scroll bounds and layout persistence. */
public final class FloatingLayoutTest {
    public static void main(String[] args) throws Exception {
        resizeHandles();
        layouts();
        persistence();
        System.out.println("FloatingLayoutTest passed");
    }

    private static void resizeHandles() {
        // Same edge and corner coordinates as the BazaarFill FloatingUI gesture tests.
        int[][] points = {{150,40}, {229,40}, {229,90}, {229,139}, {150,139}, {30,139}, {30,90}, {30,40}};
        Rect[] expected = {new Rect(30,50,200,90), new Rect(30,50,220,90), new Rect(30,40,220,100),
                new Rect(30,40,220,110), new Rect(30,40,200,110), new Rect(50,40,180,110),
                new Rect(50,40,180,100), new Rect(50,50,180,90)};
        for (int i = 0; i < points.length; i++) {
            var w = new WindowState(new Rect(30, 40, 200, 100), 80, 50);
            int x = points[i][0], y = points[i][1];
            check(w.begin(x, y, 600, 400), "resize handle");
            check(w.update(x + 20, y + 10, 600, 400) && w.rawBounds().equals(expected[i]), "opposite edge");
            w.end();
            check(!w.update(x + 10, y + 10, 600, 400), "released");
        }
        check(!RoundedRect.contains(10, 20, 60, 20, 5, 10, 20), "rounded corner outside");
        check(RoundedRect.contains(10, 20, 60, 20, 5, 17, 24), "button interior");
    }

    private static void layouts() {
        for (int width : new int[] {260, 320, 427, 680, 960}) {
            for (int height : new int[] {150, 180, 220, 240, 320, 540}) {
                var w = new WindowState(FormLayout.centered(width, height), FormLayout.MIN_WIDTH, FormLayout.MIN_HEIGHT);
                w.setBounds(new Rect(Integer.MAX_VALUE, -100, 1600, 1080));
                Rect rect = w.bounds(width, height);
                check(rect.x() >= 0 && rect.y() >= 0 && rect.x() + rect.width() <= width
                        && rect.y() + rect.height() <= height, "screen clamp");
                for (int rows : new int[] {5, 6, 10, 13}) {
                    FormLayout f = FormLayout.of(rect, rows, 1000);
                    check(f.visible(rows - 1), "last row reachable");
                    check(f.y(rows - 1) + f.rowHeight() < f.statusY(), "independent footer");
                    if (f.maxScroll() > 0) {
                        check(f.positionForThumb(f.thumbY()) == f.maxScroll(), "bottom of scrollbar");
                        check(f.positionForThumb(f.top()) == 0, "top of scrollbar");
                    }
                }
            }
        }
    }

    private static void persistence() throws Exception {
        var file = Files.createTempFile("translex-window-test-", ".properties");
        try {
            var store = new WindowStore(file);
            Files.writeString(file, "settings=1,bad,0,-99");
            check(store.load().isEmpty(), "bad layout ignored");
            Rect saved = new Rect(32, 20, 330, 208);
            store.save(Map.of("settings", saved, "unused", saved));
            check(store.load().equals(Map.of("settings", saved)), "only window geometry persists");
        } finally {
            Files.deleteIfExists(file);
        }
    }

    private static void check(boolean ok, String name) {
        if (!ok) throw new AssertionError(name);
    }
}
