package dev.thorfiles.cloud;

import android.os.SystemClock;

import dev.thorfiles.app.Prefs;
import dev.thorfiles.fs.Space;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.ui.Texts;
import dev.thorfiles.ui.Work;

import java.io.IOException;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * How full the accounts are. Nothing asks a service for that before somebody works with the account, and then only every
 * few minutes, or some seconds after this app has changed something there. In between and after a restart, the last
 * answer counts.
 */
final class Rooms {
    private static final long OFTEN = 5 * 60_000, SOON = 10_000;
    private static final Prefs KEPT = Prefs.of("cloud");
    private static final String TOTAL = "total ", FREE = "free ";
    private static final Map<String, Long> ASKED = new ConcurrentHashMap<>();
    private static final Set<String> PLANNED = ConcurrentHashMap.newKeySet();

    private Rooms() {
    }

    static boolean known(Account a) {
        return KEPT.number(TOTAL + a.id, -1) > 0;
    }

    static String free(Account a) {
        return Texts.size(KEPT.number(FREE + a.id, 0)) + " free";
    }

    static String words(Account a) {
        return free(a) + " of " + Texts.size(KEPT.number(TOTAL + a.id, 0));
    }

    /** From 0 to 1, or -1 if nobody knows. */
    static double used(Account a) {
        return known(a) ? 1 - KEPT.number(FREE + a.id, 0) / (double) KEPT.number(TOTAL + a.id, 1) : -1;
    }

    /** Somebody works with this account. Comes often and on any thread. */
    static void look(Account a, Runnable changed) {
        boolean old = a.branch.spaceOld();
        Long last = ASKED.get(a.id);
        long wait = last == null ? 0 : last + (old ? SOON : OFTEN) - SystemClock.elapsedRealtime();
        if (wait <= 0) ask(a, changed);
        else if (old && PLANNED.add(a.id)) Work.later(wait, () -> {
            PLANNED.remove(a.id);
            ask(a, changed);
        });
    }

    private static void ask(Account a, Runnable changed) {
        if (!a.signedIn()) return;
        ASKED.put(a.id, SystemClock.elapsedRealtime());
        Work.run(() -> {
            try {
                Space s = a.branch.space("/", Stop.NEVER);
                if (s == null || s.total == KEPT.number(TOTAL + a.id, -1) && s.free == KEPT.number(FREE + a.id, -1)) return;
                KEPT.put(TOTAL + a.id, s.total).put(FREE + a.id, s.free);
                changed.run();
            } catch (IOException e) {
                // The last answer still counts.
            }
        });
    }

    /** Forgets the accounts that are gone. */
    static void clean(Accounts accounts) {
        for (String key : KEPT.keys()) {
            int i = key.indexOf(' ');
            if (i > 0 && accounts.of(key.substring(i + 1)) == null) KEPT.remove(key);
        }
    }
}
