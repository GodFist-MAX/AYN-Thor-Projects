package dev.thor.livewallpaper;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.graphics.Color;
import android.os.Bundle;
import android.view.KeyEvent;
import android.view.Window;

import dev.thor.livewallpaper.ui.LinkView;

/**
 * Asks for an https link. It is its own activity because Android gives the keyboard to the screen
 * where an activity was last started, and the last touch was usually on the bottom one.
 */
public class LinkActivity extends Activity implements LinkView.Host {
    static final String LINK = "link";

    private LinkView view;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        view = new LinkView(this, this);
        setContentView(view);
        FullScreen.fill(getWindow(), Color.TRANSPARENT);
        view.field().requestFocus();
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        Runnable action = switch (event.getKeyCode()) {
            case KeyEvent.KEYCODE_BUTTON_A -> this::send;
            case KeyEvent.KEYCODE_BUTTON_Y -> this::paste;
            case KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE -> this::cancel;
            default -> null;
        };
        if (action == null) return super.dispatchKeyEvent(event);
        if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) action.run();
        return true;
    }

    @Override
    public void send() {
        String link = view.field().getText().toString().trim();
        if (link.isEmpty()) {
            view.field().requestFocus();
            return;
        }
        // The field shows "https://" until you type, so many people type only the rest.
        if (!link.contains("://")) link = "https://" + link;
        setResult(RESULT_OK, new Intent().putExtra(LINK, link));
        finish();
    }

    @Override
    public void paste() {
        ClipData clip = getSystemService(ClipboardManager.class).getPrimaryClip();
        if (clip == null || clip.getItemCount() == 0) return;
        CharSequence text = clip.getItemAt(0).coerceToText(this);
        if (text == null) return;
        view.field().setText(text.toString().trim());
        view.field().setSelection(view.field().length());
    }

    @Override
    public void cancel() {
        setResult(RESULT_CANCELED);
        finish();
    }
}
