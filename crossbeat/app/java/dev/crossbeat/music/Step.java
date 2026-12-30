package dev.crossbeat.music;

import android.content.Context;
import android.graphics.Canvas;
import android.text.TextPaint;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;

/** One numbered step of instructions. */
final class Step extends LinearLayout {
    Step(Context ctx, int number, String text) {
        super(ctx);
        setGravity(Gravity.TOP);
        setPadding(20, 12, 24, 12);
        String n = Integer.toString(number);
        View badge = new View(ctx) {
            @Override
            protected void onDraw(Canvas c) {
                Tone t = Ui.tone();
                Ui.circle(c, 22, 22, 22, t.card);
                TextPaint p = Type.digits(Type.BOLD, 26, t.accent);
                c.drawText(n, 22 - p.measureText(n) / 2, 22 - (p.ascent() + p.descent()) / 2, p);
            }
        };
        addView(badge, new LayoutParams(44, 44));
        LayoutParams p = Ui.stretch(LayoutParams.WRAP_CONTENT);
        p.leftMargin = 20;
        p.topMargin = 4;
        addView(Ui.body(ctx, text, 28, Tone.TEXT), p);
    }
}
