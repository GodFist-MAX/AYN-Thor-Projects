package dev.crossbeat.music;

import android.content.Context;
import android.graphics.Canvas;
import android.view.View;
import android.widget.LinearLayout;

import java.util.function.IntConsumer;
import java.util.function.Supplier;

/** The deck's header: the app's mark, the tabs, and the search. Up from the page leads to its tab, and down into it. */
final class Tabs extends LinearLayout implements Nav.Zone {
    private static final String[] NAMES = {"Library", "Lyrics", "Radio", "TikTok", "YouTube", "Settings"};
    private static final int HEIGHT = 76, SIDE = 28, MARK = 58, MARK_GAP = 14;

    private final Btn[] tabs = new Btn[NAMES.length];
    private final Btn search;
    private final boolean narrow;
    private final Supplier<Nav.Item> page;
    private int open;

    /**
     * @param narrow no room for the app's mark
     * @param page   what a move down from a tab lands on
     */
    Tabs(Context ctx, boolean narrow, IntConsumer choose, Runnable find, Supplier<Nav.Item> page) {
        super(ctx);
        this.page = page;
        this.narrow = narrow;
        setPadding(SIDE, 14, SIDE, 0);
        View mark = new View(ctx) {
            @Override
            protected void onDraw(Canvas c) {
                Ui.icon(c, R.drawable.ic_mark, getWidth() / 2f, getHeight() / 2f, 52, Ui.tone().accent);
            }
        };
        mark.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        if (!narrow) addView(mark, Ui.line(MARK, HEIGHT, 0, 0, MARK_GAP, 0));
        for (int i = 0; i < NAMES.length; i++) {
            int tab = i;
            tabs[i] = new Btn(ctx, Btn.BARE, 0, NAMES[i], () -> choose.accept(tab)).text(narrow ? 30 : 32);
            addView(tabs[i], new LayoutParams(LayoutParams.WRAP_CONTENT, HEIGHT));
        }
        addView(new View(ctx), new LayoutParams(0, 1, 1));
        search = Btn.icon(ctx, Btn.CARD, R.drawable.ic_search, "Search", 40, find);
        addView(search, new LayoutParams(HEIGHT, HEIGHT));
    }

    /** Where they don't fit side by side, such as with a number on one of them, each gets a little narrower around its name. */
    @Override
    protected void onMeasure(int w, int h) {
        int over = 2 * SIDE + HEIGHT + (narrow ? 0 : MARK + MARK_GAP) - MeasureSpec.getSize(w);
        for (Btn b : tabs) over += b.natural(HEIGHT);
        for (Btn b : tabs) b.tight(HEIGHT, over <= 0 ? 0 : (over + tabs.length - 1) / tabs.length);
        super.onMeasure(w, h);
    }

    void open(int tab) {
        open = tab;
        for (int i = 0; i < tabs.length; i++) tabs[i].on(i == tab);
    }

    void count(int tab, int n) {
        tabs[tab].count(n);
    }

    Btn tab(int i) {
        return tabs[i];
    }

    /** Not from the side: what is lower down there comes first. */
    @Override
    public boolean navOpen(int dir) {
        return dir == Nav.UP;
    }

    @Override
    public Nav.Item navIn(Nav.Item nearest, int dir) {
        return dir == Nav.UP && nearest != search ? tabs[open] : null;
    }

    @Override
    public Nav.Item navOut(Nav.Item from, int dir) {
        return dir == Nav.DOWN && from != search ? page.get() : null;
    }
}
