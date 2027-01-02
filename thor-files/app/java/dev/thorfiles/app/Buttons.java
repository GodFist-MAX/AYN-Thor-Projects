package dev.thorfiles.app;

import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;

import dev.thorfiles.ui.Hints;
import dev.thorfiles.ui.Kit;
import dev.thorfiles.ui.Look;
import dev.thorfiles.ui.Pad;
import dev.thorfiles.ui.Press;
import dev.thorfiles.ui.Stage;
import dev.thorfiles.ui.Stages;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Who gets a press, in this order: an overlay in front, alone; the screen on the display in use; what has the focus and
 * the views around it; the other display, for a direction that leads there; and what a button does everywhere.
 */
final class Buttons implements Pad.Target {
    private static boolean second, hintsOn;
    private static Hints line;

    static void start() {
        hintsOn = ButtonsPage.hintsOn();
        ButtonsPage.start();
        Stages.listen(new Buttons());
        Stages.onUse(Buttons::moved);
    }

    /** The focus is somewhere else. */
    static void moved() {
        Screen c = current();
        if (c != null) c.focusMoved();
        refresh();
    }

    static void hints(boolean on) {
        hintsOn = on;
        refresh();
    }

    private static Screen current() {
        Stage s = Stages.front();
        return s == null || s.front() != null || Show.gateUp() ? null : Show.on(s);
    }

    @Override
    public boolean key(KeyEvent e) {
        Screen c = current();
        return c != null && c.key(e);
    }

    @Override
    public boolean motion(MotionEvent e) {
        Screen c = current();
        return c != null && c.motion(e);
    }

    @Override
    public boolean repeats(Press.Key k) {
        Screen c = current();
        return c != null && c.repeats(k);
    }

    @Override
    public void press(Press p) {
        Stage s = Stages.front();
        if (s == null) return;
        Screen c = current();
        if (c == null || s.isHeld()) {
            s.press(p);
            return;
        }
        if (c.press(p)) {
            if (Stages.front() != null) Stages.front().showRing(true);
            return;
        }
        Stage o = Stages.of(!s.top);
        if (o != null && Show.on(o) == c && s.isEmpty() && !o.isEmpty()) {
            // The screen has its buttons on the other display.
            Stages.use(o);
            s = o;
        }
        if (s.press(p) || p.again) return;
        if (p.is(Press.Key.R2) || !p.second && across(s, p.key)) {
            other(s);
        } else if (p.is(Press.Key.B)) {
            if (c.back()) c.close();
        } else if (p.same(Press.second(Press.Key.SELECT))) {
            Deck.screens(Show.stages().size() < 2);
        }
    }

    /** Whether the other display lies in this direction. */
    private static boolean across(Stage s, Press.Key way) {
        return way == (s.top ? Press.Key.DOWN : Press.Key.UP);
    }

    private static void other(Stage s) {
        Stage o = Stages.of(!s.top);
        // Where nothing can be pressed, the focus would be lost.
        if (o == null || o.isEmpty()) return;
        Stages.use(o);
    }

    @Override
    public void stick(float dx, float dy) {
        Stage s = Stages.front();
        Screen c = current();
        if (s != null && (c == null || !c.stick(dx, dy))) s.stick(dx, dy);
    }

    @Override
    public void second(boolean on) {
        second = on;
        refresh();
    }

    /** Writes what the buttons do now into the line at the bottom, or where the screen wants it. */
    static void refresh() {
        List<Stage> stages = Show.stages();
        Stage last = stages.isEmpty() ? null : stages.get(stages.size() - 1);
        Screen shows = last == null || Show.gateUp() ? null : Show.on(last);
        ViewGroup own = shows == null ? null : shows.hintsPlace(), place = own != null ? own : last == null ? null : last.foot();
        if (own != null) own.setVisibility(hintsOn ? View.VISIBLE : View.GONE);
        if (!hintsOn) place = null;
        if (line != null && (line.getParent() != place || line.getTag() != Look.now())) {
            if (line.getParent() != null) ((ViewGroup) line.getParent()).removeView(line);
            line = null;
        }
        if (place == null) return;
        if (line == null) {
            line = new Hints(Kit.of(last));
            line.setTag(Look.now());
            if (own != null) line.atEnd();
            place.addView(line);
        }
        line.set(now());
    }

    private static List<Hints.Hint> now() {
        List<Hints.Hint> all = new ArrayList<>();
        Stage s = Stages.front();
        if (s == null || s.front() != null && s.front().ownHints()) return all;
        Screen c = current();
        if (!second && s.hint() != null) all.add(new Hints.Hint("A", s.hint()));
        if (c == null) {
            if (second || s.front() == null) return all;
            List<Hints.Hint> own = s.front().hints();
            if (!tellsB(own) && !"Close".equals(s.hint())) all.add(new Hints.Hint("B", "Close"));
            all.addAll(own);
            return all;
        }
        List<Hints.Hint> own = c.hints(second);
        if (!second && !tellsB(own)) all.add(new Hints.Hint("B", "Back"));
        all.addAll(own);
        // What several buttons do alike stands there once.
        Set<String> there = new HashSet<>();
        all.removeIf(h -> !there.add(h.text));
        return all;
    }

    private static boolean tellsB(List<Hints.Hint> all) {
        for (Hints.Hint h : all) if (h.button.equals("B")) return true;
        return false;
    }
}
