package dev.thor.livewallpaper.ui;

import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Shader;

/** The slow ribbon of light behind the deck. It is only a backdrop: text sits on plates above it. */
final class Wave {
    private static final int STEPS = 40;
    private static final float TURN = (float) (Math.PI * 2);

    private final Paint sky = new Paint();
    private final Paint ribbon = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint edge = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final Path crest = new Path();
    private int width;
    private int height;

    Wave() {
        edge.setStyle(Paint.Style.STROKE);
    }

    void draw(Canvas canvas, int w, int h, long elapsedNs) {
        if (w <= 0 || h <= 0) return;
        if (w != width || h != height) resize(w, h);
        canvas.drawColor(Oel.VOID);
        canvas.drawRect(0, 0, w, h, sky);
        float t = elapsedNs / 1e9f;
        band(canvas, h * 0.70f, h * 0.075f, h * 0.17f, 0.55f, t * 0.055f, 0.34f);
        band(canvas, h * 0.62f, h * 0.095f, h * 0.10f, 0.80f, 0.35f - t * 0.040f, 0.30f);
        band(canvas, h * 0.66f, h * 0.060f, h * 0.05f, 1.15f, 0.70f + t * 0.075f, 0.42f);
    }

    private void band(Canvas canvas, float base, float swing, float thick, float waves, float shift, float alpha) {
        path.rewind();
        crest.rewind();
        for (int i = 0; i <= STEPS; i++) {
            float x = i / (float) STEPS;
            float y = top(x, base, swing, waves, shift);
            if (i == 0) {
                path.moveTo(0, y);
                crest.moveTo(0, y);
            } else {
                path.lineTo(x * width, y);
                crest.lineTo(x * width, y);
            }
        }
        for (int i = STEPS; i >= 0; i--) {
            float x = i / (float) STEPS;
            float body = 0.35f + 0.65f * (0.5f + 0.5f * (float) Math.sin(TURN * (x * waves * 0.7f + shift * 1.7f)));
            path.lineTo(x * width, top(x, base, swing, waves, shift) + thick * body);
        }
        path.close();
        ribbon.setAlpha(Math.round(alpha * 255f));
        canvas.drawPath(path, ribbon);
        edge.setStrokeWidth(Math.max(2f, height * 0.0028f));
        edge.setAlpha(Math.round(Math.min(1f, alpha * 1.9f) * 255f));
        canvas.drawPath(crest, edge);
    }

    private static float top(float x, float base, float swing, float waves, float shift) {
        return base + swing * ((float) Math.sin(TURN * (x * waves + shift))
                + 0.45f * (float) Math.sin(TURN * (x * waves * 1.9f - shift * 1.3f)));
    }

    private void resize(int w, int h) {
        width = w;
        height = h;
        int[] colors = {Oel.BLUE, Oel.CYAN, Oel.BLUE, Oel.VIOLET};
        float[] stops = {0f, 0.36f, 0.68f, 1f};
        ribbon.setShader(new LinearGradient(0, 0, w, h * 0.2f, colors, stops, Shader.TileMode.CLAMP));
        edge.setShader(new LinearGradient(0, 0, w, 0, new int[]{Oel.BLUE, Oel.INK, Oel.CYAN, Oel.VIOLET}, stops, Shader.TileMode.CLAMP));
        sky.setShader(new RadialGradient(w * 0.5f, h * 0.72f, w * 0.75f,
                new int[]{0xFF0A2A55, 0xFF051226, Oel.VOID}, new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
    }
}
