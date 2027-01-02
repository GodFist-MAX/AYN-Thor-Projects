package dev.thorfiles.ui;

import android.content.Context;
import android.content.res.Configuration;

import java.io.Closeable;
import java.time.LocalTime;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/** Which {@link Look} counts: a skin for the day, one for the night, and what decides between them. */
public final class Theme {
    public enum Mode {
        /** Night when Android is in its dark mode. */
        SYSTEM,
        DAY,
        NIGHT,
        /** Night between two times of the day. */
        CLOCK
    }

    private static final List<Runnable> LISTENERS = new CopyOnWriteArrayList<>();
    private static Mode mode = Mode.SYSTEM;
    private static String day = "paper", night = "ink";
    /** Minutes since midnight. */
    private static int from = 20 * 60, to = 7 * 60;
    private static float textScale = 1;
    private static String made = "";

    private Theme() {
    }

    /** What the user has chosen in the settings. {@link #update} makes it count. */
    public static void choose(Mode m, String daySkin, String nightSkin, int nightFrom, int nightTo, float scale) {
        mode = m;
        day = daySkin;
        night = nightSkin;
        from = nightFrom;
        to = nightTo;
        textScale = Math.max(0.85f, Math.min(1.6f, scale));
    }

    /** How much larger or smaller the user wants text, on top of Android's own setting. */
    public static float textScale() {
        return textScale;
    }

    /**
     * Looks at the choice, at Android's mode and colors and at the clock. Tells everybody if anything is different from
     * before, and returns whether it was.
     */
    public static boolean update(Context c) {
        boolean dark = isNight(c);
        Skin s = skin(c, dark ? night : day, dark);
        String now = s.id + dark + s.ground + s.text + s.a + s.b + s.card + textScale + c.getResources().getConfiguration().fontScale;
        if (now.equals(made)) return false;
        boolean first = made.isEmpty();
        made = now;
        Look.use(new Look(s));
        if (first) return false;
        for (Runnable r : LISTENERS) r.run();
        return true;
    }

    private static boolean isNight(Context c) {
        switch (mode) {
            case DAY:
                return false;
            case NIGHT:
                return true;
            case CLOCK: {
                int now = LocalTime.now().toSecondOfDay() / 60;
                return from <= to ? now >= from && now < to : now >= from || now < to;
            }
            default:
                return (c.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        }
    }

    /** The skin with this id, also the one from Android's own colors. */
    public static Skin skin(Context c, String id, boolean dark) {
        if (id.equals(Skin.MATERIAL)) {
            return Skin.material(dark, c.getColor(android.R.color.system_neutral1_50), c.getColor(android.R.color.system_neutral1_100),
                    c.getColor(android.R.color.system_neutral1_800), c.getColor(android.R.color.system_neutral1_900),
                    c.getColor(android.R.color.system_neutral2_200), c.getColor(android.R.color.system_neutral2_700),
                    c.getColor(android.R.color.system_accent1_200), c.getColor(android.R.color.system_accent1_600),
                    c.getColor(android.R.color.system_accent3_200), c.getColor(android.R.color.system_accent3_600));
        }
        Skin s = Skin.byId(id);
        return s != null ? s : Skin.byId(dark ? "ink" : "paper");
    }

    /**
     * Runs on the main thread after the colors or the text size changed. Screens and overlays don't need it, because
     * they are built again.
     */
    public static Closeable onChange(Runnable r) {
        LISTENERS.add(r);
        return () -> LISTENERS.remove(r);
    }
}
