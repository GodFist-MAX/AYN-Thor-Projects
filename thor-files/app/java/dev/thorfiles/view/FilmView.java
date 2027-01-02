package dev.thorfiles.view;

import android.content.Context;
import android.graphics.Rect;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;

import dev.thorfiles.ui.Kit;
import dev.thorfiles.ui.PadView;
import dev.thorfiles.ui.Press;
import dev.thorfiles.ui.Type;
import dev.thorfiles.ui.Work;

/** The picture of a film with its subtitles. */
final class FilmView extends FrameLayout implements SurfaceHolder.Callback, PadView {
    enum Fit {
        /** The whole picture. */
        ALL,
        /** As large as the space, with what sticks out cut off. */
        FILL
    }

    /** What a tap on the picture or a button does while it has the focus. */
    interface Orders {
        void tap();

        void toggle();

        void by(long ms);
    }

    private static final long FLASH = 1100, STEP = 10_000;

    final CaptionView captions;
    private final SurfaceView picture;
    private final TextView flash;
    private final GestureDetector taps;
    private final Runnable dark = this::noFlash;
    private final Orders orders;
    private Player player;
    private Fit fit = Fit.ALL;
    private int wide, high;
    private boolean there, ring = true;

    FilmView(Kit k, Orders orders) {
        super(k.context);
        Context c = k.context;
        this.orders = orders;
        setBackgroundColor(0xFF000000);
        setClipChildren(true);
        setContentDescription("The film");
        picture = new SurfaceView(c);
        picture.getHolder().addCallback(this);
        addView(picture, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER));
        captions = new CaptionView(c);
        addView(captions, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        flash = k.text(Type.TITLE, "", k.look.onPlate);
        k.pad(flash, 16, 8);
        flash.setBackground(k.box(k.look.plate, 12));
        flash.setVisibility(GONE);
        LayoutParams p = new LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        p.topMargin = k.dp(20);
        addView(flash, p);
        taps = new GestureDetector(c, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onDown(MotionEvent e) {
                return true;
            }

            @Override
            public boolean onSingleTapConfirmed(MotionEvent e) {
                orders.tap();
                return true;
            }

            @Override
            public boolean onDoubleTap(MotionEvent e) {
                if (e.getX() < getWidth() / 3f) orders.by(-STEP);
                else if (e.getX() > getWidth() * 2 / 3f) orders.by(STEP);
                else orders.toggle();
                return true;
            }
        });
        // Nothing but the picture moves, so nobody waits for a second tap on it longer than needed.
        setClickable(true);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        return taps.onTouchEvent(e) || super.onTouchEvent(e);
    }

    /** A few words on the picture for a moment, such as where it stands after a jump. */
    void flash(String s) {
        flash.setText(s);
        flash.setVisibility(VISIBLE);
        Work.never(dark);
        Work.later(FLASH, dark);
    }

    private void noFlash() {
        flash.setVisibility(GONE);
    }

    /** Whether the ring may go around the picture. Without any controls in sight it would only disturb. */
    void ring(boolean on) {
        ring = on;
    }

    @Override
    public boolean ring(Rect out) {
        if (ring) return false;
        out.set(-200, -200, -100, -100);
        return true;
    }

    @Override
    public String hint() {
        return "Play or pause";
    }

    @Override
    public boolean press(Press p) {
        if (p.is(Press.Key.LEFT)) orders.by(-STEP);
        else if (p.is(Press.Key.RIGHT)) orders.by(STEP);
        else if (p.is(Press.Key.A) && !p.again) orders.toggle();
        else return false;
        return true;
    }

    /** Shows what this one plays; null for nothing. */
    void setPlayer(Player p) {
        if (player == p) return;
        if (player != null && there) player.setSurface(null);
        player = p;
        if (p != null && there) p.setSurface(picture.getHolder().getSurface());
        setSize(p == null ? 0 : p.width(), p == null ? 0 : p.height());
    }

    void setSize(int w, int h) {
        if (w == wide && h == high) return;
        wide = w;
        high = h;
        requestLayout();
    }

    void setFit(Fit f) {
        if (fit == f) return;
        fit = f;
        requestLayout();
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        int w = MeasureSpec.getSize(widthSpec), h = MeasureSpec.getSize(heightSpec);
        ViewGroup.LayoutParams p = picture.getLayoutParams();
        p.width = w;
        p.height = h;
        if (wide > 0 && high > 0 && w > 0 && h > 0) {
            double a = (double) w / wide, b = (double) h / high, s = fit == Fit.FILL ? Math.max(a, b) : Math.min(a, b);
            p.width = (int) Math.round(wide * s);
            p.height = (int) Math.round(high * s);
        }
        super.onMeasure(widthSpec, heightSpec);
        picture.measure(MeasureSpec.makeMeasureSpec(p.width, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(p.height, MeasureSpec.EXACTLY));
    }

    @Override
    public void surfaceCreated(SurfaceHolder holder) {
        there = true;
        if (player != null) player.setSurface(holder.getSurface());
    }

    @Override
    public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) {
    }

    @Override
    public void surfaceDestroyed(SurfaceHolder holder) {
        there = false;
        if (player != null) player.setSurface(null);
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        Work.never(dark);
    }
}
