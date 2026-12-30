package dev.crossbeat.music;

import android.content.Context;
import android.graphics.Canvas;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/** What a page shows when there is nothing in it: what's missing and what to do about it. */
final class Blank extends LinearLayout {
    private final LayoutParams badge = new LayoutParams(120, 120);
    private Btn first;
    private String says;

    Blank(Context ctx, int icon, String title, String text) {
        super(ctx);
        says = title + "\n" + text;
        setOrientation(VERTICAL);
        setGravity(Gravity.CENTER);
        setPadding(24, 16, 24, 24);
        addView(new View(ctx) {
            @Override
            protected void onDraw(Canvas c) {
                Tone t = Ui.tone();
                Ui.circle(c, getWidth() / 2f, getHeight() / 2f, 60, t.card);
                Ui.icon(c, icon, getWidth() / 2f, getHeight() / 2f, 62, t.accent);
            }
        }, badge);
        LinearLayout.LayoutParams p = Ui.line(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, 0, 26, 0, 0);
        TextView head = Ui.text(ctx, title, Type.BOLD, 38, Tone.TEXT);
        head.setGravity(Gravity.CENTER);
        addView(head, p);
        if (text != null) {
            TextView body = Ui.body(ctx, text, 29, Tone.SOFT);
            body.setGravity(Gravity.CENTER);
            body.setMaxWidth(660);
            addView(body, Ui.line(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, 0, 14, 0, 0));
        }
    }

    /** Where there isn't enough room for all of it, the picture goes and the words and buttons stay. */
    @Override
    protected void onMeasure(int w, int h) {
        badge.height = 120;
        super.onMeasure(w, MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
        if (MeasureSpec.getMode(h) != MeasureSpec.UNSPECIFIED && getMeasuredHeight() > MeasureSpec.getSize(h)) badge.height = 0;
        super.onMeasure(w, h);
    }

    Blank button(int style, int icon, String label, Runnable click) {
        Btn b = new Btn(getContext(), style, icon, label, click).text(31);
        if (first == null) first = b;
        says += "\n" + label;
        addView(b, Ui.line(LayoutParams.WRAP_CONTENT, 84, 0, 24, 0, 0));
        return this;
    }

    /** Its first button, or null. */
    Btn first() {
        return first;
    }

    /** Puts this one in place of the old one. That stays if it says the same, and with it the highlight on its button. Each can be null. */
    static Blank swap(FrameLayout in, Blank old, Blank now) {
        if (old != null && now != null && old.says.equals(now.says)) return old;
        if (old != null) in.removeView(old);
        if (now != null) in.addView(now, new FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        return now;
    }
}
