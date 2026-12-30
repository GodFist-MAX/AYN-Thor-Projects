package dev.thor.livewallpaper.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.view.KeyEvent;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class KeysTest {
    private final List<Deck.Key> pressed = new ArrayList<>();
    private final Keys keys = new Keys(pressed::add);

    @Test
    public void everyActionHasAButtonOnTheThor() {
        int[] thor = {KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
                KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BUTTON_X, KeyEvent.KEYCODE_BUTTON_Y,
                KeyEvent.KEYCODE_BUTTON_L1, KeyEvent.KEYCODE_BUTTON_R1, KeyEvent.KEYCODE_BUTTON_START};
        Set<Deck.Key> reached = EnumSet.noneOf(Deck.Key.class);
        for (int code : thor) reached.add(Keys.of(code));
        assertEquals(EnumSet.allOf(Deck.Key.class), reached);
        assertEquals(Deck.Key.B, Keys.of(KeyEvent.KEYCODE_BACK));
    }

    /** Taking the key up as well keeps Android from turning a B into another Back. */
    @Test
    public void aPressCountsOnceAndItsReleaseIsTaken() {
        assertTrue(send(KeyEvent.KEYCODE_BUTTON_B, KeyEvent.ACTION_DOWN, 0, 0));
        assertTrue(send(KeyEvent.KEYCODE_BUTTON_B, KeyEvent.ACTION_UP, 60, 0));
        assertEquals(List.of(Deck.Key.B), pressed);
    }

    @Test
    public void aHeldDirectionRepeatsSlowerThanAndroid() {
        send(KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.ACTION_DOWN, 0, 0);
        for (int i = 1; i <= 20; i++) send(KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.ACTION_DOWN, 400 + i * 50, i);
        assertEquals("one press, then every 100 ms for a second", 1 + 10, pressed.size());
    }

    @Test
    public void aHeldButtonDoesNotRepeat() {
        send(KeyEvent.KEYCODE_BUTTON_A, KeyEvent.ACTION_DOWN, 0, 0);
        for (int i = 1; i <= 20; i++) assertTrue(send(KeyEvent.KEYCODE_BUTTON_A, KeyEvent.ACTION_DOWN, 400 + i * 50, i));
        assertEquals(List.of(Deck.Key.A), pressed);
    }

    @Test
    public void otherKeysStayWithAndroid() {
        assertFalse(send(KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.ACTION_DOWN, 0, 0));
        assertFalse(send(KeyEvent.KEYCODE_HOME, KeyEvent.ACTION_DOWN, 0, 0));
        assertEquals(List.of(), pressed);
    }

    private boolean send(int code, int action, long time, int repeat) {
        return keys.handle(new KeyEvent(0, time, action, code, repeat));
    }
}
