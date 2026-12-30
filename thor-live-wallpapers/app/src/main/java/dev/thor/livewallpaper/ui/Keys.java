package dev.thor.livewallpaper.ui;

import android.view.KeyEvent;

import java.util.function.Consumer;

/**
 * Turns the Thor's buttons into {@link Deck.Key}s. Both windows use it, so it does not matter which
 * screen has the focus. The stick needs nothing here: Android sends it as D-pad keys.
 */
public final class Keys {
    /** A held direction moves at most this often. Android repeats every 50 ms. */
    private static final long REPEAT_MS = 95;

    private final Consumer<Deck.Key> press;
    private long lastMoveMs;

    public Keys(Consumer<Deck.Key> press) {
        this.press = press;
    }

    /** True if this was one of ours, for the key up as well, so Android adds no Back or click of its own. */
    public boolean handle(KeyEvent event) {
        Deck.Key key = of(event.getKeyCode());
        if (key == null) return false;
        if (event.getAction() != KeyEvent.ACTION_DOWN) return true;
        if (event.getRepeatCount() > 0) {
            if (!moves(key) || event.getEventTime() - lastMoveMs < REPEAT_MS) return true;
        }
        lastMoveMs = event.getEventTime();
        press.accept(key);
        return true;
    }

    static Deck.Key of(int keyCode) {
        return switch (keyCode) {
            case KeyEvent.KEYCODE_DPAD_UP -> Deck.Key.UP;
            case KeyEvent.KEYCODE_DPAD_DOWN -> Deck.Key.DOWN;
            case KeyEvent.KEYCODE_DPAD_LEFT -> Deck.Key.LEFT;
            case KeyEvent.KEYCODE_DPAD_RIGHT -> Deck.Key.RIGHT;
            case KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER,
                 KeyEvent.KEYCODE_NUMPAD_ENTER -> Deck.Key.A;
            case KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE -> Deck.Key.B;
            case KeyEvent.KEYCODE_BUTTON_X -> Deck.Key.X;
            case KeyEvent.KEYCODE_BUTTON_Y -> Deck.Key.Y;
            case KeyEvent.KEYCODE_BUTTON_L1, KeyEvent.KEYCODE_PAGE_UP -> Deck.Key.L1;
            case KeyEvent.KEYCODE_BUTTON_R1, KeyEvent.KEYCODE_PAGE_DOWN -> Deck.Key.R1;
            case KeyEvent.KEYCODE_BUTTON_START, KeyEvent.KEYCODE_MENU -> Deck.Key.START;
            default -> null;
        };
    }

    private static boolean moves(Deck.Key key) {
        return key == Deck.Key.UP || key == Deck.Key.DOWN || key == Deck.Key.LEFT || key == Deck.Key.RIGHT;
    }
}
