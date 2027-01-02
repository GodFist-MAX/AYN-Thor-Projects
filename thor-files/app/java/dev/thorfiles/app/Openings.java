package dev.thorfiles.app;

import android.content.Intent;
import android.net.Uri;
import android.os.Parcelable;

import dev.thorfiles.fs.Can;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Sources;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.ui.Menu;
import dev.thorfiles.ui.Say;
import dev.thorfiles.ui.Work;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/** Finds the right screen for a file, and brings screens back after Android has ended the app. */
final class Openings {
    private static final int HEAD = 4096;
    /** So sure by the name alone that nobody has to look at the content. */
    private static final int SURE = 50;
    /** Up to here an opener only stands in "Open as…". */
    private static final int ONLY_ASKED = 10;
    private static final String OWN = "content";

    /** From another app, while the app is locked or not there yet. */
    private static Intent waiting;

    private Openings() {
    }

    // Choosing.

    private static Opener best(FileItem item, byte[] head, int least) {
        Opener best = null;
        for (Opener o : Registry.get().openers) {
            int fits = o.fits(item, head);
            if (fits <= least) continue;
            least = fits;
            best = o;
        }
        return best;
    }

    private static Opener byId(String id) {
        for (Opener o : Registry.get().openers) {
            if (o.id().equals(id)) return o;
        }
        return null;
    }

    private static String ending(FileItem item) {
        return FilePath.ending(item.name).toLowerCase(Locale.ROOT);
    }

    static void open(Spot file, FileItem item, List<FileItem> around, boolean edit) {
        FolderFile inside = Registry.get().folderFile(file.source, item);
        Opener always = byId(Prefs.of("open").text(ending(item), ""));
        if (!edit && always == null && inside != null && inside.opensSo(item)) {
            lookInside(inside, file, Deck.front());
            return;
        }
        Opener o = always != null ? always : best(item, null, SURE - 1);
        if (o != null) {
            open(o, file, item, around, edit, null);
            return;
        }
        Work.run(stop -> Deck.ask(file.source, () -> head(file, stop), stop), head -> {
            Opener found = best(item, head, ONLY_ASKED);
            if (found != null) open(found, file, item, around, edit, null);
            else openAs(file, item, around);
        }, Say::failed);
    }

    private static byte[] head(Spot file, Stop stop) throws IOException {
        Spot held = file.hold();
        try (SeekableByteChannel c = held.source.open(held.path, stop)) {
            ByteBuffer b = ByteBuffer.allocate(HEAD);
            while (b.hasRemaining() && c.read(b) >= 0) {
                // Until the buffer is full or the file ends.
            }
            return Arrays.copyOf(b.array(), b.position());
        } finally {
            held.release();
        }
    }

    private static void open(Opener o, Spot file, FileItem item, List<FileItem> around, boolean edit, String state) {
        Work.run(stop -> {
            FileSource held = Sources.hold(file.source);
            try {
                unlock(held, file.path, stop);
                return held;
            } catch (IOException | RuntimeException e) {
                Sources.release(held);
                throw e;
            }
        }, held -> {
            Opening what = new Opening(new Spot(held, file.path), item, around.isEmpty() ? Collections.singletonList(item) : around, edit, state);
            Show.open(o.open(what), "open " + o.id(), held);
        }, Say::failed);
    }

    /**
     * The names in an archive can be read without its password. So this asks for it before a screen or another app
     * needs the content.
     */
    static void unlock(FileSource source, String path, Stop stop) throws IOException {
        if (source.inside() == null) return;
        Deck.ask(source, () -> {
            source.open(path, stop).close();
            return null;
        }, stop);
    }

    static void lookInside(FolderFile f, Spot file, Pane pane) {
        Work.run(stop -> new Spot(Sources.get(f.source(file)), "/"), inside -> {
            Show.closeAll();
            pane.go(inside);
        }, Say::failed);
    }

    /** All the ways to open it. */
    static void openAs(Spot file, FileItem item, List<FileItem> around) {
        Menu m = new Menu(item.name).note("Open as").icon(Icons.OPEN_WITH, 0);
        FolderFile inside = Registry.get().folderFile(file.source, item);
        if (inside != null) m.add(inside.icon(), inside.name(), () -> lookInside(inside, file, Deck.front()));
        List<Opener> all = new ArrayList<>(Registry.get().openers);
        all.sort((a, b) -> b.fits(item, null) - a.fits(item, null));
        String chosen = Prefs.of("open").text(ending(item), "");
        for (Opener o : all) {
            m.add(o.icon(), o.name(), () -> open(o, file, item, around, false, null));
        }
        if (!item.folder) {
            m.line();
            m.add(Icons.OPEN_WITH, "Another app", () -> Deck.openElsewhere(file, item));
        }
        if (!ending(item).isEmpty() && !all.isEmpty()) {
            m.sub(Icons.STAR, "Always, for ." + ending(item), always(item, chosen, all));
        }
        m.show();
    }

    private static Menu always(FileItem item, String chosen, List<Opener> all) {
        Menu m = new Menu("." + ending(item)).note("Files with this ending open as");
        m.check("What fits best", chosen.isEmpty(), () -> Prefs.of("open").remove(ending(item)));
        for (Opener o : all) m.check(o.name(), o.id().equals(chosen), () -> Prefs.of("open").put(ending(item), o.id()));
        return m;
    }

    // After a restart of the app.

    static ArrayList<String> save() {
        ArrayList<String> all = new ArrayList<>();
        for (Show.Entry e : Show.stack()) {
            if (e.maker == null || e.screen.isPrivate()) continue;
            Spot s = e.screen.spot();
            if (s != null && s.source.can().contains(Can.PRIVATE)) continue;
            String state = e.screen.save();
            if (state == null) continue;
            all.add(e.maker);
            all.add(s == null ? "" : s.save());
            all.add(state);
        }
        return all;
    }

    static void restore(List<String> saved) {
        for (int i = 0; i + 2 < saved.size(); i += 3) {
            String maker = saved.get(i), spot = saved.get(i + 1), state = saved.get(i + 2);
            if (maker.startsWith("tool ")) {
                for (Tool t : Registry.get().tools) {
                    if (t.id.equals(maker.substring(5))) Show.open(t.open(state), maker, null);
                }
            } else if (maker.startsWith("open ") && !spot.isEmpty()) {
                Opener o = byId(maker.substring(5));
                if (o == null) continue;
                Work.run(stop -> again(Spot.parse(spot), stop), f -> {
                    if (f != null) open(o, f.spot, f.item, f.around, false, state);
                }, Say::failed);
            }
        }
    }

    private static final class Found {
        final Spot spot;
        final FileItem item;
        final List<FileItem> around;

        Found(Spot spot, FileItem item, List<FileItem> around) {
            this.spot = spot;
            this.item = item;
            this.around = around;
        }
    }

    /** Nobody gets asked for a password just because the app starts. What needs one stays closed: null. */
    private static Found again(Spot file, Stop stop) throws IOException {
        Spot held = file.hold();
        try {
            FileItem item = held.source.stat(held.path, stop);
            if (item == null) throw new SourceException(SourceException.Kind.NOT_FOUND, held.name() + " isn't there any more.");
            if (held.source.inside() != null) held.source.open(held.path, stop).close();
            return new Found(file, item, Collections.singletonList(item));
        } catch (SourceException e) {
            if (e.kind == SourceException.Kind.LOCKED || e.kind == SourceException.Kind.SIGN_IN) return null;
            throw e;
        } finally {
            held.release();
        }
    }

    /** The file and what lies beside it, for an opener that gets no list from a pane. */
    private static Found around(Spot file, Stop stop) throws IOException {
        Spot held = file.hold();
        try {
            FileItem item = Deck.ask(held.source, () -> held.source.stat(held.path, stop), stop);
            if (item == null) throw new SourceException(SourceException.Kind.NOT_FOUND, held.name() + " isn't there any more.");
            return new Found(file, item, Collections.singletonList(item));
        } finally {
            held.release();
        }
    }

    /** Opens a file of which only the spot is known. */
    static void open(Spot file, boolean edit) {
        Work.run(stop -> around(file, stop), f -> {
            if (f.item.folder) Deck.show(f.spot);
            else open(f.spot, f.item, f.around, edit);
        }, Say::failed);
    }

    // From other apps.

    /**
     * A file that another app hands over. A part makes the source: its id is "content:" and the addresses, with a space
     * between them, and its top folder lists the files.
     */
    static void arrived(Intent i) {
        if (i == null || i.getAction() == null) return;
        switch (i.getAction()) {
            case Intent.ACTION_VIEW:
            case Intent.ACTION_EDIT:
            case Intent.ACTION_SEND:
            case Intent.ACTION_SEND_MULTIPLE:
                waiting = i;
                waiting();
                break;
            default:
                break;
        }
    }

    static void waiting() {
        Intent i = waiting;
        if (i == null || Show.gateUp() || Show.stages().isEmpty()) return;
        waiting = null;
        List<Uri> files = files(i);
        if (files.isEmpty()) return;
        StringBuilder id = new StringBuilder(OWN).append(':');
        for (Uri u : files) id.append(id.length() > OWN.length() + 1 ? " " : "").append(u);
        boolean edit = Intent.ACTION_EDIT.equals(i.getAction());
        Work.run(stop -> {
            FileSource s = Sources.hold(id.toString());
            try {
                List<FileItem> all = new ArrayList<>();
                s.list("/", all::add, stop);
                return new Object[] {s, all};
            } finally {
                Sources.release(s);
            }
        }, found -> {
            FileSource s = (FileSource) found[0];
            @SuppressWarnings("unchecked")
            List<FileItem> all = (List<FileItem>) found[1];
            if (all.isEmpty()) Say.it("The other app sent nothing that can be read.");
            else if (all.size() == 1) open(new Spot(s, all.get(0).path), all.get(0), all, edit);
            else Deck.show(new Spot(s, "/"));
        }, Say::failed);
    }

    private static List<Uri> files(Intent i) {
        List<Uri> all = new ArrayList<>();
        if (i.getData() != null) all.add(i.getData());
        else if (Intent.ACTION_SEND_MULTIPLE.equals(i.getAction())) {
            List<Parcelable> sent = i.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
            if (sent != null) for (Parcelable p : sent) if (p instanceof Uri) all.add((Uri) p);
        } else if (i.getParcelableExtra(Intent.EXTRA_STREAM) instanceof Uri) {
            all.add(i.getParcelableExtra(Intent.EXTRA_STREAM));
        }
        // Only what the other app's own provider hands out. A plain path could name a file that it may not read itself.
        all.removeIf(u -> !"content".equals(u.getScheme()));
        return all;
    }
}
