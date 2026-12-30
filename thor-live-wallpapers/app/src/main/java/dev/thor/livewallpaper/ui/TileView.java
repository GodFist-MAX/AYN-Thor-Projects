package dev.thor.livewallpaper.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Path;
import android.graphics.RectF;

import dev.thor.lkd.Fit;
import dev.thor.livewallpaper.Assignments.Target;
import dev.thor.livewallpaper.Filmstrip;
import dev.thor.livewallpaper.Library;

import java.util.List;
import java.util.Locale;

/** One wallpaper in the library: the moving picture, its name, and the screens it is on. */
final class TileView extends Panel {
    static final float WIDTH = 376f;
    static final float HEIGHT = 280f;
    private static final float GLASS = 188f;

    private final RectF glass = new RectF();
    private final RectF chip = new RectF();
    private final Path corners = new Path();
    final Library.Item item;
    private final String facts;
    private List<Target> places = List.of();
    private Filmstrip strip;
    private boolean broken;
    private boolean chosen;
    private long elapsedNs;
    private int fps = 16;

    TileView(Context context, Brush brush, Library.Item item, Runnable onTap) {
        super(context, brush, onTap);
        this.item = item;
        facts = facts(item);
    }

    /** @param chosen the buttons act on this wallpaper, even while the cursor is somewhere else */
    void show(boolean chosen, boolean cursor, List<Target> places, Filmstrip strip, boolean broken, int fps) {
        this.chosen = chosen;
        this.places = places;
        this.strip = strip;
        this.broken = broken;
        this.fps = fps;
        setCursor(cursor);
        setContentDescription(describe());
        invalidate();
    }

    boolean moves() {
        return strip != null && strip.moves();
    }

    void tick(long elapsedNs) {
        this.elapsedNs = elapsedNs;
        if (moves()) invalidate();
    }

    @Override
    protected void drawPlate(Canvas canvas) {
        boolean lit = hasCursor();
        float r = radius();
        glass.set(plate.left, plate.top, plate.right, plate.top + GLASS * u);
        brush.fill(canvas, plate, r, lit ? Oel.CYAN : chosen ? Oel.PLATE_LIT : Oel.PLATE);
        corners.rewind();
        corners.addRoundRect(glass, new float[]{r, r, r, r, 0, 0, 0, 0}, Path.Direction.CW);
        canvas.save();
        canvas.clipPath(corners);
        brush.glass(canvas, glass, 0, u);
        if (strip != null) {
            brush.spill(canvas, strip.glow(elapsedNs, fps), glass, 0.45f);
            // All of it in its own shape, so the library shows what each wallpaper is.
            brush.picture(canvas, strip, glass, Fit.Crop.FIT, Fit.Scale.LETTERBOX, elapsedNs, fps);
        }
        canvas.restore();
        if (strip == null) {
            brush.icon(canvas, broken ? Icon.WARNING : iconOf(item), glass.centerX(), glass.centerY(), 64f * u,
                    broken ? Oel.AMBER : Oel.SOFT);
        }
        if (!lit) brush.outline(canvas, plate, r, (chosen ? 5f : 2f) * u, chosen ? Oel.CYAN : Oel.EDGE);
        drawPlaces(canvas);

        float x = plate.left + 18f * u;
        float room = plate.width() - 36f * u;
        brush.text(canvas, item.name, x, glass.bottom + 40f * u, room, 36f * u, Brush.HEAVY, lit ? Oel.NIGHT : Oel.INK);
        float badge = brush.text(canvas, item.badge(), x, glass.bottom + 77f * u, room, 29f * u, Brush.HEAVY, lit ? Oel.NIGHT : Oel.CYAN);
        brush.text(canvas, facts, x + badge + 14f * u, glass.bottom + 77f * u, room - badge - 14f * u, 29f * u, Brush.PLAIN,
                lit ? Oel.NIGHT : Oel.SOFT);
    }

    /** A solid tag for every screen this wallpaper is on, so a bright clip cannot hide it. */
    private void drawPlaces(Canvas canvas) {
        float x = glass.left + 12f * u;
        for (Target place : places) {
            String name = Deck.nameOf(place).toUpperCase(Locale.ROOT);
            float sign = Brush.thorSignWidth(32f * u);
            float width = brush.measure(name, 28f * u, Brush.HEAVY) + sign + 34f * u;
            chip.set(x, glass.top + 12f * u, x + width, glass.top + 60f * u);
            brush.plate(canvas, chip, 12f * u, u, Oel.NIGHT, Oel.INK);
            brush.thorSign(canvas, chip.left + 12f * u, chip.centerY() - 16f * u, 32f * u, place, Oel.CYAN);
            brush.text(canvas, name, chip.left + sign + 22f * u, brush.middle(chip.centerY(), 28f * u, Brush.HEAVY), width,
                    28f * u, Brush.HEAVY, Oel.INK);
            x += width + 8f * u;
        }
    }

    private String describe() {
        StringBuilder out = new StringBuilder(item.name).append(", ").append(item.badge()).append(' ').append(facts);
        for (Target place : places) out.append(", on ").append(Deck.nameOf(place));
        if (broken) out.append(", no preview");
        return out.toString();
    }

    static Icon iconOf(Library.Item item) {
        return switch (item.kind) {
            case STILL, SEQUENCE -> Icon.PICTURES;
            case LKD, GIF, VIDEO -> Icon.THOR;
        };
    }

    static String facts(Library.Item item) {
        String size = item.width > 0 ? item.width + "×" + item.height : "";
        return switch (item.kind) {
            case LKD -> item.frames > 1 ? size + " · " + item.frames + " frames" : size + " · still";
            case GIF -> size + String.format(Locale.US, " · %.1f s", item.durationMs / 1000f);
            case STILL, SEQUENCE, VIDEO -> size;
        };
    }
}
