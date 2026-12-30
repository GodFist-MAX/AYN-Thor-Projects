package dev.crossbeat.music;

import android.app.Activity;
import android.app.ActivityOptions;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.hardware.display.DisplayManager;
import android.os.Bundle;
import android.util.Log;
import android.view.Display;

/** Which display shows what. Now Playing is on the default one, the deck on the other when there is one. */
final class Screens {
    private Screens() {}

    /** The second display, or null. */
    static Display second(Context ctx) {
        DisplayManager dm = ctx.getSystemService(DisplayManager.class);
        for (Display d : dm.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION)) {
            if (d.getDisplayId() != Display.DEFAULT_DISPLAY) return d;
        }
        return null;
    }

    /** Whether the app spreads over two displays now. */
    static boolean two(Context ctx) {
        return App.get.prefs.twoScreens() && second(ctx) != null;
    }

    static Bundle on(int display) {
        return ActivityOptions.makeBasic().setLaunchDisplayId(display).toBundle();
    }

    static void openDeck(Activity from) {
        Display d = second(from);
        if (d == null) return;
        start(from, DeckActivity.class, d.getDisplayId());
    }

    /** Starts one of the app's own screens, or brings it to the front of its display. */
    static boolean start(Context from, Class<? extends Activity> screen, int display) {
        try {
            from.startActivity(new Intent(from, screen).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION
                    | Intent.FLAG_ACTIVITY_NO_USER_ACTION), on(display));
            return true;
        } catch (RuntimeException e) {
            // A display that just went away.
            Log.w(App.TAG, "could not start " + screen.getSimpleName() + ": " + e.getClass().getSimpleName());
            return false;
        }
    }

    static Screen of(Context ctx) {
        for (Context c = ctx; c instanceof ContextWrapper; c = ((ContextWrapper) c).getBaseContext()) {
            if (c instanceof Screen) return (Screen) c;
        }
        return null;
    }

    /** The keyboard opens in the window that has the keys: makes sure that's this one first. */
    static void keys(Context ctx, Runnable then) {
        Screen s = of(ctx);
        if (s == null) then.run();
        else s.takeKeys(then);
    }

    static void keysBack(Context ctx) {
        Screen s = of(ctx);
        if (s != null) s.returnKeys();
    }
}
