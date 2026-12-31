package dev.thor.livewallpaper.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.RectF;

import dev.thor.livewallpaper.Assignments;
import dev.thor.livewallpaper.Assignments.Target;
import dev.thor.livewallpaper.Filmstrip;
import dev.thor.livewallpaper.Library;

import java.util.Locale;

/** A tab for one target. It shows what that screen has on it right now. */
final class TargetCard extends Panel {
    static final float HEIGHT = 178f;

    final Target target;
    private final RectF top = new RectF();
    private final RectF bottom = new RectF();
    private Deck deck;
    private Filmstrip topStrip;
    private Filmstrip bottomStrip;
    private String playing = "";
    private String note = "";
    private boolean warn;
    private boolean raised;
    private boolean chosen;
    private long elapsedNs;

    TargetCard(Context context, Brush brush, Target target, Runnable onTap) {
        super(context, brush, onTap);
        this.target = target;
    }

    void show(Deck deck, Filmstrip topStrip, Filmstrip bottomStrip) {
        this.deck = deck;
        this.topStrip = topStrip;
        this.bottomStrip = bottomStrip;
        chosen = deck.target() == target;
        Library.Item item = item();
        boolean span = deck.assigned().span();
        if (item != null) playing = item.name;
        else playing = target == Target.SPAN ? "Off" : "Empty";
        warn = false;
        note = span && target != Target.SPAN ? "via Span" : "";
        if (target != Target.TOP && item != null && deck.live() && !deck.playsOn(Assignments.DISPLAY_BOTTOM)) {
            note = "not started yet";
            warn = true;
        }
        setCursor(deck.zone() == Deck.Zone.SCREENS && chosen && deck.mode() == Deck.Mode.BROWSE);
        setContentDescription(Deck.nameOf(target) + (chosen ? ", chosen" : "") + ": " + playing
                + (note.isEmpty() ? "" : ", " + note));
        invalidate();
    }

    boolean hasNote() {
        return !note.isEmpty();
    }

    /** Leaves room for a note under the name. All three cards do it together, so their names stay in line. */
    void raise(boolean raised) {
        this.raised = raised;
    }

    boolean moves() {
        return item() != null && (topStrip != null && topStrip.moves() || bottomStrip != null && bottomStrip.moves());
    }

    void tick(long elapsedNs) {
        this.elapsedNs = elapsedNs;
        if (moves()) invalidate();
    }

    private Library.Item item() {
        if (deck == null) return null;
        return switch (target) {
            case TOP -> deck.on(Assignments.DISPLAY_TOP).item();
            case BOTTOM -> deck.on(Assignments.DISPLAY_BOTTOM).item();
            case SPAN -> deck.assigned().span() ? deck.on(Assignments.DISPLAY_TOP).item() : null;
        };
    }

    @Override
    protected void drawPlate(Canvas canvas) {
        if (deck == null) return;
        brush.plate(canvas, plate, radius(), u, chosen ? Oel.PLATE_LIT : Oel.PLATE, chosen ? Oel.CYAN : Oel.EDGE);
        float x = plate.left + 16f * u;
        float y = plate.top + 17f * u;
        top.set(x, y, x + 126f * u, y + 71f * u);
        bottom.set(top.centerX() - 38f * u, top.bottom + 7f * u, top.centerX() + 38f * u, top.bottom + 73f * u);
        drawScreen(canvas, top, Assignments.DISPLAY_TOP, topStrip, target != Target.BOTTOM);
        drawScreen(canvas, bottom, Assignments.DISPLAY_BOTTOM, bottomStrip, target != Target.TOP);

        float text = top.right + 18f * u;
        float room = plate.right - text - 12f * u;
        String name = Deck.nameOf(target).toUpperCase(Locale.ROOT);
        float line = plate.top + (raised ? 22f : 44f) * u;
        brush.dots(canvas, name, text, line, brush.pitch(name, room, 0f, 5.8f * u), chosen ? Oel.INK : Oel.CYAN);
        brush.text(canvas, playing, text, line + 84f * u, room, 34f * u, Brush.HEAVY, Oel.INK);
        if (!note.isEmpty()) {
            brush.text(canvas, note, text, line + 126f * u, room, 29f * u, Brush.PLAIN, warn ? Oel.AMBER : Oel.SOFT);
        }
    }

    /** Only the screens this tab is about are lit. The other one is an empty outline. */
    private void drawScreen(Canvas canvas, RectF area, int displayId, Filmstrip strip, boolean mine) {
        Deck.Show show = deck.on(displayId);
        boolean lit = mine && item() != null;
        Library.Item item = show.item();
        int fps = item == null ? 1 : fps(deck, item);
        brush.miniScreen(canvas, area, u, lit ? show : new Deck.Show(null, show.crop(), show.scale()), strip, elapsedNs, fps, mine);
    }

    static int fps(Deck deck, Library.Item item) {
        return item.kind == Library.Kind.LKD ? deck.assigned().lkdFps : deck.assigned().otherFps;
    }
}
