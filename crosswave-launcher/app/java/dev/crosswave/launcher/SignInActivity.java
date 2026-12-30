package dev.crosswave.launcher;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.os.Bundle;

import dev.crossbeat.core.GoogleAccount;

/** Android's Google account chooser, and Google's consent screen over it, for the user's YouTube playlists and likes. */
public class SignInActivity extends Activity {
    private static final int CHOOSE = 1;

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        if (saved != null) return;
        try {
            startActivityForResult(GoogleAccount.chooser(), CHOOSE);
        } catch (ActivityNotFoundException e) {
            Tunes.say("This device has no Google accounts.");
            finish();
        }
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        if (result != RESULT_OK || data == null) {
            finish();
            return;
        }
        Tunes.get().account.signIn(this, data, error -> {
            Tunes.say(error == null ? "Signed in to YouTube" : error.getMessage());
            finish();
        });
    }
}
