package dev.thorfiles.vault;

import android.view.View;
import android.widget.FrameLayout;
import android.widget.ScrollView;

import dev.thorfiles.ui.Kit;
import dev.thorfiles.ui.PadView;
import dev.thorfiles.ui.Press;

/** A text with nothing in it to press. While not all of it fits, it takes the focus, so that the buttons reach the rest. */
final class Reading extends FrameLayout implements PadView {
    private final ScrollView scroll;
    private final int step;

    Reading(Kit k, View text) {
        super(k.context);
        scroll = k.scroll(text);
        step = k.dp(120);
        addView(scroll);
    }

    @Override
    public boolean takesFocus() {
        return scroll.canScrollVertically(1) || scroll.canScrollVertically(-1);
    }

    @Override
    public boolean press(Press p) {
        return (p.is(Press.Key.UP) || p.is(Press.Key.DOWN)) && scroll(0, p.key == Press.Key.UP ? -step : step);
    }

    @Override
    public boolean scroll(float dx, float dy) {
        if (dy == 0 || !scroll.canScrollVertically(dy < 0 ? -1 : 1)) return false;
        scroll.scrollBy(0, Math.round(dy));
        return true;
    }
}
