package dev.crossbeat.music;

import android.content.Context;
import android.widget.LinearLayout;

import java.util.function.IntConsumer;

/** A few choices next to each other with one of them open. */
final class Chips extends LinearLayout implements Nav.Zone {
    private final IntConsumer choose;
    private final float text;
    private int chosen = -1;

    Chips(Context ctx, float text, IntConsumer choose) {
        super(ctx);
        this.text = text;
        this.choose = choose;
    }

    Chips add(int icon, String label) {
        int i = getChildCount();
        Btn b = new Btn(getContext(), Btn.CARD, icon, label, () -> choose.accept(i)).text(text);
        addView(b, Ui.line(LayoutParams.WRAP_CONTENT, Math.round(text * 2.35f), i == 0 ? 0 : 12, 0, 0, 0));
        return this;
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
