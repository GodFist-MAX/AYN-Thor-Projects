package dev.crossbeat.music;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;

import java.util.ArrayList;
import java.util.List;

/**
 * The controller, whichever display's window its buttons reach. The d-pad, the left stick, A, B, and Y work the
 * highlight; the other buttons go to the target. The right stick runs through a list quickly.
 */
final class Pad {
    static final int PLAY = 0, TAB_BACK = 1, TAB_NEXT = 2, SONG_BACK = 3, SONG_NEXT = 4, AREA = 5, NOW = 6;

    /** What the controller works: the deck, the top screen, or the card that adds a shared video. */
    interface Target {
        Nav nav();

        void button(int button);

        /** B. False when there was nothing to close. */
        boolean back();
    }

    private static final long REPEAT_START = 380, REPEAT_EVERY = 95, RUN_EVERY = 45;
    private static final float TILT = 0.55f;

    /** The latest one is in front. */
    private static final List<Target> targets = new ArrayList<>();
    /** Now Playing on the screen above the deck: up from the deck's first line leads there. */
    private static Target above;
    private static boolean up;

    private final Handler h = new Handler(Looper.getMainLooper());
    private int held = -1, repeats;
    private int running = -1;
    private long lastKey, lastTrigger;
    private boolean leftDown, rightDown;

    static void target(Target t) {
        Target was = target();
        targets.remove(t);
        targets.add(t);
        // Two highlights at once would leave the user guessing which one the buttons move.
        if (was != null && was != target()) was.nav().hide();
    }

    static void release(Target t) {
        targets.remove(t);
    }

    /** The top screen, or null when it isn't visible any more. It has the controller while nothing else does. */
    static void above(Target t) {
        above = t;
        if (t == null) up = false;
    }

    private static Target target() {
        Target below = targets.isEmpty() ? null : targets.get(targets.size() - 1);
        if (above == null || below != null && (!up || above.nav().empty())) return below;
        return above;
    }

    /** The highlight for this view, or null when the controller doesn't get there. */
    static Nav nav(View v) {
        for (Target t : targets) if (t.nav().covers(v)) return t.nav();
        return above != null && above.nav().covers(v) ? above.nav() : null;
    }

    /** What the user goes on with opened on the deck, so the controller goes there from the top screen. */
    static void below() {
        if (up && !targets.isEmpty()) climb(false);
    }

    /** A touch on this item, or on nothing in particular: the highlight hides until the next button. */
    static void touched(Nav.Item item) {
        up = false;
        for (Target t : targets) t.nav().touched(item);
        if (above != null) above.nav().touched(item);
    }

    /** B, or Android's back. False when there was nothing to close. */
    static boolean back() {
        if (up && above.back()) return true;
        if (up && !targets.isEmpty()) {
            climb(false);
            return true;
        }
        Target t = target();
        return t != null && t.back();
    }

    /** Moves the highlight, also from one screen to the other. */
    private static void move(int dir, int repeat) {
        Target t = target();
        if (t == null || t.nav().move(dir, repeat) || repeat > 0 || targets.isEmpty() || above == null) return;
        if (t == above) {
            if (dir == Nav.DOWN) climb(false);
        } else if (dir == Nav.UP && !t.nav().modal() && !above.nav().empty()) {
            climb(true);
        }
    }

    private static void climb(boolean to) {
        target().nav().hide();
        up = to;
        target().nav().reveal();
    }

    /** Before the keyboard and Android's touch mode get the key. False when it isn't the controller's. */
    boolean key(KeyEvent e) {
        Target target = target();
        if (target == null) return false;
        int k = e.getKeyCode();
        boolean first = e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0, controller = controller(e);
        Field typing = Field.typing();
        if (typing != null) {
            if (!controller || k == KeyEvent.KEYCODE_DPAD_LEFT || k == KeyEvent.KEYCODE_DPAD_RIGHT) {
                if (k != KeyEvent.KEYCODE_ESCAPE) return false;
            }
            if (k == KeyEvent.KEYCODE_BACK) return false;
            if (!first) return true;
            if (k == KeyEvent.KEYCODE_BUTTON_A || k == KeyEvent.KEYCODE_BUTTON_START || k == KeyEvent.KEYCODE_DPAD_CENTER) {
                typing.done();
            } else if (k == KeyEvent.KEYCODE_BUTTON_B || k == KeyEvent.KEYCODE_ESCAPE) {
                typing.stop();
            } else if (k == KeyEvent.KEYCODE_DPAD_UP || k == KeyEvent.KEYCODE_DPAD_DOWN) {
                typing.stop();
                move(k == KeyEvent.KEYCODE_DPAD_UP ? Nav.UP : Nav.DOWN, 0);
            }
            return true;
        }
        int dir = direction(k);
        if (dir >= 0) {
            if (e.getAction() == KeyEvent.ACTION_DOWN) {
                lastKey = SystemClock.uptimeMillis();
                move(dir, e.getRepeatCount());
            }
            return true;
        }
        switch (k) {
            case KeyEvent.KEYCODE_BUTTON_A: case KeyEvent.KEYCODE_DPAD_CENTER: case KeyEvent.KEYCODE_ENTER: case KeyEvent.KEYCODE_NUMPAD_ENTER:
                if (first) target.nav().click();
                return true;
            case KeyEvent.KEYCODE_BUTTON_B: case KeyEvent.KEYCODE_ESCAPE:
                if (first) back();
                return true;
            case KeyEvent.KEYCODE_BUTTON_Y: case KeyEvent.KEYCODE_MENU:
                if (first) target.nav().options();
                return true;
            case KeyEvent.KEYCODE_BUTTON_X: case KeyEvent.KEYCODE_SPACE:
                return button(PLAY, first);
            case KeyEvent.KEYCODE_BUTTON_L1: case KeyEvent.KEYCODE_PAGE_UP:
                return button(TAB_BACK, first);
            case KeyEvent.KEYCODE_BUTTON_R1: case KeyEvent.KEYCODE_PAGE_DOWN:
                return button(TAB_NEXT, first);
            case KeyEvent.KEYCODE_BUTTON_L2: case KeyEvent.KEYCODE_BUTTON_R2:
                lastTrigger = SystemClock.uptimeMillis();
                return button(k == KeyEvent.KEYCODE_BUTTON_L2 ? SONG_BACK : SONG_NEXT, first);
            case KeyEvent.KEYCODE_BUTTON_SELECT: case KeyEvent.KEYCODE_BUTTON_THUMBL:
                return button(AREA, first);
            case KeyEvent.KEYCODE_BUTTON_START: case KeyEvent.KEYCODE_BUTTON_THUMBR:
                return button(NOW, first);
            default:
                return false;
        }
    }

    private static boolean button(int b, boolean first) {
        if (first) press(b);
        return true;
    }

    /** The buttons for tabs and areas belong to the deck, also while the highlight is on the top screen. */
    private static void press(int b) {
        if (up && !targets.isEmpty() && b != PLAY && b != SONG_BACK && b != SONG_NEXT) climb(false);
        target().button(b);
    }

    /** The sticks, the triggers, and a d-pad that reports as a hat. */
    boolean motion(MotionEvent e) {
        if (target() == null || (e.getSource() & InputDevice.SOURCE_JOYSTICK) != InputDevice.SOURCE_JOYSTICK
                || e.getActionMasked() != MotionEvent.ACTION_MOVE) return false;
        long now = SystemClock.uptimeMillis();
        int dir = -1;
        // A d-pad that sends keys as well has already moved with the key.
        if (now - lastKey > 400) dir = direction(e.getAxisValue(MotionEvent.AXIS_HAT_X), e.getAxisValue(MotionEvent.AXIS_HAT_Y), 0.5f);
        if (dir < 0) dir = direction(e.getAxisValue(MotionEvent.AXIS_X), e.getAxisValue(MotionEvent.AXIS_Y), held < 0 ? TILT : 0.35f);
        hold(dir);
        float z = Math.max(-1, Math.min(1, e.getAxisValue(MotionEvent.AXIS_RZ) + e.getAxisValue(MotionEvent.AXIS_RY)));
        run(z > TILT ? Nav.DOWN : z < -TILT ? Nav.UP : -1);
        boolean left = Math.max(e.getAxisValue(MotionEvent.AXIS_LTRIGGER), e.getAxisValue(MotionEvent.AXIS_BRAKE)) > 0.6f;
        boolean right = Math.max(e.getAxisValue(MotionEvent.AXIS_RTRIGGER), e.getAxisValue(MotionEvent.AXIS_GAS)) > 0.6f;
        if (now - lastTrigger > 400 && Field.typing() == null) {
            if (left && !leftDown) press(SONG_BACK);
            if (right && !rightDown) press(SONG_NEXT);
        }
        leftDown = left;
        rightDown = right;
        return true;
    }

    private void hold(int dir) {
        if (dir == held) return;
        held = dir;
        repeats = 0;
        h.removeCallbacks(repeat);
        if (dir < 0) return;
        step(dir, 0);
        h.postDelayed(repeat, REPEAT_START);
    }

    private final Runnable repeat = new Runnable() {
        @Override
        public void run() {
            if (held < 0) return;
            step(held, ++repeats);
            h.postDelayed(this, REPEAT_EVERY);
        }
    };

    private void run(int dir) {
        if (dir == running) return;
        running = dir;
        h.removeCallbacks(run);
        if (dir >= 0) run.run();
    }

    private final Runnable run = new Runnable() {
        @Override
        public void run() {
            if (running < 0) return;
            step(running, 1);
            h.postDelayed(this, RUN_EVERY);
        }
    };

    private static void step(int dir, int repeat) {
        Field typing = Field.typing();
        if (typing != null) {
            if (repeat > 0 || dir == Nav.LEFT || dir == Nav.RIGHT) return;
            typing.stop();
        }
        move(dir, repeat);
    }

    /** Lets go of everything when the window loses the controller. */
    void clear() {
        hold(-1);
        run(-1);
    }

    private static boolean controller(KeyEvent e) {
        int src = e.getSource();
        return KeyEvent.isGamepadButton(e.getKeyCode()) || has(src, InputDevice.SOURCE_GAMEPAD)
                || has(src, InputDevice.SOURCE_JOYSTICK) || has(src, InputDevice.SOURCE_DPAD);
    }

    private static boolean has(int src, int kind) {
        return (src & kind) == kind;
    }

    private static int direction(int key) {
        switch (key) {
            case KeyEvent.KEYCODE_DPAD_UP: return Nav.UP;
            case KeyEvent.KEYCODE_DPAD_DOWN: return Nav.DOWN;
            case KeyEvent.KEYCODE_DPAD_LEFT: return Nav.LEFT;
            case KeyEvent.KEYCODE_DPAD_RIGHT: return Nav.RIGHT;
            default: return -1;
        }
    }

    private static int direction(float x, float y, float least) {
        if (Math.max(Math.abs(x), Math.abs(y)) < least) return -1;
        if (Math.abs(x) > Math.abs(y)) return x > 0 ? Nav.RIGHT : Nav.LEFT;
        return y > 0 ? Nav.DOWN : Nav.UP;
    }
}
