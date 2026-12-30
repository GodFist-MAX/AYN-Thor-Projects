package dev.crossbeat.music;

import android.content.Context;
import android.graphics.Canvas;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

/** What a page shows when there is nothing in it: what's missing and what to do about it. */
final class Blank extends LinearLayout {
    Blank(Context ctx, int icon, String title, String text) {
        super(ctx);
        setOrientation(VERTICAL);
        setGravity(Gravity.CENTER);
        setPadding(24, 16, 24, 24);
        View badge = new View(ctx) {
            @Override
            protected void onDraw(Canvas c) {
                Tone t = Ui.tone();
                Ui.circle(c, getWidth() / 2f, getHeight() / 2f, 60, t.card);
                Ui.icon(c, icon, getWidth() / 2f, getHeight() / 2f, 62, t.accent);
            }
        };
        addView(badge, new LayoutParams(120, 120));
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

    Blank button(int style, int icon, String label, Runnable click) {
        addView(new Btn(getContext(), style, icon, label, click).text(31), Ui.line(LayoutParams.WRAP_CONTENT, 84, 0, 24, 0, 0));
        return this;
    }
}
