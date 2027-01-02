package dev.thorfiles.ui;

import android.graphics.Canvas;
import android.text.TextPaint;

import java.util.ArrayList;
import java.util.List;

/** What the controller's buttons do, one below the other, in as many columns as there is room for. */
public final class HintList extends Drawn {
    private final List<Hints.Hint> hints;
    private final TextPaint words;
    private final Caps caps;
    private final float sign, column;

    public HintList(Kit k, List<Hints.Hint> hints) {
        super(k, 0);
        this.hints = new ArrayList<>(hints);
        words = Type.BODY.paint(k.context, look.text);
        caps = new Caps(k);
        float s = 0, w = 0;
        for (Hints.Hint h : hints) {
            s = Math.max(s, caps.width(h.button));
            w = Math.max(w, words.measureText(h.text));
        }
        sign = s + k.dp(12);
        column = sign + w + k.dp(20);
        StringBuilder all = new StringBuilder();
        for (Hints.Hint h : hints) all.append(h.button).append(": ").append(h.text).append(". ");
        setContentDescription(all);
    }

    private int columns(int width) {
        return Math.max(1, Math.min(3, (int) ((width + k.dp(20)) / column)));
    }

    private float line() {
        return Math.max(k.dp(30), words.getTextSize() * 1.9f);
    }

    @Override
    protected void onMeasure(int w, int h) {
        int width = MeasureSpec.getMode(w) == MeasureSpec.UNSPECIFIED ? Math.round(column) : MeasureSpec.getSize(w), columns = columns(width);
        setMeasuredDimension(width, resolveSize(Math.round(line() * ((hints.size() + columns - 1) / columns)), h));
    }

    @Override
    protected void onDraw(Canvas c) {
        int columns = columns(getWidth()), lines = (hints.size() + columns - 1) / columns;
        float wide = (getWidth() + k.dp(20f)) / columns, high = line();
        for (int i = 0; i < hints.size(); i++) {
            float x = i / lines * wide, mid = (i % lines + 0.5f) * high;
            caps.draw(c, hints.get(i).button, x, mid);
            c.drawText(hints.get(i).text, x + sign, mid - (words.ascent() + words.descent()) / 2, words);
        }
    }
}
