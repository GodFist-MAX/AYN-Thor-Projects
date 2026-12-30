package dev.crossbeat.music;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;

import java.util.Locale;
import java.util.Random;

/** Draws a cover for songs without one. The same album always gets the same picture. */
final class Cover {
    private Cover() {}

    static Bitmap draw(String seed, int size) {
        Random r = new Random(seed.toLowerCase(Locale.ROOT).hashCode() * 31L + 7);
        double hue = r.nextInt(24) * 15, step = 24 + r.nextInt(40);
        int deep = Contrast.hsl(hue + step, 0.62, 0.20), mid = Contrast.hsl(hue + step * 0.4, 0.58, 0.40), light = Contrast.hsl(hue, 0.78, 0.74);
        Bitmap b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
        p.setShader(new LinearGradient(0, 0, size * 0.7f, size, mid, deep, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, size, size, p);
        p.setShader(null);
        p.setColor(light);
        switch (r.nextInt(3)) {
            case 0: bars(c, p, r, size); break;
            case 1: rings(c, p, r, size); break;
            default: steps(c, p, r, size);
        }
        return b;
    }

    /** An equalizer. */
    private static void bars(Canvas c, Paint p, Random r, float s) {
        int n = 5 + r.nextInt(3);
        float w = s * 0.62f / (n * 1.7f - 0.7f), x = s * 0.19f;
        for (int i = 0; i < n; i++) {
            float h = s * (0.16f + 0.46f * r.nextFloat());
            p.setAlpha(150 + r.nextInt(106));
            c.drawRoundRect(x, (s - h) / 2, x + w, (s + h) / 2, w / 2, w / 2, p);
            x += w * 1.7f;
        }
    }

    /** A record that leaves the picture on one side. */
    private static void rings(Canvas c, Paint p, Random r, float s) {
        float x = s * (0.28f + 0.44f * r.nextFloat()), y = s * (0.5f + 0.24f * r.nextFloat()), step = s * 0.085f;
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(step * 0.42f);
        for (int i = 1; i < 7; i++) {
            p.setAlpha(255 - i * 32);
            c.drawCircle(x, y, i * step, p);
        }
        p.setStyle(Paint.Style.FILL);
        p.setAlpha(255);
        c.drawCircle(x, y, step * 0.4f, p);
    }

    /** Round blocks on a grid, like a drum pattern. */
    private static void steps(Canvas c, Paint p, Random r, float s) {
        int n = 4;
        float pad = s * 0.17f, cell = (s - 2 * pad) / n, in = cell * 0.13f;
        RectF f = new RectF();
        for (int y = 0; y < n; y++) {
            for (int x = 0; x < n; x++) {
                p.setAlpha(r.nextInt(3) == 0 ? 255 : 46);
                f.set(pad + x * cell + in, pad + y * cell + in, pad + (x + 1) * cell - in, pad + (y + 1) * cell - in);
                c.drawRoundRect(f, cell * 0.22f, cell * 0.22f, p);
            }
        }
    }
}
