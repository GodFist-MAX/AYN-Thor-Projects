package dev.thorfiles.app;

import android.content.Intent;
import android.net.Uri;
import android.os.Environment;
import android.provider.Settings;

import dev.thorfiles.fs.Events;
import dev.thorfiles.fs.FileSource;

/** Android's permission to see all files, without which the app has nothing to show. */
public final class Access {
    private static Boolean had;

    private Access() {
    }

    public static boolean has() {
        return Environment.isExternalStorageManager();
    }

    /** Opens the page of Android's settings with the switch. */
    public static void ask() {
        Uri app = Uri.parse("package:" + Deck.context().getPackageName());
        Deck.start(new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, app), null);
    }

    /** Notices that the user has allowed it, or has taken it back. */
    static void look() {
        boolean now = has();
        if (had != null && had == now) return;
        had = now;
        Volumes.look();
        for (FileSource s : Volumes.all()) Events.changed(s.id(), "/");
        Deck.home().access();
        for (Show.Entry e : Show.stack()) if (e.screen instanceof Welcome) ((Welcome) e.screen).access();
    }
}
