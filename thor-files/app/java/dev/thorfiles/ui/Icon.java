package dev.thorfiles.ui;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;

/** A sign drawn in one color: lines, and parts that are filled. Its text is an SVG path on a field of 24 by 24. */
public final class Icon {
    private static final float FIELD = 24, WIDTH = 1.8f;
    private static final Paint LINES = new Paint(Paint.ANTI_ALIAS_FLAG), FILLS = new Paint(Paint.ANTI_ALIAS_FLAG);

    static {
        LINES.setStyle(Paint.Style.STROKE);
        LINES.setStrokeWidth(WIDTH);
        LINES.setStrokeCap(Paint.Cap.ROUND);
        LINES.setStrokeJoin(Paint.Join.ROUND);
    }

    private final String lines, fills;
    private Path line, fill;

    /** Either text can be empty. */
    public Icon(String lines, String fills) {
        this.lines = lines;
        this.fills = fills;
    }

    public Icon(String lines) {
        this(lines, "");
    }

    /** Only on the main thread. */
    public void draw(Canvas c, float left, float top, float size, int color) {
        if (line == null) {
            line = PathText.read(lines);
            fill = PathText.read(fills);
        }
        int state = c.save();
        c.translate(left, top);
        c.scale(size / FIELD, size / FIELD);
        if (!fills.isEmpty()) {
            FILLS.setColor(color);
            c.drawPath(fill, FILLS);
        }
        if (!lines.isEmpty()) {
            LINES.setColor(color);
            c.drawPath(line, LINES);
        }
        c.restoreToCount(state);
    }
}
