package dev.thorfiles.vault;

import android.os.SystemClock;

import dev.thorfiles.app.Form;
import dev.thorfiles.app.Life;
import dev.thorfiles.app.Prefs;
import dev.thorfiles.ui.Work;

/** Locks something a while after the app was left, and when the screen goes dark, as the user wants it. */
final class Away implements Life {
    private static final String AFTER = "after", DARK = "dark", NEVER = "never";

    private final Prefs prefs;
    private final String normal;
    private final Runnable lock;
    /** When the app was left, or 0 while it shows. */
    private long left;

    /** Normal is in seconds, as long as the user hasn't chosen anything else. */
    Away(Prefs prefs, int normal, Runnable lock) {
        this.prefs = prefs;
        this.normal = String.valueOf(normal);
        this.lock = lock;
    }

    /** In milliseconds, or less than 0 for never. */
    private long time() {
        String s = prefs.text(AFTER, normal);
        return s.equals(NEVER) ? -1 : Long.parseLong(s) * 1000;
    }

    @Override
    public void back() {
        left = SystemClock.elapsedRealtime();
        if (time() >= 0) Work.later(time(), lock);
    }

    /** Whether the app was away for too long. Android can stop it in the background, and then nothing was locked in time. */
    boolean tooLong() {
        return left > 0 && time() >= 0 && SystemClock.elapsedRealtime() - left >= time();
    }

    @Override
    public void front() {
        boolean now = tooLong();
        left = 0;
        Work.never(lock);
        if (now) lock.run();
    }

    @Override
    public void dark() {
        if (prefs.is(DARK, true)) lock.run();
    }

    /** The lines for the settings. At once is only for what other apps don't have to read from after they were opened. */
    void lines(Form f, boolean atOnce) {
        String[] times = {"10", "After 10 seconds", "60", "After 1 minute", "300", "After 5 minutes", "900", "After 15 minutes", "3600", "After an hour", NEVER, "Not by itself"};
        if (atOnce) {
            times[0] = "0";
            times[1] = "At once";
        }
        f.choice(prefs, AFTER, normal, "Lock after leaving the app", null, null, times);
        f.toggle(prefs, DARK, true, "Lock when the screen goes dark", null);
    }
}
