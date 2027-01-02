package dev.thorfiles.view;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;

import dev.thorfiles.ui.Kit;

/** All of a picture in small, with a frame around what shows of it. One finger moves the frame, two make it larger or smaller. */
final class PhotoMap extends View {
    private static final int SHADE = 0x99000000;

    private final Kit k;
    private final PhotoView of;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF all = new RectF();
    private final ScaleGestureDetector fingers;
    private boolean two;

    PhotoMap(Kit k, PhotoView of) {
        super(k.context);
        this.k = k;
        this.of = of;
        setContentDescription("The part of the picture that shows");
        fingers = new ScaleGestureDetector(k.context, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override
            public boolean onScale(ScaleGestureDetector d) {
                of.zoomAt(of.zoom * d.getScaleFactor(), of.getWidth() / 2f, of.getHeight() / 2f);
                return true;
            }
        });
        fingers.setQuickScaleEnabled(false);
    }

    @Override
    protected void onDraw(Canvas c) {
        float shape = of.shape(), w = getWidth(), h = getHeight(), m = k.dp(6);
        if (shape == 0) return;
        float pw = Math.min(w - 2 * m, (h - 2 * m) * shape), ph = pw / shape;
        all.set((w - pw) / 2, (h - ph) / 2, (w + pw) / 2, (h + ph) / 2);
        of.small(c, all);
        float[] a = of.area();
        float l = all.left + a[0] * pw, t = all.top + a[1] * ph, r = all.left + a[2] * pw, b = all.top + a[3] * ph;
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(SHADE);
        c.drawRect(all.left, all.top, all.right, t, paint);
        c.drawRect(all.left, b, all.right, all.bottom, paint);
        c.drawRect(all.left, t, l, b, paint);
        c.drawRect(r, t, all.right, b, paint);
        float thick = k.dp(2);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(2 * thick);
        paint.setColor(0xFF000000);
        c.drawRect(l, t, r, b, paint);
        paint.setStrokeWidth(thick);
        paint.setColor(0xFFFFFFFF);
        c.drawRect(l, t, r, b, paint);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        fingers.onTouchEvent(e);
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                two = false;
                getParent().requestDisallowInterceptTouchEvent(true);
                break;
            case MotionEvent.ACTION_POINTER_DOWN:
                two = true;
                break;
            case MotionEvent.ACTION_MOVE:
                break;
            default:
                return true;
        }
        if (!two && !all.isEmpty()) of.middle((e.getX() - all.left) / all.width(), (e.getY() - all.top) / all.height());
        return true;
    }
}
