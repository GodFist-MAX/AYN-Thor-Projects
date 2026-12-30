package dev.thor.livewallpaper;

import android.content.SharedPreferences;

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

        State(String topId, String bottomId, String spanId, int lkdFps, int otherFps) {
            this.topId = topId == null ? "" : topId;
            this.bottomId = bottomId == null ? "" : bottomId;
            this.spanId = spanId == null ? "" : spanId;
            this.lkdFps = lkdFps;
            this.otherFps = otherFps;
        }

        public boolean span() {
            return !spanId.isEmpty();
        }

        /** The wallpaper one display plays, or "" for black. A span covers both screens. */
        public String idOn(int displayId) {
            if (span()) return spanId;
            return displayId == DISPLAY_BOTTOM ? bottomId : topId;
        }

        /**
         * These assignments with one change. Putting a wallpaper on one screen takes the span down,
         * because the span would cover it. The other screen goes back to its own wallpaper.
         */
        public State with(Target target, String id) {
            return switch (target) {
                case TOP -> new State(id, bottomId, "", lkdFps, otherFps);
                case BOTTOM -> new State(topId, id, "", lkdFps, otherFps);
                case SPAN -> new State(topId, bottomId, id, lkdFps, otherFps);
            };
        }
    }

    private Assignments() {
    }

    public static State read(SharedPreferences prefs) {
        return new State(
                prefs.getString("slot0", ""),
                prefs.getString("slot4", ""),
                prefs.getString("span", ""),
                lkdFps(prefs.getInt("fpsLkd", 16)),
                otherFps(prefs.getInt("fpsOther", 30)));
    }

    public static void assign(SharedPreferences prefs, Target target, String id) {
        prefs.edit().putString(key(target), id == null ? "" : id).apply();
    }

    /** Puts a wallpaper on a target so that it shows. See {@link State#with}. */
    public static void put(SharedPreferences prefs, Target target, String id) {
        State next = read(prefs).with(target, id);
        prefs.edit()
                .putString(key(Target.TOP), next.topId)
                .putString(key(Target.BOTTOM), next.bottomId)
                .putString(key(Target.SPAN), next.spanId)
                .apply();
    }

    public static void setLkdFps(SharedPreferences prefs, int fps) {
        prefs.edit().putInt("fpsLkd", lkdFps(fps)).apply();
    }

    public static void setOtherFps(SharedPreferences prefs, int fps) {
        prefs.edit().putInt("fpsOther", otherFps(fps)).apply();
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
