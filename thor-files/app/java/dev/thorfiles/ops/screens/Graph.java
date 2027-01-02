package dev.thorfiles.ops.screens;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;

import dev.thorfiles.ui.Drawn;
import dev.thorfiles.ui.Kit;
import dev.thorfiles.ui.Texts;
import dev.thorfiles.ui.Type;
import dev.thorfiles.ui.Words;

/** How fast a job was over the last minute. */
final class Graph extends Drawn {
    /** The speeds of one job, the newest last. */
    static final class Speeds {
        private static final int MOST = 120;
        private static final long EVERY = 500;
        private final float[] values = new float[MOST];
        private int count;
        private long last;

        void add(long now, double value) {
            if (now - last < EVERY) return;
            last = now;
            if (count == MOST) System.arraycopy(values, 1, values, 0, --count);
            values[count++] = (float) value;
        }
    }

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final Words top;
    private Speeds speeds;

    Graph(Kit k) {
        super(k, 12);
        top = new Words(Type.NOTE.paint(k.context, 0), 1, false);
        paint.setStrokeJoin(Paint.Join.ROUND);
    }

    void set(Speeds s) {
        speeds = s;
        invalidate();
    }

    @Override
    protected void onMeasure(int w, int h) {
        setMeasuredDimension(resolveSize(k.dp(300), w), resolveSize(k.dp(50) + Math.round(top.lineHeight()), h));
    }

    @Override
    protected void onDraw(Canvas c) {
        int w = getWidth(), h = getHeight();
        box(c, 0, 0, w, h, radius(), k.fill);
        if (speeds == null || speeds.count < 2) return;
        float most = 1;
        for (int i = 0; i < speeds.count; i++) most = Math.max(most, speeds.values[i]);
        top.set("up to " + Texts.size((long) most) + " a second");
        top.fit(w - k.dp(20));
        float ceiling = top.height() + k.dp(12), floor = h - k.dp(8), step = (w - k.dp(20f)) / (Speeds.MOST - 1f), x = w - k.dp(10) - step * (speeds.count - 1);
        path.rewind();
        float left = x;
        for (int i = 0; i < speeds.count; i++, x += step) {
            float y = floor - (floor - ceiling) * speeds.values[i] / most;
            if (i == 0) path.moveTo(x, y);
            else path.lineTo(x, y);
        }
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(k.dp(2.5));
        paint.setColor(k.accent);
        c.drawPath(path, paint);
        path.lineTo(x - step, floor);
        path.lineTo(left, floor);
        path.close();
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(k.accent & 0xffffff | 0x30000000);
        c.drawPath(path, paint);
        top.draw(c, k.dp(10), k.dp(6), look.dim);
    }
}
