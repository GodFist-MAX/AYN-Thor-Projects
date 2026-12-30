package dev.crossbeat.music;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Shader;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.View;
import android.widget.Button;

/** One square of a grid: a cover with two lines of text under it. */
final class Tile extends View {
    private static final int EDGE = 10, TEXT = 84;

    private String title = "", sub = "";
    private Bitmap art;
    private boolean lit;
    private final Paint picture = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Matrix fit = new Matrix();

    Tile(Context ctx) {
        super(ctx);
    }

    Tile text(String title, String sub) {
        this.title = title;
        this.sub = sub;
        setContentDescription(Texts.join(title, sub));
        invalidate();
        return this;
    }

    Tile art(Bitmap b) {
        if (b == art) return this;
        art = b;
        picture.setShader(b == null ? null : new BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP));
        invalidate();
        return this;
    }

    void lit(boolean on) {
        if (lit == on) return;
        lit = on;
        invalidate();
    }

    static int height(int width) {
        return width + TEXT;
    }

    @Override
    protected void drawableStateChanged() {
        super.drawableStateChanged();
        invalidate();
    }

    @Override
    protected void onMeasure(int wSpec, int hSpec) {
        int w = MeasureSpec.getSize(wSpec);
        setMeasuredDimension(w, height(w));
    }

    @Override
    protected void onDraw(Canvas c) {
        Tone t = Ui.tone();
        float w = getWidth(), h = getHeight(), size = w - 2 * EDGE;
        if (lit || isPressed()) Ui.round(c, 0, 0, w, h, 26, t.high);
        if (art != null) {
            float s = Math.max(size / art.getWidth(), size / art.getHeight());
            fit.setScale(s, s);
            fit.postTranslate(EDGE + (size - art.getWidth() * s) / 2, EDGE + (size - art.getHeight() * s) / 2);
            picture.getShader().setLocalMatrix(fit);
            c.drawRoundRect(EDGE, EDGE, EDGE + size, EDGE + size, 18, 18, picture);
            Ui.outline(c, EDGE, EDGE, EDGE + size, EDGE + size, 18, 2, Tone.EDGE);
        } else {
            Ui.round(c, EDGE, EDGE, EDGE + size, EDGE + size, 18, t.card);
        }
        TextPaint a = Type.paint(Type.MEDIUM, 28, Tone.TEXT), b = Type.paint(Type.REGULAR, 24, Tone.SOFT);
        float room = size - 8;
        CharSequence one = TextUtils.ellipsize(title, a, room, TextUtils.TruncateAt.END);
        CharSequence two = TextUtils.ellipsize(sub, b, room, TextUtils.TruncateAt.END);
        c.drawText(one, 0, one.length(), EDGE + 4, w + 24, a);
        c.drawText(two, 0, two.length(), EDGE + 4, w + 57, b);
        if (lit) Ui.ring(c, 0, 0, w, h, 26);
    }

    @Override
    public CharSequence getAccessibilityClassName() {
        return Button.class.getName();
    }
}
