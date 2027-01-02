package dev.thorfiles.nav;

import android.graphics.Rect;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import dev.thorfiles.app.Deck;
import dev.thorfiles.app.Pick;
import dev.thorfiles.fs.Can;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.ui.Kit;
import dev.thorfiles.ui.Lines;
import dev.thorfiles.ui.Stage;
import dev.thorfiles.ui.Stages;

import java.util.Objects;

/**
 * Files under the finger. They go where they are let go: into a folder of a list, a part of the path, a place of the
 * tree, the other pane, or through the hinge to the other display. A flick in its direction does that too.
 */
final class Drag implements Stage.Grip {
    /** Where the files would go. */
    static final class Target {
        final String name;
        /** As {@link Spot#save} writes it. */
        final String saved;
        /** What lights up, in the coordinates of the stage. Null if it does that itself. */
        final Rect box;
        /** Goes into it while the finger rests there. Null for nothing. */
        final Runnable enter;
        /** Null if the user still has to say it, or has said it in the settings. */
        Boolean move;

        Target(String name, String saved, Rect box, Runnable enter) {
            this.name = name;
            this.saved = saved;
            this.box = box;
            this.enter = enter;
        }

        Target move(boolean b) {
            move = b;
            return this;
        }

        boolean same(Target o) {
            return o != null && saved.equals(o.saved) && Objects.equals(move, o.move) && Objects.equals(box, o.box);
        }
    }

    private static final long REST = 800;
    private static final int FLICK = 1300;

    private final Home home;
    private final PaneModel from;
    private final Pick what;
    private final Stage stage, across;
    private final ViewGroup layer;
    private final Rect start;
    private final Card card;
    private final Light light, farLight;
    private final HingeBar hinge;
    private final Runnable frame = this::frame;
    private final int tick;
    private float x, y;
    private boolean over, moved;
    private Target target;
    private long since;

    /** Start is where the row was, in the coordinates of the stage. */
    Drag(Home home, PaneModel from, Pick what, Stage stage, Rect start) {
        this.home = home;
        this.from = from;
        this.what = what;
        this.stage = stage;
        this.start = start;
        layer = stage.effects();
        across = Deck.onBoth() ? Stages.of(!stage.top) : null;
        Kit k = Kit.of(stage).pane(!from.first);
        tick = k.dp(1);
        light = new Light(k);
        layer.addView(light, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        if (across != null) {
            Spot to = home.opposite(from).spot();
            boolean fits = to != null && to.source.can().contains(Can.WRITE) && !to.equals(what.spot());
            hinge = new HingeBar(k.pane(from.first), stage.top, fits ? to : null);
            layer.addView(hinge, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, stage.top ? Gravity.BOTTOM : Gravity.TOP));
            hinge.setTranslationY((stage.top ? 1 : -1) * k.dp(84));
            hinge.animate().translationY(0).setDuration(160).start();
            farLight = new Light(Kit.of(across).pane(from.first));
            across.effects().addView(farLight, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        } else {
            hinge = null;
            farLight = null;
        }
        card = new Card(k, what);
        card.in(layer, start.centerX(), start.centerY());
        card.postOnAnimation(frame);
    }

    @Override
    public void move(float nowX, float nowY) {
        x = nowX;
        y = nowY;
        moved = true;
    }

    private void frame() {
        if (over) return;
        if (moved) {
            place();
            Lines under = home.listAt(stage, x, y);
            if (under != null) scroll(under);
            aim(home.target(stage, x, y, what));
        }
        card.postOnAnimation(frame);
    }

    /** Above the finger, where it can be seen. */
    private void place() {
        float w = card.getWidth(), h = card.getHeight(), left = Math.max(0, Math.min(layer.getWidth() - w, x - stage.getPaddingLeft() - w / 2));
        float up = y - stage.getPaddingTop() - h - tick * 30;
        card.setTranslationX(left);
        card.setTranslationY(up >= 0 ? up : y - stage.getPaddingTop() + tick * 46);
    }

    /** Near its edges the list moves along, slowly at first, so that what is there can still be hit. */
    private void scroll(Lines list) {
        Rect r = on(stage, list);
        int edge = Math.min(tick * 48, r.height() / 4);
        if (hinge != null && stage.top) r.bottom = Math.min(r.bottom, stage.getHeight() - hinge.getHeight());
        if (hinge != null && !stage.top) r.top = Math.max(r.top, hinge.getHeight());
        float by = y < r.top + edge ? y - r.top - edge : y > r.bottom - edge ? y - r.bottom + edge : 0;
        if (by != 0 && y > r.top && y < r.bottom) list.scrollBy(0, Math.round(by * Math.abs(by) / edge / edge * tick * 12));
    }

    private void aim(Target found) {
        Target now = found;
        if (hinge != null) {
            Rect r = on(stage, hinge);
            Target at = hinge.target(x - r.left, y - r.top);
            if (r.contains((int) x, (int) y)) now = at;
            farLight.at(at == null ? null : inLayer(across, home.landing(home.opposite(from))));
        }
        long time = SystemClock.uptimeMillis();
        if (now == null ? target == null : now.same(target)) {
            if (now != null && now.enter != null && time - since > REST) {
                since = Long.MAX_VALUE / 2;
                card.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                now.enter.run();
            }
            return;
        }
        target = now;
        since = time;
        light.at(now == null || now.box == null ? null : inLayer(stage, now.box));
        card.note(now == null ? null : now.move == null ? "to " + now.name : (now.move ? "Move to " : "Copy to ") + now.name);
        if (now != null) card.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
    }

    private static Rect inLayer(Stage s, Rect r) {
        if (r == null) return null;
        Rect in = new Rect(r);
        in.offset(-s.getPaddingLeft(), -s.getPaddingTop());
        return in;
    }

    /** A view's rectangle in the coordinates of its stage. */
    static Rect on(Stage s, View v) {
        Rect r = new Rect();
        v.getDrawingRect(r);
        s.offsetDescendantRectToMyCoords(v, r);
        return r;
    }

    @Override
    public void drop(float atX, float atY, float speedX, float speedY) {
        move(atX, atY);
        place();
        aim(home.target(stage, x, y, what));
        Target to = target;
        float least = FLICK * tick;
        boolean flick = across != null ? (stage.top ? speedY : -speedY) > least && Math.abs(speedX) < Math.abs(speedY)
                : (from.first ? speedX : -speedX) > least && Math.abs(speedY) < Math.abs(speedX);
        if (flick && (to == null || to.move == null)) {
            Spot other = home.opposite(from).spot();
            if (other != null && !other.equals(what.spot())) to = new Target(other.name(), other.save(), null, null);
        }
        if (to == null) {
            cancel();
            return;
        }
        Rect r = on(stage, card);
        r.offset(Math.round(card.getTranslationX()), Math.round(card.getTranslationY()));
        end();
        card.away();
        home.send(what, to, stage, r);
    }

    /** Back to where it came from. */
    @Override
    public void cancel() {
        end();
        card.animate().translationX(start.centerX() - card.getWidth() / 2f - stage.getPaddingLeft()).translationY(start.centerY() - card.getHeight() / 2f - stage.getPaddingTop())
                .alpha(0).setDuration(180).withEndAction(card::away).start();
    }

    private void end() {
        over = true;
        card.removeCallbacks(frame);
        layer.removeView(light);
        if (hinge != null) {
            hinge.animate().translationY((stage.top ? 1 : -1) * hinge.getHeight()).setDuration(130).withEndAction(() -> layer.removeView(hinge)).start();
            across.effects().removeView(farLight);
        }
    }
}
