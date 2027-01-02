package dev.thorfiles.app;

import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.ViewGroup;

import dev.thorfiles.ui.Hints;
import dev.thorfiles.ui.Kit;
import dev.thorfiles.ui.Pad;
import dev.thorfiles.ui.Press;
import dev.thorfiles.ui.Stage;
import dev.thorfiles.ui.Stages;

import java.util.ArrayList;
import java.util.List;

/**
 * Who gets a press, in this order: an overlay in front, alone; the screen on the display in use; what has the focus and
 * the views around it; the other display, for a direction that leads there; and what a button does everywhere.
 */
final class Buttons implements Pad.Target {
    private static boolean second, hintsOn;

    static void start() {
        hintsOn = Style.hintsOn();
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
    public void press(Press p) {
        Stage s = Stages.front();
        if (s == null) return;
        Screen c = current();
        if (c == null) {
            s.press(p);
            return;
        }
        if (c.press(p) || s.press(p)) return;
        if (p.again) return;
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
        if (o == null) return;
        Stages.use(o);
        o.ensureFocus();
    }

    @Override
    public void stick(float dx, float dy) {
        Stage s = Stages.front();
        if (s != null) s.stick(dx, dy);
    }

    @Override
    public void second(boolean on) {
        second = on;
        refresh();
    }

    /** Writes what the buttons do now into the line at the bottom. */
    static void refresh() {
        List<Stage> stages = Show.stages();
        for (int i = 0; i < stages.size(); i++) {
            Stage s = stages.get(i);
            ViewGroup foot = s.foot();
            Hints line = null;
            for (int c = 0; c < foot.getChildCount(); c++) {
                if (foot.getChildAt(c) instanceof Hints) line = (Hints) foot.getChildAt(c);
            }
            Kit k = Kit.of(s);
            if (line != null && (line.getTag() != k.look || !hintsOn || i < stages.size() - 1)) {
                foot.removeView(line);
                line = null;
            }
            if (!hintsOn || i < stages.size() - 1) continue;
            if (line == null) {
                line = new Hints(k);
                line.setTag(k.look);
                foot.addView(line);
            }
            line.set(now());
        }
    }

    private static List<Hints.Hint> now() {
        List<Hints.Hint> all = new ArrayList<>();
        Stage s = Stages.front();
        if (s == null) return all;
        Screen c = current();
        if (!second && s.hint() != null) all.add(new Hints.Hint("A", s.hint()));
        if (c == null) {
            if (!second && s.front() != null) all.add(new Hints.Hint("B", "Close"));
            return all;
        }
        List<Hints.Hint> own = c.hints(second);
        boolean back = second;
        for (Hints.Hint h : own) back |= h.button.equals("B");
        if (!back) all.add(new Hints.Hint("B", "Back"));
        all.addAll(own);
        return all;
    }
}
