package dev.thorfiles.elevated;

import android.content.Context;
import android.os.Bundle;

import rikka.shizuku.ShizukuProvider;
import rikka.sui.Sui;

/**
 * Shizuku says hello here, once, when the app has started. While the user hasn't turned it on, that is only put aside:
 * the app then doesn't answer and talks to nobody.
 */
public final class ShizukuDoor extends ShizukuProvider {
    private static ShizukuDoor me;
    private Bundle waiting;
    private boolean open;

    private static boolean on(Context c) {
        return c.getSharedPreferences(Link.PREFS, Context.MODE_PRIVATE).getBoolean(ShizukuLink.ID, false);
    }

    @Override
    public boolean onCreate() {
        me = this;
        open = on(getContext());
        if (!open) disableAutomaticSuiInitialization();
        return super.onCreate();
    }

    @Override
    public synchronized Bundle call(String method, String arg, Bundle extras) {
        if (open || !METHOD_SEND_BINDER.equals(method)) return super.call(method, arg, extras);
        waiting = extras;
        return new Bundle();
    }

    /** The user has turned Shizuku on. */
    static void open() {
        ShizukuDoor door = me;
        if (door == null) return;
        synchronized (door) {
            if (door.open) return;
            door.open = true;
            if (!Sui.isSui()) Sui.init(door.getContext().getPackageName());
            if (door.waiting != null) door.call(METHOD_SEND_BINDER, null, door.waiting);
            door.waiting = null;
        }
    }
}
