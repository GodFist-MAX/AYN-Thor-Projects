package dev.crossbeat.music;

import android.app.Activity;
import android.os.Bundle;

/**
 * Started on the top display to give it the controller back while a game or another app is up there. It has no
 * window and finishes at once: starting an activity is the only way to move the focus to another display.
 */
public final class FocusActivity extends Activity {
    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        finish();
    }
}
