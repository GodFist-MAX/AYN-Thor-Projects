package dev.thorfiles.ui;

import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import dev.thorfiles.fs.Spot;

import java.util.Collections;
import java.util.List;

/**
 * Something above the screen that is in use: a question, a menu, the keyboard for the controller. It is no window of
 * its own, so it can go over to the other display or wait until the app shows again.
 *
 * <p>{@link #make} can run again at any time, for another display or other colors. What the user has chosen or typed
 * belongs into fields of the overlay and not only into its views.
 */
public abstract class Overlay {
    private Stage stage;
    private Holder holder;
    private int keys;
    private View before, content;
    /** Where the user was when it opened, or null. Once that place is locked, it closes: there can be names from it in here. */
    Spot where;

    /** Builds the views. */
    protected abstract View make(Kit k);

    /** Where they go. Without anything else, into the middle. */
    protected FrameLayout.LayoutParams place(Kit k, int width, int height) {
        FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(Math.min(k.dp(480), width - k.dp(32)), ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER);
        p.topMargin = p.bottomMargin = k.dp(14);
        return p;
    }

    /** What has the focus at first, or null for the first thing that can. Called after {@link #make}. */
    protected View first() {
        return null;
    }

    /** Gets every press before its views. True if it is used up. */
    public boolean press(Press p) {
        return false;
    }

    /** The B button, or a tap beside it. False keeps it open. */
    protected boolean back() {
        return true;
    }

    /** Whether everything behind it gets darker and can't be touched. */
    protected boolean shade() {
        return true;
    }

    /** Whether it can go over to the other display or take other colors. One that can't closes then. */
    protected boolean moves() {
        return true;
    }

    /** Whether it belongs to the lock of the app, and so can be used while that is closed. */
    protected boolean onLock() {
        return false;
    }

    /** Whether it says itself what the buttons do, so that the line at the bottom has nothing to add. */
    public boolean ownHints() {
        return false;
    }

    /** What buttons other than A do, for that line. Without a B in here, that one closes it. */
    public List<Hints.Hint> hints() {
        return Collections.emptyList();
    }

    /** It is gone for good. */
    protected void closed() {
    }

    /** From which side it comes: {@link Gravity#LEFT}, {@link Gravity#RIGHT}, {@link Gravity#BOTTOM}, or 0 for a short fade. */
    protected int side() {
        return 0;
    }

    /** Shows it on the display that is in use, or as soon as the app shows again. From any thread. */
    public final void show() {
        Work.main(() -> {
            where = Stages.where();
            Stages.show(this);
        });
    }

    public final void close() {
        Work.main(() -> {
            Stages.forget(this);
            Stage s = stage;
            if (s != null) {
                Holder h = holder;
                // What was typed here is done, and no keyboard stays for it.
                if (h.hasFocus()) Field.stopTyping();
                stage = null;
                s.remove(this, before);
                h.dead = true;
                h.animate().alpha(0).setDuration(90).withEndAction(() -> s.layers().removeView(h)).start();
            }
            closed();
        });
    }

    final void cancel() {
        if (back()) close();
    }

    public final boolean isOpen() {
        return stage != null;
    }

    protected final Stage stage() {
        return stage;
    }

    /** Builds the views again, after something in it has changed. */
    protected final void again() {
        if (stage == null) return;
        fill();
        stage.focus(start());
    }

    final ViewGroup holder() {
        return holder;
    }

    /** How much of the bottom the app's own keyboard covers. */
    final void keyboard(int height) {
        keys = height;
        holder.requestLayout();
    }

    /** What gets the focus when it opens. Null if that is for the stage to find. */
    final View start() {
        return first();
    }

    final void put(Stage s, View focused) {
        stage = s;
        before = focused;
        holder = new Holder();
        s.layers().addView(holder, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        fill();
        holder.setAlpha(0);
        holder.animate().alpha(1).setDuration(110).start();
        if (side() == 0) return;
        float far = s.getResources().getDisplayMetrics().density * 48;
        content.setTranslationX(side() == Gravity.RIGHT ? far : side() == Gravity.LEFT ? -far : 0);
        content.setTranslationY(side() == Gravity.BOTTOM ? far : 0);
        content.animate().translationX(0).translationY(0).setDuration(150).start();
    }

    final void lift() {
        stage.layers().removeView(holder);
        stage = null;
        holder = null;
        before = null;
    }

    private void fill() {
        Kit k = Kit.of(stage.getContext()).onMenu();
        holder.removeAllViews();
        holder.setBackgroundColor(shade() ? k.look.shade : 0);
        content = make(k);
        int w = stage.getWidth() > 0 ? stage.getWidth() : stage.getResources().getDisplayMetrics().widthPixels;
        int h = stage.getHeight() > 0 ? stage.getHeight() : stage.getResources().getDisplayMetrics().heightPixels;
        // Not below Android's bars, which lie over the edges of the stage.
        holder.addView(content, place(k, w - stage.getPaddingLeft() - stage.getPaddingRight(), h - stage.getPaddingTop() - stage.getPaddingBottom()));
    }

    private final class Holder extends FrameLayout {
        private boolean dead;
        private boolean beside;

        Holder() {
            super(stage.getContext());
        }

        /** What it holds ends above the keyboard, or above the line that says what the buttons do. */
        @Override
        protected void onMeasure(int w, int h) {
            int low = keys > 0 || ownHints() ? keys : stage == null ? getPaddingBottom() : stage.foot().getMeasuredHeight();
            if (low != getPaddingBottom()) setPadding(0, 0, 0, low);
            super.onMeasure(w, h);
        }

        @Override
        protected void measureChildWithMargins(View v, int w, int usedW, int h, int usedH) {
            LayoutParams p = (LayoutParams) v.getLayoutParams();
            int most = MeasureSpec.getSize(h) - getPaddingBottom() - p.topMargin - p.bottomMargin;
            // With a keyboard there is so little room that its top may go out of sight instead.
            if (keys > 0 || p.height <= most) super.measureChildWithMargins(v, w, usedW, h, usedH);
            else v.measure(getChildMeasureSpec(w, p.leftMargin + p.rightMargin, p.width), MeasureSpec.makeMeasureSpec(most, MeasureSpec.EXACTLY));
        }

        @Override
        public boolean dispatchTouchEvent(MotionEvent e) {
            if (dead) return false;
            return super.dispatchTouchEvent(e) || shade();
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            if (!shade()) return false;
            // Only what reaches the holder itself lies beside the content.
            if (e.getActionMasked() == MotionEvent.ACTION_DOWN) beside = outside(e);
            if (e.getActionMasked() == MotionEvent.ACTION_UP && beside && outside(e)) cancel();
            return true;
        }

        private boolean outside(MotionEvent e) {
            return e.getX() < content.getLeft() || e.getX() > content.getRight() || e.getY() < content.getTop() || e.getY() > content.getBottom();
        }
    }
}
