package top.iencand.translex.client.rune;

import top.iencand.translex.client.screen.floating.Rect;

/** Content layout inside the BazaarFill large preset, in scaled GUI coordinates. */
record WardrobeLayout(Rect panel, Rect tabs, Rect stage, Rect transport, Rect search, Rect catalogue,
                      Rect footer, int columns, int rows, int rowHeight) {
    static WardrobeLayout of(Rect panel) {
        int w = Math.max(60, panel.width() - 20);
        int h = panel.height(), x = panel.x() + 10, y = panel.y();
        boolean shortView = h < 240;
        int gap = w < 300 ? 5 : 9;
        int bar = shortView ? 17 : 20;
        int left = (w - gap) * 44 / 100;
        int right = w - gap - left;
        int top = y + 30 + bar + 5;
        int bottom = y + h - bar - 14;
        int content = Math.max(28, bottom - top);
        int col = x + left + gap;
        Rect stage = new Rect(x, top, left, Math.max(6, content - bar - 4));
        Rect controls = new Rect(x, bottom - bar, left, bar);
        Rect search = new Rect(col, top, right, bar);
        Rect library = new Rect(col, top + bar + 4, Math.max(1, right - 6), Math.max(10, content - bar - 4));
        int columns = library.width() >= 327 ? 3 : library.width() >= 169 ? 2 : 1;
        int rows = Math.max(1, (library.height() + 4) / (shortView ? 24 : 32));
        return new WardrobeLayout(panel, new Rect(x, y + 29, w, bar), stage, controls, search, library,
                new Rect(x, bottom + 6, w, bar), columns, rows, (library.height() + 4) / rows);
    }

    static Rect cell(Rect band, int i, int count, int gap) {
        int step = band.width() + gap;
        int start = step * i / count;
        return new Rect(band.x() + start, band.y(), Math.max(1, step * (i + 1) / count - start - gap), band.height());
    }

    Rect card(int index) {
        int row = index / columns;
        Rect line = new Rect(catalogue.x(), catalogue.y() + row * rowHeight, catalogue.width(), Math.max(1, rowHeight - 4));
        return cell(line, index % columns, columns, 4);
    }

    int maxRow(int count) { return Math.max(0, (count + columns - 1) / columns - rows); }
    int thumbHeight(int count) {
        return Math.min(catalogue.height(), Math.max(10, catalogue.height() * rows / (rows + maxRow(count))));
    }
    int thumbY(int first, int count) {
        return catalogue.y() + first * (catalogue.height() - thumbHeight(count)) / Math.max(1, maxRow(count));
    }
}
