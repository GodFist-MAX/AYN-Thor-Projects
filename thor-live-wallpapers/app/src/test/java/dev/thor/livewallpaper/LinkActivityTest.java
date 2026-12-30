package dev.thor.livewallpaper;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class LinkActivityTest {
    private final LinkActivity form = Robolectric.buildActivity(LinkActivity.class).setup().get();

    @Test
    public void aSendsTheLink() {
        field(form.getWindow().getDecorView()).setText("  https://example.com/wave.lkd ");
        press(KeyEvent.KEYCODE_BUTTON_A);
        assertTrue(form.isFinishing());
        assertEquals(Activity.RESULT_OK, shadowOf(form).getResultCode());
        assertEquals("https://example.com/wave.lkd", shadowOf(form).getResultIntent().getStringExtra(LinkActivity.LINK));
    }

    @Test
    public void anAddressAloneIsAnHttpsLink() {
        field(form.getWindow().getDecorView()).setText("example.com/wave.lkd");
        press(KeyEvent.KEYCODE_BUTTON_A);
        assertEquals("https://example.com/wave.lkd", shadowOf(form).getResultIntent().getStringExtra(LinkActivity.LINK));
    }

    @Test
    public void anEmptyFormStaysOpen() {
        press(KeyEvent.KEYCODE_BUTTON_A);
        assertFalse(form.isFinishing());
    }

    @Test
    public void yPastes() {
        form.getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("", "https://example.com/a.gif\n"));
        press(KeyEvent.KEYCODE_BUTTON_Y);
        assertEquals("https://example.com/a.gif", field(form.getWindow().getDecorView()).getText().toString());
        assertFalse(form.isFinishing());
    }

    @Test
    public void bCancels() {
        press(KeyEvent.KEYCODE_BUTTON_B);
        assertTrue(form.isFinishing());
        assertEquals(Activity.RESULT_CANCELED, shadowOf(form).getResultCode());
    }

    private void press(int button) {
        form.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, button));
        form.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, button));
    }

    private static EditText field(View view) {
        if (view instanceof EditText edit) return edit;
        if (view instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) {
                EditText found = field(group.getChildAt(i));
                if (found != null) return found;
            }
        }
        return null;
    }
}
