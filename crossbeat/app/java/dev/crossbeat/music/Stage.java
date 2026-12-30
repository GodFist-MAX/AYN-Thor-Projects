package dev.crossbeat.music;

import android.content.Context;
import android.graphics.Rect;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.widget.EditText;

import java.util.ArrayList;

/**
 * The root of a window. It lays its content out in design pixels, as many as the window's shape gives, and scales
 * it to the window: one to one on the Thor's screens. It also hears the controller before anything else does, and
 * keeps the text field that is being typed in above the keyboard.
 */
final class Stage extends ViewGroup {
    /** The design's short side: both of the Thor's screens are 1080 pixels high. */
    private static final int SHORT = 1080;

    private final View content;
    private final Pad pad = new Pad();
    private int keyboard;

    Stage(Context ctx, View content) {
        super(ctx);
        this.content = content;
        addView(content);
        setFocusable(true);
        setFocusableInTouchMode(true);
        setDefaultFocusHighlightEnabled(false);
        setOnApplyWindowInsetsListener((v, insets) -> {
            int was = keyboard;
            keyboard = insets.getInsets(WindowInsets.Type.ime()).bottom;
            Field typing = Field.typing();
            if (typing != null && typing.isAttachedToWindow() && (was > 0) != (keyboard > 0) && typing.getRootView() == getRootView()) typing.keyboard(keyboard > 0);
            lift();
            return insets;
        });
    }

    @Override
    protected void onMeasure(int wSpec, int hSpec) {
        int w = MeasureSpec.getSize(wSpec), h = MeasureSpec.getSize(hSpec);
        setMeasuredDimension(w, h);
        if (w == 0 || h == 0) return;
        float scale = scale(w, h);
        content.measure(MeasureSpec.makeMeasureSpec(Math.round(w / scale), MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(Math.round(h / scale), MeasureSpec.EXACTLY));
    }

    /** How many real pixels a design pixel is in a window of this size. */
    static float scale(int w, int h) {
        return Math.min(w, h) / (float) SHORT;
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        if (r - l == 0 || b - t == 0) return;
        content.layout(0, 0, content.getMeasuredWidth(), content.getMeasuredHeight());
        content.setPivotX(0);
        content.setPivotY(0);
        content.setScaleX((r - l) / (float) content.getMeasuredWidth());
        content.setScaleY((b - t) / (float) content.getMeasuredHeight());
    }

    /** Whether the keyboard is open in this window. */
    boolean keyboard() {
        return keyboard > 0;
    }

    /** Moves everything up while the keyboard would cover the field. */
    void lift() {
        Field typing = Field.typing();
        float to = 0;
        if (keyboard > 0 && typing != null && typing.getRootView() == getRootView()) {
            Rect r = new Rect(0, 0, typing.getWidth(), typing.getHeight());
            ((ViewGroup) content).offsetDescendantRectToMyCoords(typing, r);
            float scale = content.getScaleY(), room = getHeight() - keyboard;
            to = Math.min(0, Math.max(room - (r.bottom + typing.below()) * scale, 20 - r.top * scale));
        }
        content.animate().translationY(to).setDuration(180).setInterpolator(Ui.EASE).start();
    }

    @Override
    public boolean dispatchKeyEventPreIme(KeyEvent e) {
        return pad.key(e) || super.dispatchKeyEventPreIme(e);
    }

    @Override
    public boolean dispatchGenericMotionEvent(MotionEvent e) {
        return pad.motion(e) || super.dispatchGenericMotionEvent(e);
    }

    @Override
    public void onWindowFocusChanged(boolean focus) {
        super.onWindowFocusChanged(focus);
        if (!focus) pad.clear();
    }

    /** Android's own focus only goes to text fields. The highlight for everything else is the app's. */
    @Override
    public void addFocusables(ArrayList<View> views, int direction, int mode) {
        int n = views.size();
        super.addFocusables(views, direction, mode);
        views.subList(n, views.size()).removeIf(v -> v != this && !(v instanceof EditText));
    }

    @Override
    public boolean shouldDelayChildPressedState() {
        return false;
    }
}
