package dev.thor.livewallpaper;

import android.content.SharedPreferences;

import java.util.HashSet;
import java.util.Set;

/** Which file each Thor screen plays, and the frame caps. */
public final class Assignments {
    public static final String PREFS = "thor_wallpapers";
    public static final int DISPLAY_TOP = 0;
    public static final int DISPLAY_BOTTOM = 4;

    public enum Target {
        TOP,
        BOTTOM,
        SPAN
    }

    public static final class State {
        public final String topId;
        public final String bottomId;
        public final String spanId;
        public final int lkdFps;
        public final int otherFps;
        public final Set<String> displays;

        State(String topId, String bottomId, String spanId, int lkdFps, int otherFps, Set<String> displays) {
            this.topId = topId == null ? "" : topId;
            this.bottomId = bottomId == null ? "" : bottomId;
            this.spanId = spanId == null ? "" : spanId;
            this.lkdFps = lkdFps;
            this.otherFps = otherFps;
            this.displays = displays;
        }

        public boolean span() {
            return !spanId.isEmpty();
        }
    }

    private Assignments() {
    }

    public static State read(SharedPreferences prefs) {
        Set<String> seen = prefs.getStringSet("displays", new HashSet<>());
        return new State(
                prefs.getString("slot0", ""),
                prefs.getString("slot4", ""),
                prefs.getString("span", ""),
                lkdFps(prefs.getInt("fpsLkd", 16)),
                otherFps(prefs.getInt("fpsOther", 30)),
                new HashSet<>(seen));
    }

    public static void assign(SharedPreferences prefs, Target target, String id) {
        prefs.edit().putString(key(target), id == null ? "" : id).apply();
    }

    public static void setLkdFps(SharedPreferences prefs, int fps) {
        prefs.edit().putInt("fpsLkd", lkdFps(fps)).apply();
    }

    public static void setOtherFps(SharedPreferences prefs, int fps) {
        prefs.edit().putInt("fpsOther", otherFps(fps)).apply();
    }

    public static void noteDisplay(SharedPreferences prefs, int displayId) {
        Set<String> next = new HashSet<>(prefs.getStringSet("displays", new HashSet<>()));
        next.add(Integer.toString(displayId));
        prefs.edit().putStringSet("displays", next).apply();
    }

    public static int lkdFps(int fps) {
        if (fps < 1) return 16;
        return Math.min(fps, 60);
    }

    public static int otherFps(int fps) {
        return fps >= 60 ? 60 : 30;
    }

    private static String key(Target target) {
        return switch (target) {
            case TOP -> "slot0";
            case BOTTOM -> "slot4";
            case SPAN -> "span";
        };
    }
}
