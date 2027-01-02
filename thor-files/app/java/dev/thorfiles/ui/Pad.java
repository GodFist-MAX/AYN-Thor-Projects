package dev.thorfiles.ui;

import android.os.SystemClock;
import android.view.Choreographer;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;

import java.util.HashSet;
import java.util.Set;

/**
 * Turns what the controller and a keyboard send into {@link Press}es. Both displays share one, because Android sends the
 * keys to the window that was touched last, and that isn't always the one that the user looks at.
 */
public final class Pad {
    public interface Target {
        /** Gets everything from the controller first, just as Android sent it. True if it is used up. */
        boolean key(KeyEvent e);

        boolean motion(MotionEvent e);

        void press(Press p);

        /** Whether this button comes again and again while it is held, as the directions always do. */
        boolean repeats(Press.Key k);

        /** The right stick, in pixels for this frame. */
        void stick(float dx, float dy);

        /** L2 is held or was tapped, or not any more. */
        void second(boolean on);
    }

    private static final long FIRST = 380, NEXT = 105, FAST = 50, KEY_REPEAT = 60;
    private static final int UNTIL_FAST = 14;
    /** Some controllers send their D-pad twice, as keys and as a stick. */
    private static final long SAME_PRESS = 250;
    private static final long TAP = 350, WAIT = 4000;
    private static final float ON = 0.55f, OFF = 0.4f, DEAD = 0.18f;

    private final Set<Integer> down = new HashSet<>();
    private final Runnable repeat = this::repeat, expire = this::endTap;
    private final Choreographer.FrameCallback frame = this::frame;
    private Target target;
    private boolean swapAB, swapXY;
    private boolean l2Key, l2Axis, l2, l2Used, tapped, r2Key, r2Axis, r2;
    private long l2Since, lastWayKey, lastKeyRepeat;
    private Press.Key stickWay;
    private int repeats;
    private float scrollX, scrollY;
    private long lastFrame;
    private boolean scrolling;

    void target(Target t) {
        target = t;
    }

    /** For controllers whose labels are the other way round. */
    public static void swap(boolean ab, boolean xy) {
        Stages.pad().swapAB = ab;
        Stages.pad().swapXY = xy;
    }

    void reset() {
        down.clear();
        l2Key = l2Axis = r2Key = r2Axis = r2 = false;
        stopStick();
        scrollX = scrollY = 0;
        if (l2 || tapped) {
            l2 = tapped = false;
            second();
        }
    }

    /** Controllers are asked before the keyboard app sees the key, keyboards after it. */
    boolean key(KeyEvent e, boolean beforeKeyboard) {
        if (target == null) return false;
        int code = e.getKeyCode();
        boolean controller = fromController(e) && code != KeyEvent.KEYCODE_BACK;
        if (controller != beforeKeyboard) return false;
        if (!controller && Field.typing() && code != KeyEvent.KEYCODE_ESCAPE && code != KeyEvent.KEYCODE_BACK) return false;
        if (target.key(e)) return true;
        boolean isDown = e.getAction() == KeyEvent.ACTION_DOWN;
        if (code == KeyEvent.KEYCODE_BUTTON_L2) {
            l2Key = isDown;
            l2();
            return true;
        }
        if (code == KeyEvent.KEYCODE_BUTTON_R2) {
            r2Key = isDown;
            r2();
            return true;
        }
        Press.Key k = controller ? button(code) : letter(e);
        if (k == null) return false;
        if (!isDown) return down.remove(code);
        down.add(code);
        if (k.isWay()) lastWayKey = SystemClock.uptimeMillis();
        if (e.getRepeatCount() > 0) {
            long now = SystemClock.uptimeMillis();
            if (!k.isWay() && !target.repeats(k) || now - lastKeyRepeat < KEY_REPEAT) return true;
            lastKeyRepeat = now;
            send(k, true);
        } else {
            send(k, false);
        }
        return true;
    }

    private static boolean fromController(KeyEvent e) {
        return KeyEvent.isGamepadButton(e.getKeyCode()) || e.isFromSource(InputDevice.SOURCE_GAMEPAD) || e.isFromSource(InputDevice.SOURCE_JOYSTICK);
    }

    private Press.Key button(int code) {
        switch (code) {
            case KeyEvent.KEYCODE_BUTTON_A: return swapAB ? Press.Key.B : Press.Key.A;
            case KeyEvent.KEYCODE_BUTTON_B: return swapAB ? Press.Key.A : Press.Key.B;
            case KeyEvent.KEYCODE_BUTTON_X: return swapXY ? Press.Key.Y : Press.Key.X;
            case KeyEvent.KEYCODE_BUTTON_Y: return swapXY ? Press.Key.X : Press.Key.Y;
            case KeyEvent.KEYCODE_BUTTON_L1: return Press.Key.L1;
            case KeyEvent.KEYCODE_BUTTON_R1: return Press.Key.R1;
            case KeyEvent.KEYCODE_BUTTON_THUMBL: return Press.Key.L3;
            case KeyEvent.KEYCODE_BUTTON_THUMBR: return Press.Key.R3;
            case KeyEvent.KEYCODE_BUTTON_START: return Press.Key.START;
            case KeyEvent.KEYCODE_BUTTON_SELECT: return Press.Key.SELECT;
            default: return way(code);
        }
    }

    private static Press.Key way(int code) {
        switch (code) {
            case KeyEvent.KEYCODE_DPAD_UP: return Press.Key.UP;
            case KeyEvent.KEYCODE_DPAD_DOWN: return Press.Key.DOWN;
            case KeyEvent.KEYCODE_DPAD_LEFT: return Press.Key.LEFT;
            case KeyEvent.KEYCODE_DPAD_RIGHT: return Press.Key.RIGHT;
            case KeyEvent.KEYCODE_DPAD_CENTER: return Press.Key.A;
            default: return null;
        }
    }

    private static Press.Key letter(KeyEvent e) {
        if (e.isCtrlPressed() || e.isAltPressed() || e.isMetaPressed()) return null;
        switch (e.getKeyCode()) {
            case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_NUMPAD_ENTER: return Press.Key.A;
            case KeyEvent.KEYCODE_ESCAPE:
            case KeyEvent.KEYCODE_BACK: return Press.Key.B;
            case KeyEvent.KEYCODE_SPACE: return Press.Key.X;
            case KeyEvent.KEYCODE_MENU: return Press.Key.Y;
            case KeyEvent.KEYCODE_TAB: return Press.Key.R2;
            default: return way(e.getKeyCode());
        }
    }

    private void send(Press.Key k, boolean again) {
        boolean second = l2 || tapped;
        if (l2) l2Used = true;
        target.press(new Press(k, second, again));
        if (tapped && !again) endTap();
    }

    private void l2() {
        boolean now = l2Key || l2Axis;
        if (now == l2) return;
        l2 = now;
        if (now) {
            l2Since = SystemClock.uptimeMillis();
            l2Used = tapped;
            tapped = false;
        } else if (!l2Used && SystemClock.uptimeMillis() - l2Since < TAP) {
            tapped = true;
            Work.never(expire);
            Work.later(WAIT, expire);
        }
        second();
    }

    private void endTap() {
        Work.never(expire);
        if (!tapped) return;
        tapped = false;
        second();
    }

    private void second() {
        if (target != null) target.second(l2 || tapped);
    }

    private void r2() {
        boolean now = r2Key || r2Axis;
        if (now == r2) return;
        r2 = now;
        if (now) send(Press.Key.R2, false);
    }

    boolean motion(MotionEvent e) {
        if (target == null || !e.isFromSource(InputDevice.SOURCE_CLASS_JOYSTICK) || e.getAction() != MotionEvent.ACTION_MOVE) return false;
        if (target.motion(e)) {
            stopStick();
            scrollX = scrollY = 0;
            return true;
        }
        float l = Math.max(e.getAxisValue(MotionEvent.AXIS_LTRIGGER), e.getAxisValue(MotionEvent.AXIS_BRAKE));
        float r = Math.max(e.getAxisValue(MotionEvent.AXIS_RTRIGGER), e.getAxisValue(MotionEvent.AXIS_GAS));
        l2Axis = l > (l2Axis ? 0.3f : ON);
        l2();
        r2Axis = r > (r2Axis ? 0.3f : ON);
        r2();

        float x = e.getAxisValue(MotionEvent.AXIS_HAT_X), y = e.getAxisValue(MotionEvent.AXIS_HAT_Y);
        boolean hat = x != 0 || y != 0;
        if (hat && SystemClock.uptimeMillis() - lastWayKey < SAME_PRESS) return true;
        if (!hat) {
            x = e.getAxisValue(MotionEvent.AXIS_X);
            y = e.getAxisValue(MotionEvent.AXIS_Y);
        }
        stick(x, y);

        scrollX = dead(e.getAxisValue(MotionEvent.AXIS_Z));
        scrollY = dead(e.getAxisValue(MotionEvent.AXIS_RZ));
        if ((scrollX != 0 || scrollY != 0) && !scrolling) {
            scrolling = true;
            lastFrame = 0;
            Choreographer.getInstance().postFrameCallback(frame);
        }
        return true;
    }

    private static float dead(float v) {
        return Math.abs(v) < DEAD ? 0 : (v - Math.signum(v) * DEAD) / (1 - DEAD);
    }

    /** The left stick and the hat move the focus like the D-pad. */
    private void stick(float x, float y) {
        float most = Math.max(Math.abs(x), Math.abs(y));
        if (most < OFF) {
            stopStick();
            return;
        }
        if (most < ON && stickWay == null) return;
        Press.Key now = Math.abs(x) > Math.abs(y) ? (x < 0 ? Press.Key.LEFT : Press.Key.RIGHT) : y < 0 ? Press.Key.UP : Press.Key.DOWN;
        if (now == stickWay) return;
        stopStick();
        stickWay = now;
        send(now, false);
        Work.later(FIRST, repeat);
    }

    private void repeat() {
        if (stickWay == null) return;
        repeats++;
        send(stickWay, true);
        Work.later(repeats > UNTIL_FAST ? FAST : NEXT, repeat);
    }

    private void stopStick() {
        Work.never(repeat);
        stickWay = null;
        repeats = 0;
    }

    private void frame(long now) {
        if (scrollX == 0 && scrollY == 0) {
            scrolling = false;
            return;
        }
        float seconds = lastFrame == 0 ? 1 / 60f : Math.min(0.05f, (now - lastFrame) / 1e9f);
        lastFrame = now;
        float density = Stages.front() == null ? 2 : Stages.front().getResources().getDisplayMetrics().density;
        // Slow near the middle, for reading, and about three screens in a second at the end.
        float speed = 1500 * density * seconds;
        target.stick(scrollX * Math.abs(scrollX) * speed, scrollY * Math.abs(scrollY) * speed);
        Choreographer.getInstance().postFrameCallback(frame);
    }
}
