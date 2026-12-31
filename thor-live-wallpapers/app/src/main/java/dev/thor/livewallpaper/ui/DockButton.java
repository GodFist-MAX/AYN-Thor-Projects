package dev.thor.livewallpaper.ui;

import android.content.Context;
import android.graphics.Canvas;

/** A large button that also says which controller button does the same thing. */
final class DockButton extends Panel {
    private String cap = "";
    private String label = "";
    private boolean main;

    DockButton(Context context, Brush brush, Runnable onTap) {
        super(context, brush, onTap);
    }

    /**
     * @param cap the controller button, or nothing while none does this
     * @param main the filled button, for the thing you most likely want next
     */
    void show(String cap, String label, boolean main, boolean cursor) {
        this.cap = cap;
        this.label = label;
        this.main = main;
        setCursor(cursor);
        setContentDescription(label);
        invalidate();
    }

    @Override
    protected float radius() {
        return 28f * u;
    }

    @Override
    protected void drawPlate(Canvas canvas) {
        int back = main ? Oel.CYAN : hasCursor() ? Oel.PLATE_LIT : Oel.PLATE;
        brush.plate(canvas, plate, radius(), u, back, main ? Oel.CYAN : Oel.EDGE);
        float cy = plate.centerY();
        float size = 38f * u;
        float capSize = 62f * u;
        boolean round = cap.length() == 1;
        float capWidth = cap.isEmpty() ? 0 : round ? capSize : brush.pillWidth(cap, capSize * 0.8f);
        float gap = cap.isEmpty() || label.isEmpty() ? 0 : 16f * u;
        float room = plate.width() - capWidth - gap - 28f * u;
        float width = Math.min(room, brush.measure(label, size, Brush.HEAVY));
        float x = plate.centerX() - (capWidth + gap + width) / 2f;
        if (round) brush.cap(canvas, x + capSize / 2f, cy, capSize / 2f, cap, main);
        else if (!cap.isEmpty()) brush.pill(canvas, x, cy, capSize * 0.8f, cap);
        brush.text(canvas, label, x + capWidth + gap, brush.middle(cy, size, Brush.HEAVY), width + 1f, size, Brush.HEAVY,
                main ? Oel.NIGHT : Oel.INK);
    }
}
