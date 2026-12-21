package dev.anideck.app;

import android.app.Activity;
import android.app.ActivityOptions;
import android.content.Context;
import android.graphics.Rect;
import android.hardware.display.DisplayManager;
import android.os.Build;
import android.os.Bundle;
import android.view.Display;
import android.view.Surface;

/**
 * The screens AniDeck runs on: the Thor's main (top) display and its built-in second (bottom) display,
 * or a phone's one screen at a time (the Razr's inner screen, or its cover screen while it's folded).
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

    /** The second built-in screen, or null on single-screen devices. */
    static Display bottom(Context c) {
        DisplayManager dm = c.getSystemService(DisplayManager.class);
        if (dm == null) return null;
        for (Display d : dm.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION)) {
            if (d.getDisplayId() != Display.DEFAULT_DISPLAY && (d.getFlags() & Display.FLAG_PRIVATE) == 0) return d;
        }
        return null;
    }

    /** AYN's handhelds ("AYN Thor"). */
    static boolean thor() {
        return Build.MODEL != null && Build.MODEL.startsWith("AYN");
    }

    /**
     * A landscape handheld like the Thor, where AniDeck stays in landscape with the system bars hidden.
     * Anything else is a phone, whose pages turn with it: an upright screen, or about square like the Razr's cover screen.
     */
    static boolean handheld(Activity a) {
        if (thor() || bottom(a) != null) return true;
        Display d = a.getDisplay();
        if (d == null) return false;
        Rect r = a.getWindowManager().getMaximumWindowMetrics().getBounds();
        boolean turned = d.getRotation() == Surface.ROTATION_90 || d.getRotation() == Surface.ROTATION_270;
        int across = turned ? r.height() : r.width(), down = turned ? r.width() : r.height();
        return across > down * 1.2f;
    }

    /** A long screen, like a phone's, where an episode fills far more of it sideways; the Razr's cover screen is about square. */
    static boolean elongated(Activity a) {
        Rect r = a.getWindowManager().getMaximumWindowMetrics().getBounds();
        int lo = Math.min(r.width(), r.height()), hi = Math.max(r.width(), r.height());
        return lo > 0 && hi >= lo * 1.5f;
    }
}
