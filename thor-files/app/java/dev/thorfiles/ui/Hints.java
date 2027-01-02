package dev.thorfiles.ui;

import android.graphics.Canvas;
import android.text.TextPaint;

import java.util.ArrayList;
import java.util.List;

/** The line that says what the controller's buttons do here. */
public final class Hints extends Drawn {
    public static final class Hint {
        public final String button, text;

        /** The button as it is printed on the device, such as "A", "L1" or "L2 + A". */
        public Hint(String button, String text) {
            this.button = button;
            this.text = text;
        }

        public Hint(Press p, String text) {
            this(p.text(), text);
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof Hint && ((Hint) o).button.equals(button) && ((Hint) o).text.equals(text);
        }

        @Override
        public int hashCode() {
            return button.hashCode() * 31 + text.hashCode();
        }
    }

    /** Pairs of a button and what it does: {@code Hints.of("X", "Mark", Press.second(Key.A), "Copy")}. */
    public static List<Hint> of(Object... pairs) {
        List<Hint> all = new ArrayList<>();
        for (int i = 0; i + 1 < pairs.length; i += 2) {
            String button = pairs[i] instanceof Press ? ((Press) pairs[i]).text() : (String) pairs[i];
            all.add(new Hint(button, (String) pairs[i + 1]));
        }
        return all;
    }

    private final TextPaint words, sign;
    private List<Hint> hints = new ArrayList<>();
    private boolean atEnd;

    public Hints(Kit k) {
        super(k, 0);
        words = Type.NOTE.paint(k.context, look.text);
        sign = Type.HEAD.paint(k.context, look.text);
        sign.setTextSize(k.dp(11.5));
    }

    public void set(List<Hint> now) {
        if (now.equals(hints)) return;
        hints = new ArrayList<>(now);
        invalidate();
    }

    /** Stands at the right end of its room, for a place beside a tool bar. */
    public Hints atEnd() {
        atEnd = true;
        return this;
    }

    @Override
    protected void onMeasure(int w, int h) {
        setMeasuredDimension(resolveSize(k.dp(200), w), resolveSize((int) Math.max(k.dp(26), words.getTextSize() * 1.7f), h));
    }

    private float width(Hint h) {
        return signWidth(h.button) + k.dp(6) + words.measureText(h.text);
    }

    @Override
    protected void onDraw(Canvas c) {
        float x = k.dp(12), mid = getHeight() / 2f, end = getWidth() - k.dp(atEnd ? 12 : 8);
        if (atEnd) {
            float all = 0;
            for (Hint h : hints) {
                float more = all + (all == 0 ? 0 : k.dp(16)) + width(h);
                if (x + more > end) break;
                all = more;
            }
            x = end - all;
        }
        float textY = mid - (words.ascent() + words.descent()) / 2;
        for (Hint h : hints) {
            float sw = signWidth(h.button), tw = words.measureText(h.text);
            // What doesn't fit stays out as a whole. The first ones are the most important.
            if (x + sw + k.dp(6) + tw > end) break;
            x = sign(c, h.button, x, mid) + k.dp(6);
            words.setColor(look.text);
            c.drawText(h.text, x, textY, words);
            x += tw + k.dp(16);
        }
    }

    private float signWidth(String button) {
        float w = 0;
        for (String b : button.split(" \\+ ")) w += oneWidth(b) + (w == 0 ? 0 : k.dp(4));
        return w;
    }

    private float oneWidth(String b) {
        return Math.max(k.dp(19), sign.measureText(b) + k.dp(10));
    }

    private float sign(Canvas c, String button, float x, float mid) {
        float half = k.dp(9.5), y = mid - (sign.ascent() + sign.descent()) / 2;
        for (String b : button.split(" \\+ ")) {
            float w = oneWidth(b);
            boolean round = b.length() == 1;
            box(c, x, mid - half, x + w, mid + half, round ? half : k.dp(5), look.press);
            frame(c, x, mid - half, x + w, mid + half, round ? half : k.dp(5), k.dp(1), look.edge);
            sign.setColor(look.text);
            c.drawText(b, x + (w - sign.measureText(b)) / 2, y, sign);
            x += w + k.dp(4);
        }
        return x - k.dp(4);
    }
}
