package dev.thorfiles.nav;

import dev.thorfiles.app.Prefs;
import dev.thorfiles.fs.Events;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.ui.Work;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Remembers for every folder how it is shown. What is set for a folder and all folders in it counts for those without a
 * choice of their own, and what is set for everything counts for the rest.
 */
final class Views {
    private static final String ALL = "all", LAST = "last", OWN = "own ", INSIDE = "in ";
    private static final int MOST = 500, LESS = 100;
    /** For private places. Nothing about them is written down. */
    private static final Map<String, ViewMode> SECRET = new HashMap<>();

    static {
        Events.listen(new Events.Listener() {
            @Override
            public void locked(String source) {
                Work.main(SECRET::clear);
            }
        });
    }

    private Views() {
    }

    private static Prefs prefs() {
        return Prefs.of("views");
    }

    static ViewMode of(Spot folder) {
        ViewMode own = get(folder, OWN);
        if (own != null) return own;
        for (Spot s = folder; s != null; s = Closed.up(s)) {
            ViewMode m = get(s, INSIDE);
            if (m != null) return m;
        }
        return usual();
    }

    /** For folders without a choice of their own. */
    static ViewMode usual() {
        String all = prefs().text(ALL, null);
        return all == null ? ViewMode.NORMAL : ViewMode.parse(all);
    }

    private static ViewMode get(Spot folder, String how) {
        String key = how + folder.save();
        if (folder.isPrivate()) return SECRET.get(key);
        String s = prefs().text(key, null);
        return s == null ? null : ViewMode.parse(s.substring(s.indexOf(' ') + 1));
    }

    private static void put(Spot folder, String how, ViewMode m) {
        String key = how + folder.save();
        if (folder.isPrivate()) {
            if (m == null) SECRET.remove(key);
            else SECRET.put(key, m);
            return;
        }
        Prefs p = prefs();
        if (m == null) {
            p.remove(key);
            return;
        }
        // The number in front says which ones are the oldest.
        long n = p.number(LAST, 0) + 1;
        p.put(LAST, n).put(key, n + " " + m.save());
        if (n % LESS == 0) tidy(p);
    }

    private static void tidy(Prefs p) {
        Map<String, Long> ages = new HashMap<>();
        for (Map.Entry<String, ?> e : p.all().entrySet()) {
            if (!e.getKey().startsWith(OWN) && !e.getKey().startsWith(INSIDE)) continue;
            String s = String.valueOf(e.getValue());
            try {
                ages.put(e.getKey(), Long.parseLong(s.substring(0, Math.max(0, s.indexOf(' ')))));
            } catch (NumberFormatException x) {
                ages.put(e.getKey(), 0L);
            }
        }
        if (ages.size() <= MOST) return;
        List<String> keys = new ArrayList<>(ages.keySet());
        keys.sort((a, b) -> Long.compare(ages.get(a), ages.get(b)));
        for (String k : keys.subList(0, keys.size() - MOST + LESS)) p.remove(k);
    }

    /** For this folder alone. */
    static void folder(Spot folder, ViewMode m) {
        put(folder, OWN, m);
    }

    /** For this folder and everything in it. What was set for folders in it before is forgotten. */
    static void inside(Spot folder, ViewMode m) {
        forget(folder);
        put(folder, INSIDE, m);
    }

    /** For everything, and every other choice is forgotten. A filter would hide files all over the device, so it stays out. */
    static void everywhere(ViewMode m) {
        SECRET.clear();
        prefs().clear();
        prefs().put(ALL, m.only("", Collections.emptySet()).save());
    }

    private static void forget(Spot folder) {
        String start = folder.save(), below = start.endsWith("/") ? start : start + "/";
        if (folder.isPrivate()) {
            SECRET.keySet().removeIf(k -> lies(k, start, below));
            return;
        }
        Prefs p = prefs();
        for (String k : p.keys()) if (lies(k, start, below)) p.remove(k);
    }

    private static boolean lies(String key, String start, String below) {
        int i = key.indexOf(' ') + 1;
        return i > 0 && (key.startsWith(below, i) || key.substring(i).equals(start));
    }
}
