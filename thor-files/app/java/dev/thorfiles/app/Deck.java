package dev.thorfiles.app;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;

import dev.thorfiles.R;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.nav.Home;
import dev.thorfiles.ui.Say;
import dev.thorfiles.ui.Stages;
import dev.thorfiles.ui.Work;

import java.io.IOException;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/**
 * The app as its parts see it: the screens, the two panes, and the questions that come up everywhere. Only for the main
 * thread, except where a comment says otherwise.
 */
public final class Deck {
    static Context app;
    private static Home home;

    private Deck() {
    }

    static void start(Context c) {
        app = c.getApplicationContext();
    }

    static Home home() {
        if (home == null) home = new Home();
        return home;
    }

    /** The app's context, for resources and system services. From any thread. */
    public static Context context() {
        return app;
    }

    // Screens.

    /** Shows a screen above everything that is there. */
    public static void open(Screen s) {
        Show.open(s, null, null);
    }

    /** Shows a {@link Tool}. If it is open already, it comes to the front as it is. */
    public static void openTool(String id) {
        String maker = "tool " + id;
        for (Show.Entry e : Show.stack()) {
            if (!maker.equals(e.maker)) continue;
            // What lies above it would hide it.
            List<Show.Entry> all = Show.stack();
            for (int i = all.size() - 1; all.get(i) != e; i--) {
                if (!all.get(i).screen.back()) return;
                all.get(i).screen.close();
            }
            return;
        }
        for (Tool t : Registry.get().tools) {
            if (t.id.equals(id)) Show.open(t.open(null), maker, null);
        }
    }

    /** Opens a page of the settings, or the list of pages with null. */
    public static void settings(String page) {
        Show.open(new Settings(page), null, null);
        Stages.use(Stages.of(page != null));
    }

    /** Opens a file with what fits best, and a folder in the pane in use. Around: the files for next and previous, or none. */
    public static void openFile(Spot file, FileItem item, List<FileItem> around) {
        if (item.folder) show(file);
        else Openings.open(file, item, around, false);
    }

    /** The same, to change it. */
    public static void editFile(Spot file, FileItem item) {
        Openings.open(file, item, Collections.emptyList(), true);
    }

    /** The same when only the place is known. */
    public static void openFile(Spot file) {
        Openings.open(file, false);
    }

    /** Shows the inside of a file or a special folder in the pane in use. */
    public static void lookInside(FolderFile f, Spot file) {
        Openings.lookInside(f, file, front());
    }

    /** Asks with what to open it. */
    public static void openAs(Spot file, FileItem item, List<FileItem> around) {
        Openings.openAs(file, item, around);
    }

    /** Hands the file to another app. It may only read it. */
    public static void openElsewhere(Spot file, FileItem item) {
        Outside.open(file, item);
    }

    public static void share(FileSource source, List<FileItem> items) {
        Outside.share(source, items);
    }

    /** The menu that a pane has for these files, for a screen that shows them. */
    public static void menu(Pick p) {
        home().menu(p);
    }

    // Panes.

    /** The pane in use. */
    public static Pane front() {
        return home().front();
    }

    public static Pane other() {
        return home().other();
    }

    public static Pane first() {
        return home().first();
    }

    public static Pane second() {
        return home().second();
    }

    /** Closes all screens and opens the folder in the pane in use. */
    public static void show(Spot folder) {
        Show.closeAll();
        front().go(folder);
    }

    /** Closes all screens and shows the file or folder in the folder that it lies in. */
    public static void showItem(Spot item) {
        Spot up = item.up();
        if (up == null) {
            show(item);
            return;
        }
        Show.closeAll();
        // The top of an archive lies in the folder that holds the archive.
        Spot in = FilePath.parent(item.path) == null ? item.source.inside() : item;
        front().go(up, in.path);
    }

    // Questions.

    /** Asks for a folder in any place. Nothing happens if the user gives up. Start can be null. */
    public static void chooseFolder(String title, Spot start, Consumer<Spot> chosen) {
        home().choose(title, start, null, chosen);
    }

    /** Asks for a folder and a name. Whether something is there already is for the caller to find out. */
    public static void saveAs(String title, Spot start, String name, Consumer<Spot> chosen) {
        home().choose(title, start, name, chosen);
    }

    /** Has the user answer a source that is {@code LOCKED} or wants {@code SIGN_IN}. True means: try it again. */
    public static void solve(FileSource source, SourceException why, Consumer<Boolean> done) {
        Asking.solve(source, why, done);
    }

    public static boolean canSolve(FileSource source, Throwable why) {
        return Asking.canSolve(source, why);
    }

    /**
     * On a background thread: makes a call to a source, and if the source needs the user first, asks and makes it again.
     * Waits as long as that takes, also while the app doesn't show.
     */
    public static <T> T ask(FileSource source, Callable<T> call, Stop stop) throws IOException {
        while (true) {
            try {
                return call.call();
            } catch (SourceException e) {
                if (!Asking.canSolve(source, e) || !Asking.solve(source, e, stop)) throw e;
            } catch (IOException | RuntimeException e) {
                throw e;
            } catch (Exception e) {
                throw new IOException(e);
            }
        }
    }

    /** What the app is called. */
    public static String name() {
        return context().getString(R.string.app_name);
    }

    /** Asks for a permission of Android. Say first what it is for. */
    public static void permission(String name, Consumer<Boolean> done) {
        DeckActivity a = deckActivity();
        if (a == null) done.accept(false);
        else Results.permission(a, name, done);
    }

    /** Starts another app's activity on the display in use. Done gets its result code and data, and can be null. */
    public static void start(Intent i, BiConsumer<Integer, Intent> done) {
        DeckActivity a = deckActivity();
        if (a == null) Say.it(name() + " has to be open for that.");
        else Results.start(a, i, done);
    }

    /** The activity on the display in use, for Android calls that need one. Null while the app doesn't show. */
    public static Activity activity() {
        return deckActivity();
    }

    private static DeckActivity deckActivity() {
        for (DeckActivity a : Show.activities()) {
            if (a.stage() == Stages.front()) return a;
        }
        return null;
    }

    // Displays.

    /** Whether the app is on both displays now. */
    public static boolean onBoth() {
        return Show.stages().size() > 1;
    }

    /** Uses both displays, or only the one in use. */
    public static void screens(boolean both) {
        Screens.use(both);
    }

    /** Whether private things may be seen in screenshots and in the list of recent apps. Off without this. */
    public static void allowScreenshots(boolean allowed) {
        Work.main(() -> Show.screenshots(allowed));
    }

    /** Builds the panes again, because a setting for them is different. */
    public static void panesAgain() {
        home().rebuild();
    }

    /** Ends the app on all displays. What runs in the background goes on. */
    public static void leave() {
        Screens.leave();
    }

    // The lock of the app.

    /** Call this when {@link Gate#closed} has another answer than before. From any thread. */
    public static void gate() {
        Work.main(Show::gate);
    }

    /** Whether the app shows on at least one display. */
    public static boolean shows() {
        return Show.shows();
    }
}
