package dev.thor.livewallpaper.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.drawable.GradientDrawable;
import android.view.ViewGroup;
import android.widget.ScrollView;

import dev.thor.livewallpaper.Filmstrips;
import dev.thor.livewallpaper.Library;

import java.util.ArrayList;
import java.util.List;

/** The library. Only the tiles you can see are decoded and only those move. */
final class TileGrid extends ScrollView {
    private static final float GAP = 20f;
    private static final float SIDE = 36f;
    private static final float TOP = 20f;

    private final Brush brush;
    private final Deck deck;
    private final Filmstrips strips;
    private final Runnable onScroll;
    private final Cells cells;
    private final List<TileView> tiles = new ArrayList<>();
    private List<Library.Item> shown = List.of();
    private float u = 1f;
    private int followed = -1;

    TileGrid(Context context, Brush brush, Deck deck, Filmstrips strips, Runnable onScroll) {
        super(context);
        this.brush = brush;
        this.deck = deck;
        this.strips = strips;
        this.onScroll = onScroll;
        cells = new Cells(context);
        addView(cells);
        setFocusable(false);
        setOverScrollMode(OVER_SCROLL_NEVER);
        setScrollbarFadingEnabled(false);
        GradientDrawable thumb = new GradientDrawable();
        thumb.setColor(Oel.CYAN);
        thumb.setCornerRadius(8f);
        GradientDrawable track = new GradientDrawable();
        track.setColor(Oel.UNLIT);
        track.setCornerRadius(8f);
        setVerticalScrollbarThumbDrawable(thumb);
        setVerticalScrollbarTrackDrawable(track);
    }

    void setUnit(float unit) {
        u = unit;
        setScrollBarSize(Math.round(8f * u));
        setPadding(0, 0, Math.round(10f * u), 0);
    }

    void show() {
        if (!sameItems()) rebuild();
        boolean here = deck.mode() == Deck.Mode.BROWSE && deck.zone() == Deck.Zone.GRID;
        for (int i = 0; i < tiles.size(); i++) {
            TileView tile = tiles.get(i);
            boolean chosen = i == deck.index();
            tile.show(chosen, chosen && here, deck.placesOf(tile.item), strips.get(tile.item), strips.broken(tile.item),
                    TargetCard.fps(deck, tile.item));
        }
        if (followed != deck.index()) follow();
    }

    void tick(long elapsedNs) {
        for (int i = firstVisible(); i < endVisible(); i++) tiles.get(i).tick(elapsedNs);
    }

    /** What is on screen, then one more row each way. */
    List<Library.Item> wanted() {
        List<Library.Item> out = new ArrayList<>();
        for (int i = firstVisible(); i < endVisible(); i++) add(out, i);
        for (int i = endVisible(); i < endVisible() + Deck.COLUMNS; i++) add(out, i);
        for (int i = firstVisible() - 1; i >= firstVisible() - Deck.COLUMNS; i--) add(out, i);
        return out;
    }

    private void add(List<Library.Item> out, int i) {
        if (i >= 0 && i < shown.size()) out.add(shown.get(i));
    }

    /** Reading the library again gives new objects for the same files. Their tiles can stay. */
    private boolean sameItems() {
        List<Library.Item> next = deck.items();
        if (shown.size() != next.size()) return false;
        for (int i = 0; i < next.size(); i++) {
            if (!shown.get(i).id.equals(next.get(i).id)) return false;
        }
        return true;
    }

    private void rebuild() {
        shown = deck.items();
        cells.removeAllViews();
        tiles.clear();
        for (int i = 0; i < shown.size(); i++) {
            int position = i;
            TileView tile = new TileView(getContext(), brush, shown.get(i), () -> deck.tapItem(position));
            tiles.add(tile);
            cells.addView(tile);
        }
        followed = -1;
        cells.requestLayout();
    }

    /** Scrolls just far enough to show the row the cursor is in. */
    private void follow() {
        if (getHeight() == 0 || cells.getHeight() == 0 || cells.isLayoutRequested()) return;
        followed = deck.index();
        float top = rowTop(deck.index() / Deck.COLUMNS);
        int above = Math.round(top - TOP * u);
        int below = Math.round(top + (TileView.HEIGHT + TOP) * u) - getHeight();
        if (getScrollY() > above) smoothScrollTo(0, Math.max(0, above));
        else if (getScrollY() < below) smoothScrollTo(0, below);
    }

    private float rowTop(int row) {
        return (TOP + row * (TileView.HEIGHT + GAP)) * u;
    }

    /** The first tile of the first row that is at least partly on screen. */
    private int firstVisible() {
        float below = getScrollY() - (TOP + TileView.HEIGHT) * u;
        return tilesBefore((int) Math.floor(below / rowStep()) + 1);
    }

    /** One past the last tile that is at least partly on screen. */
    private int endVisible() {
        float above = getScrollY() + getHeight() - TOP * u;
        return tilesBefore((int) Math.ceil(above / rowStep()));
    }

    /** A window that is just opening can have no size yet, so this is never zero. */
    private float rowStep() {
        return Math.max(1f, (TileView.HEIGHT + GAP) * u);
    }

    private int tilesBefore(int row) {
        return Math.max(0, Math.min(tiles.size(), row * Deck.COLUMNS));
    }

    /** The deck lets its children draw outside their bounds for the focus ring. Rows stop at the edge. */
    @Override
    public void draw(Canvas canvas) {
        canvas.save();
        canvas.clipRect(0, getScrollY(), getWidth(), getScrollY() + getHeight());
        super.draw(canvas);
        canvas.restore();
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        super.onLayout(changed, l, t, r, b);
        if (followed != deck.index()) follow();
        onScroll.run();
    }

    @Override
    protected void onScrollChanged(int l, int t, int oldl, int oldt) {
        super.onScrollChanged(l, t, oldl, oldt);
        onScroll.run();
    }

    private final class Cells extends ViewGroup {
        Cells(Context context) {
            super(context);
            setClipChildren(false);
        }

        @Override
        protected void onMeasure(int widthSpec, int heightSpec) {
            int rows = (tiles.size() + Deck.COLUMNS - 1) / Deck.COLUMNS;
            setMeasuredDimension(MeasureSpec.getSize(widthSpec), Math.round(rowTop(rows) + (TOP - GAP) * u));
        }

        @Override
        protected void onLayout(boolean changed, int l, int t, int r, int b) {
            for (int i = 0; i < tiles.size(); i++) {
                float x = (SIDE + i % Deck.COLUMNS * (TileView.WIDTH + GAP)) * u;
                tiles.get(i).place(x, rowTop(i / Deck.COLUMNS), TileView.WIDTH * u, TileView.HEIGHT * u, u);
            }
        }
    }
}
