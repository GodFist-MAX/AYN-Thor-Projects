package dev.thorfiles.nav;

import android.graphics.PointF;
import android.view.ViewGroup;
import android.view.animation.PathInterpolator;

import dev.thorfiles.ui.Kit;
import dev.thorfiles.ui.Stage;

/**
 * Shows in less than half a second where files go: a card flies from their place to the other pane, and on two displays
 * right through the hinge. Nothing waits for it.
 */
final class Flight {
    /** How wide the two displays are, in millimetres. The middle of one lies exactly above the middle of the other. */
    private static final float TOP = 132.8f, BOTTOM = 75;
    private static final PathInterpolator START = new PathInterpolator(0.4f, 0, 0.9f, 0.7f), LAND = new PathInterpolator(0.1f, 0.5f, 0.2f, 1),
            WHOLE = new PathInterpolator(0.4f, 0, 0.2f, 1);

    private Flight() {
    }

    /** From and to are in the coordinates of their stages. The card brings its look for the first one. */
    static void start(Card card, Stage a, PointF from, Stage b, PointF to, Kit other) {
        ViewGroup layer = a.effects();
        float ax = from.x - a.getPaddingLeft(), ay = from.y - a.getPaddingTop(), bx = to.x - b.getPaddingLeft(), by = to.y - b.getPaddingTop();
        card.in(layer, ax, ay);
        float w = card.getMeasuredWidth() / 2f, h = card.getMeasuredHeight();
        if (a == b) {
            card.animate().translationX(bx - w).translationY(by - h / 2).setDuration(300).setInterpolator(WHOLE).withEndAction(() -> land(card)).start();
            return;
        }
        float cross = (offset(a, ax) + offset(b, bx)) / 2;
        card.animate().translationX(at(a, cross, w)).translationY(a.top ? layer.getHeight() : -h).setDuration(170).setInterpolator(START)
                .withEndAction(card::away).start();
        Card second = card.copy(other);
        ViewGroup there = b.effects();
        second.in(there, 0, 0);
        second.setTranslationX(at(b, cross, w));
        second.setTranslationY(b.top ? there.getHeight() : -h);
        second.animate().translationX(bx - w).translationY(by - h / 2).setStartDelay(130).setDuration(240).setInterpolator(LAND).withEndAction(() -> land(second)).start();
    }

    private static void land(Card card) {
        card.animate().alpha(0).scaleX(0.85f).scaleY(0.85f).setStartDelay(60).setDuration(150).withEndAction(card::away).start();
    }

    /** How far to the right of the middle, in millimetres. */
    private static float offset(Stage s, float x) {
        return (x / Math.max(1, s.effects().getWidth()) - 0.5f) * (s.top ? TOP : BOTTOM);
    }

    /** The left edge of the card for this distance from the middle. It stays on the display. */
    private static float at(Stage s, float millimetres, float half) {
        float width = s.effects().getWidth(), x = (millimetres / (s.top ? TOP : BOTTOM) + 0.5f) * width;
        return Math.max(0, Math.min(width - 2 * half, x - half));
    }
}
