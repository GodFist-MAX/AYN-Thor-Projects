package dev.thorfiles.app;

import android.app.ActivityOptions;
import android.content.Context;
import android.hardware.display.DisplayManager;
import android.os.Bundle;
import android.view.Display;

/** The device's two screens. Their numbers differ between devices, so they are always looked up. */
public final class Screens {
    private Screens() {
    }

    /** The second screen, or null if there is none or it is off. */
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

    /** Options for startActivity that open it on that screen. */
    public static Bundle on(Display d) {
        return ActivityOptions.makeBasic().setLaunchDisplayId(d == null ? Display.DEFAULT_DISPLAY : d.getDisplayId()).toBundle();
    }
}
