package dev.crossbeat.music;

import android.content.Context;
import android.content.SharedPreferences;

/** The few settings that are only switches. Keys and tokens are never here; the core encrypts those. */
final class Prefs {
    private final SharedPreferences p;

    Prefs(Context ctx) {
        p = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE);
    }

    /** Now Playing on the top screen and the deck on the bottom one, when there are two. */
    boolean twoScreens() {
        return p.getBoolean("twoScreens", true);
    }

    void twoScreens(boolean on) {
        p.edit().putBoolean("twoScreens", on).apply();
    }

    /** Lists short clips and game sounds too. */
    boolean everything() {
        return p.getBoolean("everything", false);
    }

    void everything(boolean on) {
        p.edit().putBoolean("everything", on).apply();
    }

    /** Now Playing shows the lyrics beside the song. */
    boolean lyrics() {
        return p.getBoolean("lyrics", false);
    }

    void lyrics(boolean on) {
        p.edit().putBoolean("lyrics", on).apply();
    }

    /** Each line's sound and translation show under it, where there is something to translate. */
    boolean translate() {
        return p.getBoolean("translate", false);
    }

    void translate(boolean on) {
        p.edit().putBoolean("translate", on).apply();
    }

    /** Whether the app asked for it before, so it doesn't bring it up by itself again. */
    boolean asked(String permission) {
        return p.getBoolean("asked:" + permission, false);
    }

    void setAsked(String permission) {
        p.edit().putBoolean("asked:" + permission, true).apply();
    }

    /** Whether the user said no to it, and not just closed the question. */
    boolean refused(String permission) {
        return p.getBoolean("refused:" + permission, false);
    }

    void refused(String permission, boolean on) {
        if (on != refused(permission)) p.edit().putBoolean("refused:" + permission, on).apply();
    }
}
