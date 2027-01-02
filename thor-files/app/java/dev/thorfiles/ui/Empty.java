package dev.thorfiles.ui;

import android.content.Context;
import android.view.MotionEvent;
import android.view.View;
import android.widget.ScrollView;

/** A message in the middle of its room. Where it has too little of that, it goes without its sign, and then it scrolls. */
final class Empty extends ScrollView {
    private final View message, sign;
    private final int high;

    Empty(Context c, View message, View sign) {
        super(c);
        this.message = message;
        this.sign = sign;
        high = sign.getLayoutParams().height;
    }

    @Override
    protected void onMeasure(int w, int h) {
        sign(high);
        super.onMeasure(w, h);
        if (message.getMeasuredHeight() <= getMeasuredHeight()) return;
        sign(0);
        super.onMeasure(w, h);
    }

    private void sign(int height) {
        if (sign.getLayoutParams().height == height) return;
        sign.getLayoutParams().height = height;
        message.forceLayout();
    }

    /** As long as there is nothing to scroll, what lies behind it gets the touches. */
    @Override
    public boolean onTouchEvent(MotionEvent e) {
        return (canScrollVertically(1) || canScrollVertically(-1)) && super.onTouchEvent(e);
    }
}
