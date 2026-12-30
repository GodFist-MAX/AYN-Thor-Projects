package dev.thor.livewallpaper.ui;

import android.content.Context;
import android.graphics.Canvas;

/** Stands in for the library until something is imported. */
final class EmptyView extends Panel {
    /** From the top of the title to the bottom of the button. */
    private static final float TALL = 243f;

    EmptyView(Context context, Brush brush, Runnable onTap) {
        super(context, brush, onTap);
        setContentDescription("No wallpapers yet. Import one.");
    }

    @Override
    protected void drawPlate(Canvas canvas) {
        brush.glass(canvas, plate, radius(), u);
        brush.outline(canvas, plate, radius(), 2f * u, Oel.EDGE);
        // Three lines, smaller where the library has little height.
        float k = Math.min(u, (plate.height() - 48f * u) / TALL);
        String title = "NO WALLPAPERS YET";
        float pitch = 9f * k;
        float cx = plate.centerX();
        float y = plate.centerY() - TALL / 2f * k;
        brush.dots(canvas, title, cx - brush.dotText(title).width(pitch) / 2f, y, pitch, Oel.CYAN);
        float line = y + 128f * k;
        brush.textCentered(canvas, "Import an .lkd, a GIF, pictures or a video", cx, line, plate.width() - 60f * u, 38f * k,
                Brush.PLAIN, Oel.INK);
        String press = "to import";
        float width = brush.measure(press, 40f * k, Brush.HEAVY) + 78f * k;
        brush.cap(canvas, cx - width / 2f + 31f * k, line + 84f * k, 31f * k, "X", false);
        brush.text(canvas, press, cx - width / 2f + 78f * k, brush.middle(line + 84f * k, 40f * k, Brush.HEAVY), width, 40f * k,
                Brush.HEAVY, Oel.INK);
    }
}
