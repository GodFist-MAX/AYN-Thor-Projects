package dev.crosswave.launcher;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;

import java.io.IOException;
import java.io.InputStream;

/** Android's document picker, for TikTok's "Download your data" file and for a file with YouTube settings. */
public class PickActivity extends Activity {
    static final String EXTRA_WHAT = "dev.crosswave.launcher.WHAT";
    static final String TIKTOK = "tiktok", YOUTUBE = "youtube";
    private static final int PICK = 1;

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        if (saved != null) return;
        // Cloud drives and older file managers often don't know better than octet-stream.
        String[] types = {"application/json", "application/zip", "application/x-zip-compressed", "application/octet-stream", "text/plain"};
        try {
            startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("*/*").putExtra(Intent.EXTRA_MIME_TYPES, types), PICK);
        } catch (ActivityNotFoundException e) {
            Tunes.say("This device has no file picker.");
            finish();
        }
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        Uri file = result == RESULT_OK && data != null ? data.getData() : null;
        if (file == null) {
            finish();
            return;
        }
        boolean youtube = YOUTUBE.equals(getIntent().getStringExtra(EXTRA_WHAT));
        Tunes.run(() -> {
            // Android lets this app read the file only while this activity is there, so it closes once the file is open.
            InputStream in = null;
            try {
                in = getContentResolver().openInputStream(file);
            } catch (IOException | RuntimeException ignored) {
                // reported as a file that can't be opened
            }
            runOnUiThread(this::finish);
            if (youtube) Tunes.get().readYouTubeSettings(in);
            else Tunes.get().importTikTok(in);
        });
    }
}
