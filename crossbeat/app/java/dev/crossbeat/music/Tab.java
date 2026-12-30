package dev.crossbeat.music;

import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

/** One tab of the deck. It shows its root, and levels on top of it such as an album: B goes back through them. */
abstract class Tab extends FrameLayout {
    final App app = App.get;
    final Deck deck;
    private boolean visible;

    Tab(Deck deck) {
        super(deck.screen());
        this.deck = deck;
    }

    /** Fills the root for the first time, or again after the data changed. */
    abstract void refresh();

    /** It was just turned to, so what may have changed elsewhere is worth another look. */
    void opened() {}

    /** What a move into the page lands on, or null for whatever is nearest. */
    Nav.Item first() {
        return null;
    }

    /** Another song, or another state of it. */
    void playback() {
        for (int i = 0; i < getChildCount(); i++) if (getChildAt(i) instanceof Level) ((Level) getChildAt(i)).playback();
    }

    final void shown(boolean on) {
        visible = on;
        Ui.show(this, on);
        if (!on) return;
        refresh();
        opened();
    }

    /** The data behind the page and the level on top of it changed. */
    final void data() {
        refresh();
        if (top() instanceof Level) ((Level) top()).refresh();
    }

    final boolean visible() {
        return visible;
    }

    /** Puts the root in place, under any open level. When the old one had the highlight, it gets that too. */
    final void root(View v) {
        View old = root();
        boolean lit = old instanceof ViewGroup && deck.nav().in((ViewGroup) old);
        if (old != null) removeViewAt(0);
        addView(v, 0, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        Ui.show(v, getChildCount() == 1);
        if (lit) v.post(() -> {
            if (visible && top() == v) deck.land();
        });
    }

    final View root() {
        return getChildAt(0);
    }

    final void open(Level l) {
        View below = getChildAt(getChildCount() - 1);
        l.back = deck.nav().current();
        addView(l, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        Ui.show(below, false);
        l.playback();
        // Its views have no size before the next layout, and only then can one be highlighted.
        l.post(() -> {
            if (visible && top() == l && !deck.nav().modal()) deck.nav().lend(l.first());
        });
    }

    final View top() {
        return getChildAt(getChildCount() - 1);
    }

    /** Closes what is open in the root itself. False when there's nothing. */
    boolean unwind() {
        return false;
    }

    /** Closes the level on top. False at the root. */
    final boolean back() {
        int n = getChildCount();
        if (n < 2) return unwind();
        Level l = (Level) getChildAt(n - 1);
        Field typing = Field.typing();
        if (typing != null) typing.stop();
        removeViewAt(n - 1);
        l.closed();
        View below = getChildAt(n - 2);
        Ui.show(below, true);
        if (below instanceof Level) ((Level) below).refresh();
        else refresh();
        Nav.Item was = l.back;
        post(() -> {
            if (was != null && !deck.nav().modal() && ((View) was).isAttachedToWindow() && ((View) was).isShown()) deck.nav().focus(was);
        });
        return true;
    }

    final void home() {
        while (getChildCount() > 1) {
            Level l = (Level) getChildAt(getChildCount() - 1);
            removeView(l);
            l.closed();
        }
        if (getChildCount() == 1) Ui.show(getChildAt(0), true);
    }
}
