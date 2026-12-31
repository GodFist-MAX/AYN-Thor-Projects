package dev.thor.livewallpaper;

import static org.robolectric.Shadows.shadowOf;

import android.hardware.display.DisplayManager;
import android.view.Display;

import org.robolectric.RuntimeEnvironment;
import org.robolectric.shadows.ShadowDisplayManager;
import org.robolectric.shadows.ShadowLooper;
import org.robolectric.util.ReflectionHelpers;
import org.robolectric.util.ReflectionHelpers.ClassParameter;

/** The Thor's displays. */
final class Screens {
    private static final int TYPE_INTERNAL = 1; // hidden in Display

    private static int bottom;

    private Screens() {
    }

    static void top() {
        ShadowDisplayManager.changeDisplay(Display.DEFAULT_DISPLAY, "w1920dp-h1080dp-land-mdpi");
    }

    static void turnTop(boolean on) {
        turn(Display.DEFAULT_DISPLAY, on);
    }

    static void turnBottom(boolean on) {
        turn(bottom, on);
    }

    private static void turn(int id, boolean on) {
        Display display = RuntimeEnvironment.getApplication().getSystemService(DisplayManager.class).getDisplay(id);
        shadowOf(display).setState(on ? Display.STATE_ON : Display.STATE_OFF);
        ShadowLooper.idleMainLooper();
    }

    /** 1240×1080. Display 4 the first time in a test. Android never uses the number of a removed display again. */
    static void addBottom() {
        bottom = addPresentationDisplay();
        while (bottom < Assignments.DISPLAY_BOTTOM) {
            removeBottom();
            bottom = addPresentationDisplay();
        }
        ShadowLooper.idleMainLooper();
    }

    static void removeBottom() {
        ShadowDisplayManager.removeDisplay(bottom);
    }

    /**
     * ShadowDisplayManager.addDisplay announces the display before a test can set its flags, and a
     * Display keeps the flags it was created with. So this sets them first.
     */
    private static int addPresentationDisplay() {
        Object info = ReflectionHelpers.callStaticMethod(ShadowDisplayManager.class, "createDisplayInfo",
                ClassParameter.from(String.class, "w1240dp-h1080dp-land-mdpi"),
                ClassParameter.from(Integer.class, null),
                ClassParameter.from(String.class, "bottom"),
                ClassParameter.from(int.class, TYPE_INTERNAL));
        int flags = ReflectionHelpers.getField(info, "flags");
        ReflectionHelpers.setField(info, "flags", flags | Display.FLAG_PRESENTATION);
        Object displays = ReflectionHelpers.callStaticMethod(ShadowDisplayManager.class, "getShadowDisplayManagerGlobal");
        return ReflectionHelpers.callInstanceMethod(displays, "addDisplay", ClassParameter.from(info.getClass(), info));
    }
}
