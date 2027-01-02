package dev.thorfiles.ops.screens;

import android.provider.Settings;

import dev.thorfiles.app.Deck;
import dev.thorfiles.app.Prefs;
import dev.thorfiles.app.Registry;
import dev.thorfiles.app.Remover;
import dev.thorfiles.app.Tool;
import dev.thorfiles.app.Volumes;
import dev.thorfiles.fs.Events;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.Sources;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.ops.Job;
import dev.thorfiles.ops.Ops;
import dev.thorfiles.ops.Trash;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.ui.Work;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** The one engine of the app, and what ties it to the rest: news about files, places that close or come back, and the settings. */
public final class Hub {
    /** Settings: compare each copy with its original, how many jobs copy at the same time, ask before the trash, and how long it keeps files. */
    static final String CHECK = "check", AT_ONCE = "at_once", ASK = "ask", DAYS = "days";

    private static final long SOON = 60_000, DAY = 24 * 3_600_000;
    /** A device whose battery was empty thinks that it is 1970. What was deleted then isn't old. */
    private static final long NO_CLOCK = 1_577_836_800_000L;
    private static final Runnable EXPIRE = Hub::expire;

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
            public void moved(String source, String from, String toSource, String to) {
                Events.moved(source, from, toSource, to);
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

    /** Everything that this part adds to the app. */
    public static void register(Registry r) {
        Ops o = ops();
        Board board = new Board(o);
        o.listen(board);
        r.jobs(new Queue());
        r.life(board);
        Acts.register(r, board);
        r.tool(new Tool(Tasks.ID, "Tasks", "What is being copied, moved or deleted, and the way back", Icons.CLOCK, state -> new Tasks(board)));
        r.tool(new Tool(Bin.ID, "Trash", "Bring back what was deleted or replaced", Icons.TRASH, state -> new Bin(board)));
        r.settings(new OpsSettings());
        Volumes.onChange(o::poke);
        o.start();
        Work.later(SOON, EXPIRE);
    }

    /** Deletes what has been in the trash of the device and its cards for longer than the user wants. Never anything by itself. */
    static void expire() {
        Work.never(EXPIRE);
        long days = Long.parseLong(prefs().text(DAYS, "0")), now = System.currentTimeMillis();
        if (days <= 0) return;
        Work.later(DAY, EXPIRE);
        // Somebody has set the clock by hand, such as ahead for a game. Then it can't tell how long something has been there.
        if (Settings.Global.getInt(Deck.context().getContentResolver(), Settings.Global.AUTO_TIME, 0) == 0) return;
        List<FileSource> volumes = new ArrayList<>(Volumes.all());
        Work.run(stop -> {
            List<Trash.Item> old = new ArrayList<>();
            for (FileSource s : volumes) {
                for (Trash.Item i : Trash.list(s, "/", stop)) if (i.since() > NO_CLOCK && i.since() < now - days * DAY) old.add(i);
            }
            return old;
        }, old -> {
            if (!old.isEmpty()) ops().expire(old);
        }, e -> { });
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
