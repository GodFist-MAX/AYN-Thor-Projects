package dev.anideck.app;

import android.app.Activity;
import android.content.pm.ActivityInfo;
import android.content.res.Configuration;
import android.provider.Settings;

/**
 * Which way round an episode shows. It turns with the phone. With auto-rotate off it opens sideways, as AniDeck does on
 * a phone. The player's turn button switches between upright and sideways until the player closes.
 */
final class Turn {
    private int held = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED;

    int orientation(Activity a) {
        if (held != ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED) return held;
        boolean auto = Settings.System.getInt(a.getContentResolver(), Settings.System.ACCELEROMETER_ROTATION, 0) == 1;
        return auto ? ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED : ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE;
    }

    void flip(Activity a) {
        boolean sideways = a.getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
        held = sideways ? ActivityInfo.SCREEN_ORIENTATION_PORTRAIT : ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE;
    }

    void release() {
        held = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED;
    }
}
