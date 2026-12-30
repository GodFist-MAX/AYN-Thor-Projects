package dev.crosswave.launcher;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.widget.Toast;

/** Android's share menu: keeps a TikTok link for the Music section, and goes right back to the app it came from. */
public class ShareActivity extends Activity {
    private static final int MAX = 20_000;

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        if (saved == null) {
            String text = extra(Intent.EXTRA_TEXT), subject = extra(Intent.EXTRA_SUBJECT);
            Tunes.run(() -> {
                String note = Tunes.get().share(text, subject);
                App.I.main.post(() -> Toast.makeText(App.I, note, Toast.LENGTH_LONG).show());
            });
        }
        finish();
    }

    /** Anything can come from another app, a broken intent too. */
    private String extra(String key) {
        try {
            CharSequence s = getIntent().getCharSequenceExtra(key);
            return s == null ? null : s.subSequence(0, Math.min(s.length(), MAX)).toString();
        } catch (RuntimeException e) {
            return null;
        }
    }
}
