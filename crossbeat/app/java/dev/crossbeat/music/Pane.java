package dev.crossbeat.music;

import android.content.Context;
import android.graphics.Rect;
import android.view.View;
import android.widget.ScrollView;

/** A page that scrolls when it doesn't fit, and follows the controller's highlight. */
final class Pane extends ScrollView {
    private static final int ROOM = 64;

    Pane(Context ctx, View content) {
        super(ctx);
        setFillViewport(true);
        setVerticalScrollBarEnabled(false);
        setClipToPadding(false);
        setFocusable(false);
        setDescendantFocusability(FOCUS_AFTER_DESCENDANTS);
        addView(content, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
    }

    /** Scrolls just far enough to show this part of the content, given in this view's own coordinates. */
    void reveal(Rect r) {
        int top = r.top, bottom = r.bottom, y = getScrollY(), h = getHeight();
        if (h == 0) return;
        int to = y;
        if (bottom + ROOM > y + h) to = bottom + ROOM - h;
        if (top - ROOM < to) to = top - ROOM;
        if (to != y) smoothScrollTo(0, Math.max(0, to));
    }

    /** One step for text without anything to highlight. False at the end. */
    boolean step(boolean down) {
        if (!canScrollVertically(down ? 1 : -1)) return false;
        smoothScrollBy(0, down ? getHeight() / 3 : -getHeight() / 3);
        return true;
    }

    /** Android's own scrolling to a focused child would fight with reveal. */
    @Override
    protected int computeScrollDeltaToGetChildRectOnScreen(Rect rect) {
        return 0;
    }
}
