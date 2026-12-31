package dev.thor.livewallpaper.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.RectF;

/** Says whether Android is using this app as the wallpaper. If it is not, this is the button that starts it. */
final class StatusChip extends Panel {
    private final RectF lamp = new RectF();
    private boolean live;

    StatusChip(Context context, Brush brush, Runnable onTap) {
        super(context, brush, onTap);
    }

    void show(boolean live, boolean cursor) {
        this.live = live;
        setCursor(cursor);
        setContentDescription(live ? "Live wallpaper is on" : "Set as live wallpaper");
        invalidate();
    }

    @Override
    protected float radius() {
        return 20f * u;
    }

    @Override
    protected void drawPlate(Canvas canvas) {
        float cy = plate.centerY();
        if (!live) {
            brush.plate(canvas, plate, radius(), u, Oel.AMBER, Oel.AMBER);
            brush.textCentered(canvas, "SET AS WALLPAPER", plate.centerX(), cy, plate.width() - 24f * u, 34f * u, Brush.HEAVY, Oel.NIGHT);
            return;
        }
        brush.plate(canvas, plate, radius(), u, Oel.PLATE, Oel.EDGE);
        float pitch = 6.4f * u;
        float width = brush.dotText("LIVE").width(pitch);
        float x = plate.centerX() - (width + 44f * u) / 2f;
        lamp.set(x, cy - 12f * u, x + 24f * u, cy + 12f * u);
        brush.fill(canvas, lamp, 12f * u, Oel.CYAN);
        brush.dots(canvas, "LIVE", x + 44f * u, cy - DotText.height(pitch) / 2f, pitch, Oel.INK);
    }
}
