package dev.anideck.app;

import android.app.Activity;
import android.app.ActivityOptions;
import android.content.Context;
import android.os.Bundle;
import android.view.Display;

/**
 * The Galaxy A15's one screen. It takes the place of AniDeck's Screens, which would treat a TV that the phone mirrors
 * to as a second built-in screen and lock the phone in landscape.
 */
final class Screens {
    private Screens() {
    }

    static Bundle on(int displayId) {
        return ActivityOptions.makeBasic().setLaunchDisplayId(displayId).toBundle();
    }

    static Bundle top() {
        return on(Display.DEFAULT_DISPLAY);
    }

    static Display bottom(Context c) {
        return null;
    }

    static boolean thor() {
        return false;
    }

    static boolean handheld(Activity a) {
        return false;
    }
}
