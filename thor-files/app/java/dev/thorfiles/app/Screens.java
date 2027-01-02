package dev.thorfiles.app;

import android.app.Activity;
import android.app.ActivityOptions;
import android.content.Context;
import android.content.Intent;
import android.hardware.display.DisplayManager;
import android.os.Bundle;
import android.view.Display;

/** The device's two displays. Their numbers differ between devices, so they are always looked up. */
public final class Screens {
    private static final String BOTH = "both";

    private Screens() {
    }

    /** The bottom display, or null if there is none or it is off. */
    public static Display bottom(Context c) {
        DisplayManager dm = c.getSystemService(DisplayManager.class);
        for (Display d : dm.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION)) {
            if (d.getDisplayId() == Display.DEFAULT_DISPLAY || (d.getFlags() & Display.FLAG_PRIVATE) != 0) continue;
            if (d.getState() != Display.STATE_OFF) return d;
        }
        return null;
    }

    public static boolean isTop(Display d) {
        return d == null || d.getDisplayId() == Display.DEFAULT_DISPLAY;
    }

    /** Options for startActivity that open it on that display. Null is the top one. */
    public static Bundle on(Display d) {
        return ActivityOptions.makeBasic().setLaunchDisplayId(d == null ? Display.DEFAULT_DISPLAY : d.getDisplayId()).toBundle();
    }

    /**
     * Starts the second activity on the bottom display, if the user wants both. Opened on the bottom display, the app
     * stays there, because something else may run on top.
     */
    static boolean bringSecond(MainActivity main) {
        Display bottom = bottom(main);
        if (!Prefs.of("deck").is(BOTH, true)) {
            for (DeckActivity a : Show.activities()) if (a != main) a.endAlone();
            return false;
        }
        if (bottom == null || !isTop(main.getDisplay())) return false;
        start(main, SecondActivity.class, bottom);
        return true;
    }

    private static void start(Activity from, Class<?> what, Display where) {
        from.startActivity(new Intent(from, what).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION), on(where));
    }

    static void use(boolean both) {
        Prefs.of("deck").put(BOTH, both);
        Activity now = Deck.activity();
        if (now == null) return;
        if (both) {
            boolean top = isTop(now.getDisplay());
            Display other = top ? bottom(now) : null;
            if (top && other == null) return;
            start(now, now instanceof MainActivity ? SecondActivity.class : MainActivity.class, other);
            return;
        }
        for (DeckActivity a : Show.activities()) if (a != now) a.endAlone();
    }

    /** Ends the app on all displays. What runs in the background goes on. */
    static void leave() {
        for (DeckActivity a : Show.activities()) if (!a.isFinishing()) a.finish();
    }
}
