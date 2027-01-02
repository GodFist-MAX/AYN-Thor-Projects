package dev.thorfiles.view;

import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Shader;

import dev.thorfiles.ui.Drawn;
import dev.thorfiles.ui.Icon;
import dev.thorfiles.ui.Kit;

/** A square picture with round corners, or an icon in its place. */
final class CoverView extends Drawn {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Matrix matrix = new Matrix();
    private final Icon icon;
    private final int color;
    private Bitmap picture;
    private BitmapShader shader;

    CoverView(Kit k, Icon icon, int color) {
        super(k, 18);
        this.icon = icon;
        this.color = color;
    }

    void picture(Bitmap b) {
        if (b == picture) return;
        picture = b;
        shader = b == null ? null : new BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
        invalidate();
    }

    @Override
    protected void onMeasure(int w, int h) {
        int a = MeasureSpec.getMode(w) == MeasureSpec.UNSPECIFIED ? Integer.MAX_VALUE : MeasureSpec.getSize(w);
        int b = MeasureSpec.getMode(h) == MeasureSpec.UNSPECIFIED ? Integer.MAX_VALUE : MeasureSpec.getSize(h);
        int side = Math.min(a, b) == Integer.MAX_VALUE ? k.dp(240) : Math.min(a, b);
        setMeasuredDimension(side, side);
    }

    @Override
    protected void onDraw(Canvas c) {
        int w = getWidth(), h = getHeight();
        if (picture == null) {
            box(c, 0, 0, w, h, radius(), look.tint(color));
            float s = w * 0.42f;
            icon.draw(c, (w - s) / 2, (h - s) / 2, s, look.onTint(color));
            return;
        }
        float s = Math.max((float) w / picture.getWidth(), (float) h / picture.getHeight());
        matrix.setScale(s, s);
        matrix.postTranslate((w - picture.getWidth() * s) / 2, (h - picture.getHeight() * s) / 2);
        shader.setLocalMatrix(matrix);
        paint.setShader(shader);
        c.drawRoundRect(0, 0, w, h, radius(), radius(), paint);
    }
}
