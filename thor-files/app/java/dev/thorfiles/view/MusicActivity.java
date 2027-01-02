package dev.thorfiles.view;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;

import dev.thorfiles.app.Deck;

/** Behind the music's notification: opens the app with the music in front, and shows nothing itself. */
public final class MusicActivity extends Activity {
    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        Deck.openTool(Music.TOOL);
        Intent i = getPackageManager().getLaunchIntentForPackage(getPackageName());
        if (i != null) startActivity(i);
        finish();
    }
}
