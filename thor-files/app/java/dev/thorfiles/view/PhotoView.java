package dev.thorfiles.view;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.view.animation.DecelerateInterpolator;

import dev.thorfiles.fs.StopSwitch;
import dev.thorfiles.ui.Kit;
import dev.thorfiles.ui.Press;
import dev.thorfiles.ui.Work;

/** One picture as large as the display, with the ones before and after it to its sides. */
final class PhotoView extends PanView {
    interface Host {
        /** The one that shows, or the one so many places beside it. Null while it is being read. */
        Photo photo(int by);

        /** What is known of it until then, or null. */
        Bitmap small(int by);

        boolean has(int by);

        /** The user wants the one before or the next one. */
        void step(int by);

        /** Another part of it shows, or it is larger or smaller now. */
        void moved();
    }

    /** From so many pixels of the display for each of the picture, they are squares and not blurred. */
    private static final float SQUARES = 3;
    private static final int TIME = 240, FADE = 600;
    /** Neither light nor dark, so that both can be seen on it. */
    private static final int CHECK_A = 0xFF8C8C8C, CHECK_B = 0xFF787878;

    private final Host host;
    private final Paint picture = new Paint(Paint.FILTER_BITMAP_FLAG), checks = new Paint(), back = new Paint();
    private final Matrix m = new Matrix(), part = new Matrix();
    private final RectF box = new RectF();
    /** The size of the one that shows, turned as the user wants it. 0 while it is unknown. */
    private float w, h;
    private Photo shown;
    /** How far the finger has pulled it aside. */
    private float pull;
    private ValueAnimator pulling, fading;
    private Photo.Piece piece;
    private StopSwitch sharpening;
    private Photo old;
    private float clear = 1;
    private boolean paused;
    /** Whether one picture after the other shows by itself. */
    boolean shows;

    PhotoView(Kit k, Host host) {
        super(k);
        this.host = host;
        setContentDescription("The picture");
        int c = k.dp(9);
        Bitmap b = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888);
        b.setPixels(new int[] {CHECK_A, CHECK_B, CHECK_B, CHECK_A}, 0, 2, 0, 0, 2, 2);
        BitmapShader s = new BitmapShader(b, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT);
        Matrix large = new Matrix();
        large.setScale(c, c);
        s.setLocalMatrix(large);
        checks.setShader(s);
    }

    /** The color around the pictures. */
    void around(int color) {
        back.setColor(color);
        setBackgroundColor(color);
    }

    // What shows.

    /** So large that all of it can be seen. What is very small gets larger, but stays sharp. */
    private float fit(float w, float h, boolean drawn) {
        float s = Math.min(getWidth() / w, getHeight() / h);
        if (drawn || s <= SQUARES) return s;
        return (float) Math.floor(Math.min(s, Math.max(4, 0.4 * getHeight() / Math.max(w, h))));
    }

    /** The size at which all of it can be seen. */
    float fit() {
        return w == 0 ? 1 : fit(w, h, shown.drawn());
    }

    private static float wide(Photo p) {
        return (p.turn & 1) == 0 ? p.width : p.height;
    }

    private static float high(Photo p) {
        return (p.turn & 1) == 0 ? p.height : p.width;
    }

    /** Another one is the one to show, or it has been read now. */
    void news(boolean other) {
        Photo p = host.photo(0);
        boolean has = p != null && p.problem == null;
        if (!other && shown == p && has && w == wide(p)) {
            invalidate();
            return;
        }
        if (shown != null && shown != p) {
            if (shown.film != null) shown.film.stop();
            shown.away();
        }
        shown = has ? p : null;
        w = has ? wide(p) : 0;
        h = has ? high(p) : 0;
        blunt();
        stop();
        x = y = 0;
        zoom = getWidth() > 0 ? fit() : 1;
        if (has && p.film != null) {
            p.film.setCallback(this);
            if (!paused) p.film.start();
        }
        news();
    }

    private void blunt() {
        if (sharpening != null) sharpening.stop();
        sharpening = null;
        piece = null;
    }

    /** Turns it to the right. */
    void turn() {
        if (shown == null) return;
        shown.turn = shown.turn + 1 & 3;
        w = wide(shown);
        h = high(shown);
        blunt();
        stop();
        x = y = 0;
        zoom = fit();
        news();
    }

    /** It moves by itself, like a GIF. */
    boolean moves() {
        return shown != null && shown.film != null;
    }

    boolean paused() {
        return paused;
    }

    void pause(boolean on) {
        paused = on;
        if (!moves()) return;
        if (on) shown.film.stop();
        else shown.film.start();
    }

    @Override
    protected boolean verifyDrawable(Drawable d) {
        return shown != null && shown.film == d || super.verifyDrawable(d);
    }

    @Override
    float wide() {
        return w * zoom;
    }

    @Override
    float high() {
        return h * zoom;
    }

    @Override
    float least() {
        return Math.min(1, fit());
    }

    @Override
    float most() {
        return Math.max(4, 8 * fit());
    }

    boolean whole() {
        return Math.abs(zoom - fit()) < fit() * 0.02f;
    }

    @Override
    void doubleTap(float px, float py) {
        if (w == 0) return;
        float f = fit(), to = Math.max(f * 2.5f, Math.min(1, f * 4));
        // A long strip gets large enough to be read.
        if (Math.max(getWidth() / w, getHeight() / h) > f * 2.5f) to = Math.max(to, 1);
        zoomSlowly(whole() ? to : f, px, py);
    }

    /** All of it, or each of its pixels as one of the display. */
    void other() {
        if (w == 0) return;
        zoomSlowly(!whole() ? fit() : Math.abs(fit() - 1) < 0.02f ? 2 : 1, getWidth() / 2f, getHeight() / 2f);
    }

    /** The part that shows: left, top, right and bottom, each from 0 to 1. */
    float[] area() {
        if (w == 0) return new float[] {0, 0, 1, 1};
        return new float[] {x / wide(), y / high(), Math.min(1, (x + getWidth()) / wide()), Math.min(1, (y + getHeight()) / high())};
    }

    /** Brings this place, from 0 to 1, into the middle. */
    void middle(float px, float py) {
        stop();
        moveTo(px * wide() - getWidth() / 2f, py * high() - getHeight() / 2f);
    }

    @Override
    protected void onSizeChanged(int nw, int nh, int ow, int oh) {
        super.onSizeChanged(nw, nh, ow, oh);
        if (w == 0) return;
        float before = ow == 0 ? 0 : Math.min(ow / w, oh / h);
        float cx = ow == 0 ? 0.5f : (x + Math.min(ow, wide()) / 2) / wide(), cy = ow == 0 ? 0.5f : (y + Math.min(oh, high()) / 2) / high();
        stop();
        if (ow == 0 || zoom <= before * 1.02f) zoom = fit();
        zoom = Math.max(least(), Math.min(most(), zoom));
        x = cx * wide() - nw / 2f;
        y = cy * high() - nh / 2f;
        hold();
        news();
    }

    @Override
    void moved() {
        host.moved();
    }

    // Sharp when it is large.

    @Override
    void settled() {
        if (shown == null || shown.bitmap == null || w == 0) return;
        float has = shown.bitmap.getWidth() / (float) shown.width, need = shown.drawn() ? zoom : Math.min(1, zoom);
        if (need <= has * 1.03f) {
            blunt();
            return;
        }
        float mx = getWidth() * 0.1f, my = getHeight() * 0.1f;
        float[] see = {Math.max(0, (x - mx) / zoom), Math.max(0, (y - my) / zoom), Math.min(w, (x + getWidth() + mx) / zoom), Math.min(h, (y + getHeight() + my) / zoom)};
        float[] area = Upright.stored(Upright.turned(1, shown.turn), shown.width, shown.height, see);
        if (sharpening != null) sharpening.stop();
        Photo of = shown;
        float z = zoom;
        sharpening = Work.run(stop -> of.piece(area, z, stop), p -> {
            sharpening = null;
            if (of != shown || p == null) return;
            piece = p;
            invalidate();
        }, e -> sharpening = null);
    }

    // To the one before and to the next one.

    private float way() {
        return getWidth() + k.dp(24);
    }

    /** It comes in from the side: 1 from the right, -1 from the left. */
    void slide(int by) {
        pull = by * way() + (pulling != null && pulling.isRunning() ? 0 : pull);
        settle();
    }

    private void settle() {
        if (pulling != null) pulling.cancel();
        pulling = ValueAnimator.ofFloat(pull, 0);
        pulling.setDuration(TIME);
        pulling.setInterpolator(new DecelerateInterpolator(1.6f));
        pulling.addUpdateListener(a -> {
            pull = (float) a.getAnimatedValue();
            invalidate();
        });
        pulling.start();
    }

    /** It comes up slowly over this one, which showed until now. */
    void fade(Photo from) {
        old = from;
        clear = 0;
        if (fading != null) fading.cancel();
        fading = ValueAnimator.ofFloat(0, 1);
        fading.setDuration(FADE);
        fading.addUpdateListener(a -> {
            clear = (float) a.getAnimatedValue();
            invalidate();
        });
        fading.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator a) {
                old = null;
                clear = 1;
                invalidate();
            }
        });
        fading.start();
    }

    @Override
    void drag(float dx, float dy) {
        if (pull != 0) {
            float to = pull - dx * (host.has(pull > 0 ? -1 : 1) ? 1 : 0.35f);
            if (to == 0 || to > 0 == pull > 0) {
                pull = to;
                invalidate();
                return;
            }
            dx = -to;
            pull = 0;
            invalidate();
        }
        float rest = x + dx < 0 ? x + dx : x + dx > mostX() ? x + dx - mostX() : 0;
        super.drag(dx, dy);
        if (rest == 0 || Math.abs(dx) < Math.abs(dy)) return;
        if (pulling != null) pulling.cancel();
        pull = -rest;
        invalidate();
    }

    @Override
    void fling(float vx, float vy) {
        if (pull == 0) {
            super.fling(vx, vy);
            return;
        }
        int by = pull > 0 ? -1 : 1;
        if (vx * by > k.dp(300) && host.has(by)) leave(by);
        else if (vx * by < -k.dp(300)) settle();
    }

    @Override
    void released() {
        if (pull == 0 || pulling != null && pulling.isRunning()) return;
        int by = pull > 0 ? -1 : 1;
        if (Math.abs(pull) > getWidth() * 0.3f && host.has(by)) leave(by);
        else settle();
    }

    private void leave(int by) {
        if (pulling != null) pulling.cancel();
        host.step(by);
    }

    // Drawing.

    @Override
    protected void onDraw(Canvas c) {
        int all = 0;
        if (old != null && clear < 1) {
            draw(c, old, null, 0);
            all = c.saveLayerAlpha(0, 0, getWidth(), getHeight(), Math.round(255 * clear));
            c.drawPaint(back);
        }
        draw(c, 0);
        if (pull > 0) draw(c, -1);
        if (pull < 0) draw(c, 1);
        if (all != 0) c.restoreToCount(all);
        bars(c);
    }

    private void draw(Canvas c, int by) {
        if (!host.has(by)) return;
        Photo p = host.photo(by);
        draw(c, p, p == null ? host.small(by) : null, pull + by * way());
    }

    private void draw(Canvas c, Photo p, Bitmap small, float aside) {
        if (p != null && p.problem == null) {
            boolean main = p == shown;
            float pw = wide(p), ph = high(p), z = main ? zoom : fit(pw, ph, p.drawn());
            float l = main ? left() - x : (getWidth() - pw * z) / 2, t = main ? top() - y : (getHeight() - ph * z) / 2;
            box.set(l + aside, t, l + aside + pw * z, t + ph * z);
            if (box.right < 0 || box.left > getWidth()) return;
            paint(c, p, box, z);
            if (!main || piece == null) return;
            part.set(m);
            part.preConcat(matrix(piece.lie, piece.width, piece.height));
            part.preTranslate(piece.in.left, piece.in.top);
            part.preScale(piece.in.width() / piece.bitmap.getWidth(), piece.in.height() / piece.bitmap.getHeight());
            picture.setFilterBitmap(z < SQUARES || p.drawn() || piece.bitmap.getWidth() < piece.in.width() * 0.9f);
            if (p.clear()) {
                // It lies over the blurred one, which must not show through.
                part.mapRect(box, new RectF(0, 0, piece.bitmap.getWidth(), piece.bitmap.getHeight()));
                checks(c, l + aside, t, box);
            }
            c.drawBitmap(piece.bitmap, part, picture);
        } else if (small != null) {
            float w = small.getWidth(), h = small.getHeight(), z = Math.max(w, h) < 128 ? fit(w, h, false) : Math.min(getWidth() / w, getHeight() / h);
            box.set((getWidth() - w * z) / 2 + aside, (getHeight() - h * z) / 2, (getWidth() + w * z) / 2 + aside, (getHeight() + h * z) / 2);
            picture.setFilterBitmap(true);
            c.drawBitmap(small, null, box, picture);
        }
    }

    private static Matrix matrix(int lie, float w, float h) {
        Matrix m = new Matrix();
        m.setValues(Upright.matrix(lie, w, h));
        return m;
    }

    /** The picture itself. Leaves the way from its own pixels to the display in m. */
    private void paint(Canvas c, Photo p, RectF to, float z) {
        m.setTranslate(to.left, to.top);
        m.preScale(to.width() / wide(p), to.height() / high(p));
        m.preConcat(matrix(Upright.turned(1, p.turn), p.width, p.height));
        if (p.clear()) checks(c, to.left, to.top, to);
        if (p.film != null) {
            int save = c.save();
            c.concat(m);
            p.film.setBounds(0, 0, p.width, p.height);
            p.film.setFilterBitmap(z < SQUARES);
            p.film.draw(c);
            c.restoreToCount(save);
            return;
        }
        part.set(m);
        part.preScale(p.width / (float) p.bitmap.getWidth(), p.height / (float) p.bitmap.getHeight());
        picture.setFilterBitmap(z < SQUARES || p.drawn() || p.bitmap.getWidth() < p.width);
        c.drawBitmap(p.bitmap, part, picture);
    }

    private void checks(Canvas c, float l, float t, RectF where) {
        int save = c.save();
        c.translate(l, t);
        c.drawRect(where.left - l, where.top - t, where.right - l, where.bottom - t, checks);
        c.restoreToCount(save);
    }

    /** All of it in small, for another view. */
    void small(Canvas c, RectF to) {
        if (shown != null) paint(c, shown, to, 0);
    }

    /** Its width for each of its height, or 0 while there is none. */
    float shape() {
        return w == 0 ? 0 : w / h;
    }

    // The controller.

    @Override
    public String hint() {
        return shows ? "End the slide show" : whole() ? "Larger" : zoom < fit() ? "Enlarge" : "Whole picture";
    }

    @Override
    public boolean press(Press p) {
        if (p.second) return false;
        switch (p.key) {
            case A:
                if (!p.again) doubleTap(getWidth() / 2f, h > 3 * w ? 0 : getHeight() / 2f);
                return true;
            case LEFT:
            case RIGHT:
                if (mostX() > 1 && step(p.key)) return true;
                // While it is large, holding the button ends at its edge.
                if (mostX() <= 1 || !p.again) host.step(p.key == Press.Key.LEFT ? -1 : 1);
                return true;
            case UP:
            case DOWN:
                return mostY() > 1 && step(p.key);
            default:
                return false;
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        if (pulling != null) pulling.cancel();
        if (fading != null) fading.cancel();
        blunt();
        if (moves()) shown.film.stop();
    }
}
