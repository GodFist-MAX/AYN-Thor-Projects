package dev.thorfiles.edit;

import android.graphics.Rect;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

import dev.thorfiles.ui.Icon;
import dev.thorfiles.ui.Kit;

/** What can be done with what a finger selected, close to it. */
public final class PickBar {
    private final Kit k;
    private final FrameLayout around;
    private final LinearLayout bar;

    public PickBar(Kit k, FrameLayout around) {
        this.k = k;
        this.around = around;
        bar = k.line();
        bar.setBackground(k.box(k.look.menu, 14));
        bar.setPadding(k.dp(4), k.dp(4), k.dp(4), k.dp(4));
        bar.setElevation(k.dp(8));
        bar.setClickable(true);
        bar.setVisibility(View.GONE);
        int wrap = ViewGroup.LayoutParams.WRAP_CONTENT;
        around.addView(bar, new FrameLayout.LayoutParams(wrap, wrap, Gravity.TOP | Gravity.START));
    }

    public void clear() {
        bar.removeAllViews();
    }

    public void add(Icon icon, String label, Runnable run) {
        bar.addView(k.button(icon, label, () -> {
            hide();
            run.run();
        }));
    }

    public void more(Icon icon, String name, Runnable run) {
        bar.addView(k.iconButton(icon, name, () -> {
            hide();
            run.run();
        }));
    }

    /** at: where the selection is. The bar stands above it, or below where there is no room above. */
    public void show(Rect at) {
        int any = View.MeasureSpec.UNSPECIFIED;
        bar.measure(any, any);
        int w = bar.getMeasuredWidth(), h = bar.getMeasuredHeight(), rim = k.dp(8);
        int y = at.top - h - rim;
        if (y < rim) y = at.bottom + k.dp(34);
        if (y + h > around.getHeight() - rim) y = Math.max(rim, (around.getHeight() - h) / 2);
        bar.setTranslationX(Math.max(rim, Math.min(around.getWidth() - w - rim, at.centerX() - w / 2)));
        bar.setTranslationY(y);
        bar.setVisibility(View.VISIBLE);
    }

    public void hide() {
        bar.setVisibility(View.GONE);
    }

    public boolean shows() {
        return bar.getVisibility() == View.VISIBLE;
    }
}
