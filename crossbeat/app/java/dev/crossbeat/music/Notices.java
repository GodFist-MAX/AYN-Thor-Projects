package dev.crossbeat.music;

import android.content.Context;
import android.graphics.Canvas;
import android.view.Gravity;
import android.widget.TextView;

/** One short message over the deck. It goes away by itself. */
final class Notices extends TextView {
    private final Runnable hide = () -> animate().alpha(0).setDuration(200).withEndAction(() -> setVisibility(INVISIBLE)).start();

    Notices(Context ctx) {
        super(ctx);
        Type.set(this, Type.MEDIUM, 30, Tone.TEXT);
        setGravity(Gravity.CENTER);
        setPadding(40, 22, 40, 22);
        setMaxWidth(900);
        setVisibility(INVISIBLE);
        setAccessibilityLiveRegion(ACCESSIBILITY_LIVE_REGION_POLITE);
    }

    void show(String text) {
        removeCallbacks(hide);
        animate().cancel();
        setText(text);
        setVisibility(VISIBLE);
        setAlpha(1);
        postDelayed(hide, 2200 + text.length() * 45L);
    }

    @Override
    protected void onDraw(Canvas c) {
        Tone t = Ui.tone();
        Ui.round(c, 0, 0, getWidth(), getHeight(), 34, t.high);
        Ui.outline(c, 0, 0, getWidth(), getHeight(), 34, 3, t.outline);
        super.onDraw(c);
    }
}
