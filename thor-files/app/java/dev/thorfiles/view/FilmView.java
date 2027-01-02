package dev.thorfiles.view;

import android.content.Context;
import android.view.Gravity;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.ViewGroup;
import android.widget.FrameLayout;

/** The picture of a film with its subtitles. */
final class FilmView extends FrameLayout implements SurfaceHolder.Callback {
    enum Fit {
        /** The whole picture. */
        ALL,
        /** As large as the space, with what sticks out cut off. */
        FILL
    }

    final CaptionView captions;
    private final SurfaceView picture;
    private Player player;
    private Fit fit = Fit.ALL;
    private int wide, high;
    private boolean there;

    FilmView(Context c) {
        super(c);
        setBackgroundColor(0xFF000000);
        setClipChildren(true);
        picture = new SurfaceView(c);
        picture.getHolder().addCallback(this);
        addView(picture, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER));
        captions = new CaptionView(c);
        addView(captions, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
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
}
