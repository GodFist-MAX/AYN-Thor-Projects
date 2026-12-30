package dev.crossbeat.music;

import android.content.Context;
import android.graphics.Canvas;
import android.view.View;
import android.widget.LinearLayout;

import java.util.function.IntConsumer;
import java.util.function.Supplier;

/** The deck's header: the app's mark, the tabs, and the search. Up from the page leads to its tab, and down into it. */
final class Tabs extends LinearLayout implements Nav.Zone {
    private static final String[] NAMES = {"Library", "Radio", "TikTok", "YouTube", "Settings"};

    private final Btn[] tabs = new Btn[NAMES.length];
    private final Btn search;
    private final Supplier<Nav.Item> page;
    private int open;

    /**
     * @param narrow no room for the app's mark
     * @param page   what a move down from a tab lands on
     */
    Tabs(Context ctx, boolean narrow, IntConsumer choose, Runnable find, Supplier<Nav.Item> page) {
        super(ctx);
        this.page = page;
        setPadding(28, 14, 28, 0);
        View mark = new View(ctx) {
            @Override
            protected void onDraw(Canvas c) {
                Ui.icon(c, R.drawable.ic_mark, getWidth() / 2f, getHeight() / 2f, 52, Ui.tone().accent);
            }
        };
        mark.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        if (!narrow) addView(mark, Ui.line(58, 76, 0, 0, 14, 0));
        for (int i = 0; i < NAMES.length; i++) {
            int tab = i;
            tabs[i] = new Btn(ctx, Btn.BARE, 0, NAMES[i], () -> choose.accept(tab)).text(narrow ? 30 : 32);
            addView(tabs[i], new LayoutParams(LayoutParams.WRAP_CONTENT, 76));
        }
        addView(new View(ctx), new LayoutParams(0, 1, 1));
        search = Btn.icon(ctx, Btn.CARD, R.drawable.ic_search, "Search", 40, find);
        addView(search, new LayoutParams(76, 76));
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

    Btn search() {
        return search;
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
