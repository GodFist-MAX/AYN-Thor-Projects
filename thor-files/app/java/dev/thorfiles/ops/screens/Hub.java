package dev.thorfiles.ops.screens;

import dev.thorfiles.app.Deck;
import dev.thorfiles.app.Prefs;
import dev.thorfiles.app.Registry;
import dev.thorfiles.app.Remover;
import dev.thorfiles.app.Volumes;
import dev.thorfiles.fs.Events;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.Sources;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.ops.Job;
import dev.thorfiles.ops.Ops;
import dev.thorfiles.ui.Work;

import java.io.File;
import java.io.IOException;

/** The one engine of the app, and what ties it to the rest: news about files, places that close or come back, and the settings. */
public final class Hub {
    /** Settings: compare each copy with its original, how many jobs copy at the same time, ask before the trash, and how long it keeps files. */
    static final String CHECK = "check", AT_ONCE = "at_once", ASK = "ask", DAYS = "days";

    /** Set while the engine itself tells the app what to forget. It knows that already. */
    private static final ThreadLocal<Boolean> OWN = new ThreadLocal<>();
    private static Ops ops;

    private Hub() {
    }

    /** From any thread, once the app has started. */
    public static synchronized Ops ops() {
        if (ops == null) ops = make();
        return ops;
    }

    static Prefs prefs() {
        return Prefs.of("ops");
    }

    private static Ops make() {
        Ops o = new Ops(new File(Deck.context().getFilesDir(), "ops"));
        o.remover(Hub::remove);
        o.listen(new Ops.Listener() {
            @Override
            public void changed(String source, String folder) {
                Events.changed(source, folder);
            }

            @Override
            public void vanished(String source, String path) {
                OWN.set(true);
                try {
                    Events.forget(source, path);
                } finally {
                    OWN.remove();
                }
            }
        });
        Events.listen(new Events.Listener() {
            @Override
            public void locked(String source) {
                Work.main(() -> Clip.locked(source));
                for (Job j : o.jobs()) {
                    if (!worksWith(j, source)) continue;
                    j.stop();
                    o.forget(j);
                }
            }

            @Override
            public void forget(String source, String path) {
                Work.main(() -> Clip.forget(source, path));
                if (OWN.get() == null) o.forget(source, path);
            }
        });
        settings(o);
        return o;
    }

    /** Finds out what was going on when the app ended the last time, and goes on listening for cards. On the main thread. */
    public static void start() {
        Ops o = ops();
        Volumes.onChange(o::poke);
        o.start();
    }

    static void settings(Ops o) {
        o.options.checkContent = prefs().is(CHECK, true);
        o.options.transfers = (int) prefs().number(AT_ONCE, 1);
    }

    /** What goes into a private place leaves nothing behind, and only the part with that place knows how. */
    private static void remove(FileSource from, FileItem item, Stop stop) throws IOException {
        Remover r = Registry.get().remover();
        if (r == null) from.delete(item.path, stop);
        else r.remove(from, item, stop);
    }

    /** Whether the job reads or writes something in this place, or in an archive that lies in it. */
    static boolean worksWith(Job j, String source) {
        for (String id : j.sources()) if (isIn(id, source)) return true;
        return false;
    }

    static boolean isIn(String id, String source) {
        try {
            for (Spot s = new Spot(Sources.get(id), "/"); s != null; s = s.source.inside()) if (s.source.id().equals(source)) return true;
            return false;
        } catch (IOException e) {
            return false;
        }
    }
}
