package dev.crossbeat.music;

import android.content.Context;
import android.widget.LinearLayout;

import java.util.function.IntConsumer;

/** A few choices next to each other with one of them open. */
final class Chips extends LinearLayout implements Nav.Zone {
    private static final int TEXT = 29, HEIGHT = 68, GAP = 12;

    private final IntConsumer choose;
    private int chosen = -1;

    Chips(Context ctx, IntConsumer choose) {
        super(ctx);
        this.choose = choose;
    }

    Chips add(int icon, String label) {
        int i = getChildCount();
        Btn b = new Btn(getContext(), Btn.CARD, icon, label, () -> choose.accept(i)).text(TEXT);
        addView(b, Ui.line(LayoutParams.WRAP_CONTENT, HEIGHT, 0, 0, GAP, 0));
        return this;
    }

    /** Where they don't fit side by side, all of them get a little narrower before the last one's label is cut off. */
    @Override
    protected void onMeasure(int w, int h) {
        int over = -MeasureSpec.getSize(w), n = 0;
        for (int i = 0; i < getChildCount(); i++) {
            if (chip(i).getVisibility() == GONE) continue;
            over += chip(i).natural(HEIGHT) + GAP;
            n++;
        }
        boolean fits = n == 0 || over <= 0 || MeasureSpec.getMode(w) == MeasureSpec.UNSPECIFIED;
        for (int i = 0; i < getChildCount(); i++) chip(i).tight(HEIGHT, fits ? 0 : (over + n - 1) / n);
        super.onMeasure(w, h);
    }

    Chips choose(int i) {
        chosen = i;
        for (int k = 0; k < getChildCount(); k++) chip(k).on(k == i);
        return this;
    }

    int chosen() {
        return chosen;
    }

    Btn chip(int i) {
        return (Btn) getChildAt(i);
    }

    @Override
    public Nav.Item navIn(Nav.Item nearest, int dir) {
        return (dir == Nav.UP || dir == Nav.DOWN) && chosen >= 0 ? chip(chosen) : null;
    }
}
