package dev.thorfiles.archive;

import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import dev.thorfiles.app.Deck;
import dev.thorfiles.app.Pane;
import dev.thorfiles.app.Screen;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.Kind;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Sources;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.fs.StopSwitch;
import dev.thorfiles.ui.Btn;
import dev.thorfiles.ui.Hints;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.ui.Kit;
import dev.thorfiles.ui.Menu;
import dev.thorfiles.ui.Press;
import dev.thorfiles.ui.Row;
import dev.thorfiles.ui.Say;
import dev.thorfiles.ui.Texts;
import dev.thorfiles.ui.Type;
import dev.thorfiles.ui.Work;

import java.io.Closeable;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** What an archive is, what lies in it, and what can be done with it. */
final class ArchivePage extends Screen {
    private static final int MOST_ROWS = 12;
    /** In milliseconds. */
    private static final int HANDOVER = 3000;

    private final Spot file;
    private final FileItem item;
    private StopSwitch reading;
    /** Null until it is open. It is held until this page closes. */
    private ArchiveSource archive;
    private Closeable watching, hearing;
    /** Null until the list is read. */
    private Inner inner;
    private ArchiveSource.Total total;
    private boolean encrypted;
    private Exception fault;

    /** The first folder that has more than one other folder in it. Whatever is around it says nothing new. */
    private static final class Inner {
        final String path;
        final List<FileItem> items;

        Inner(String path, List<FileItem> items) {
            this.path = path;
            this.items = items;
        }
    }

    private Kit k;
    private TextView kind;
    private Row waiting;
    private Btn main;

    ArchivePage(Spot file, FileItem item) {
        this.file = file;
        this.item = item;
        Work.run(stop -> (ArchiveSource) Sources.hold(ArchiveSource.id(file)), a -> {
            if (isOpen()) opened(a);
            else Work.run(() -> Sources.release(a));
        }, this::failed);
    }

    private void opened(ArchiveSource a) {
        archive = a;
        hearing = a.onNote(() -> Work.main(this::heard));
        Work.run(stop -> a.watch("/", () -> Work.main(this::read)), w -> {
            watching = w;
            if (!isOpen()) letGo();
        }, Say::failed);
        read();
    }

    private void read() {
        if (!isOpen()) return;
        if (reading != null) reading.stop();
        fault = null;
        ArchiveSource a = archive;
        reading = Work.run(stop -> {
            Inner found = inner(a, stop);
            ArchiveSource.Total t = a.total(stop);
            boolean locked = a.encrypted(stop);
            Work.main(() -> {
                if (stop.stopped()) return;
                inner = found;
                total = t;
                encrypted = locked;
                again();
            });
            return null;
        }, x -> { }, this::failed);
        again();
    }

    private static Inner inner(ArchiveSource a, Stop stop) throws IOException {
        for (String path = "/"; ; ) {
            List<FileItem> all = list(a, path, stop);
            if (all.size() != 1 || !all.get(0).folder) return new Inner(path, all);
            path = all.get(0).path;
        }
    }

    private static List<FileItem> list(ArchiveSource a, String path, Stop stop) throws IOException {
        Map<String, FileItem> found = new LinkedHashMap<>();
        try {
            Deck.ask(a, () -> {
                found.clear();
                a.list(path, i -> found.put(i.path, i), stop);
                return null;
            }, stop);
        } catch (SourceException e) {
            // What is wrong with it stands above what it has.
            if (e.kind != SourceException.Kind.DAMAGED || found.isEmpty() && path.equals("/")) throw e;
        }
        return new ArrayList<>(found.values());
    }

    private void failed(Exception e) {
        fault = e;
        again();
    }

    @Override
    protected boolean both() {
        return false;
    }

    @Override
    protected String title() {
        return file.name();
    }

    @Override
    protected Spot spot() {
        return file;
    }

    @Override
    protected void closed() {
        if (reading != null) reading.stop();
        letGo();
    }

    private void letGo() {
        ArchiveSource a = archive;
        Closeable w = watching, h = hearing;
        archive = null;
        watching = hearing = null;
        Work.run(() -> {
            try {
                if (w != null) w.close();
                if (h != null) h.close();
            } catch (IOException e) {
                // Then it hears of changes a little longer.
            }
        });
        // If a pane goes on with it, it still has its list and its password then.
        if (a != null) Work.later(HANDOVER, () -> Work.run(() -> Sources.release(a)));
    }

    @Override
    protected List<Hints.Hint> hints(boolean shifted) {
        return fault != null ? Hints.of("B", "Back") : Hints.of("X", "Look inside", "Y", "Menu", "B", "Back");
    }

    @Override
    protected boolean press(Press p) {
        if (fault != null) return false;
        if (p.is(Press.Key.X)) {
            lookInside();
            return true;
        }
        if (p.is(Press.Key.Y)) {
            menu();
            return true;
        }
        return false;
    }

    @Override
    protected View first(boolean shifted) {
        return main;
    }

    // The views.

    @Override
    protected void attach(ViewGroup top, ViewGroup bottom) {
        k = Kit.of(top);
        top.setBackgroundColor(k.look.ground);
        waiting = null;
        main = null;
        if (fault != null) {
            boolean locked = SourceException.kind(fault) == SourceException.Kind.LOCKED;
            Kit.fill(top, k.empty(locked ? Icons.LOCK : Icons.WARNING, locked ? "This archive is locked" : "This archive can't be read", Say.why(fault),
                    archive == null ? null : k.button(locked ? Icons.KEY : Icons.ARCHIVE, locked ? "Type the password" : "Try again", this::read)));
            return;
        }
        LinearLayout body = k.column();
        if (inner == null) {
            waiting = k.row(Icons.CLOCK, "Reading the list", "");
            body.addView(waiting);
        } else if (k.context.getResources().getConfiguration().screenWidthDp >= 720) {
            LinearLayout l = k.line(k.grow(inside()), k.gap(20), k.grow(about()));
            l.setGravity(Gravity.TOP);
            body.addView(warnings());
            body.addView(l);
        } else {
            body.addView(warnings());
            body.addView(about());
            body.addView(inside());
        }
        main = k.mainButton(Icons.ARCHIVE, "Look inside", this::lookInside);
        LinearLayout end = k.line(k.grow(k.text(Type.NOTE, "", k.look.dim)), k.button(Icons.SHIELD, "Test", this::test), k.gap(8), k.button(Icons.UNPACK, "Unpack…", this::unpack), k.gap(8), main);
        end.setBackgroundColor(k.look.bar);
        Kit.fill(top, k.column(k.pad(head(), 16, 10), k.growDown(k.scroll(k.pad(body, 16, 4))), k.pad(end, 16, 8)));
        heard();
    }

    private View head() {
        TextView name = k.text(Type.TITLE, file.name());
        name.setAccessibilityHeading(true);
        kind = k.text(Type.NOTE, "", k.look.dim);
        return k.column(name, kind);
    }

    /** More is known about it, or the list has come further. */
    private void heard() {
        ArchiveSource a = archive;
        if (a == null || k == null || kind == null) return;
        String what = a.kind() == null ? "An archive" : words(a.kind());
        kind.setText(item.size < 0 ? what : what + " · " + Texts.size(item.size));
        if (waiting == null) return;
        ArchiveSource.Progress p = a.progress();
        waiting.note(a.count() == 0 ? "" : Texts.count(a.count(), "file", "files") + " so far" + (p == null || p.left < 1000 ? "" : ", about " + Texts.about(p.left) + " left"));
        waiting.part(p == null ? -1 : p.part());
    }

    static String words(String kind) {
        switch (kind) {
            case "zip": return "ZIP archive";
            case "7z": return "7z archive";
            case "tar": return "TAR archive";
            case "gz": return "One file, packed with gzip";
            case "xz": return "One file, packed with xz";
            case "bz2": return "One file, packed with bzip2";
            case "lzma": return "One file, packed with LZMA";
            default: return "TAR archive, packed with " + (kind.endsWith("gz") ? "gzip" : kind.endsWith("bz2") ? "bzip2" : kind.endsWith("lzma") ? "LZMA" : "xz");
        }
    }

    private View warnings() {
        LinearLayout l = k.column();
        for (String s : Above.all(archive)) l.addView(k.row(Icons.WARNING, s, null).icon(Icons.WARNING, k.look.warn));
        if (total.trap) {
            l.addView(k.row(Icons.WARNING, "This looks like a trap", "It has " + Texts.size(total.packed) + " and would become " + Texts.size(total.bytes) + ". Archives like that are made to fill a storage")
                    .icon(Icons.WARNING, k.look.bad));
        }
        return l;
    }

    private View about() {
        LinearLayout l = k.column(k.head("About it"));
        l.addView(k.row(Icons.INFO, Texts.count(total.files, "file", "files") + " with " + Texts.size(total.bytes), "Packed into " + Texts.size(total.packed)));
        if (encrypted) l.addView(k.row(Icons.LOCK, "Its files are encrypted", "They open with a password"));
        if (archive.slow()) l.addView(k.row(Icons.CLOCK, "It can only be read from its start", "So files far back in it take longer to open"));
        if (archive.charset() != null) {
            l.addView(k.link(Icons.FONT, "The names are read as " + NameChoice.label(archive.charset()), "The archive doesn't say how they are written", () -> NameChoice.ask(archive)));
        }
        return l;
    }

    private View inside() {
        LinearLayout l = k.column(k.head("What lies in " + (inner.path.equals("/") ? "it" : "“" + inner.path.substring(1) + "”")));
        List<FileItem> all = new ArrayList<>(inner.items);
        all.sort((a, b) -> a.folder != b.folder ? a.folder ? -1 : 1 : a.name.compareToIgnoreCase(b.name));
        for (int i = 0; i < all.size() && i < MOST_ROWS; i++) {
            FileItem f = all.get(i);
            l.addView(k.row(Icons.of(Kind.of(f)), f.name, f.folder ? "Folder" : f.size < 0 ? null : Texts.size(f.size)));
        }
        if (all.isEmpty()) l.addView(k.row(Icons.INFO, "Nothing", null));
        if (all.size() > MOST_ROWS) l.addView(k.link(Icons.ARCHIVE, Texts.count(all.size() - MOST_ROWS, "more", "more"), null, this::lookInside));
        return l;
    }

    // What the buttons do.

    private void lookInside() {
        Deck.lookInside(new Inside(), file);
    }

    private void unpack() {
        Pane p = Deck.front();
        Unpacking.ask(Collections.singletonList(file), "Beside the archive: ", p == null ? null : p.spot(), "Where you were: ");
    }

    private void test() {
        Testing.start(Collections.singletonList(file));
    }

    private void menu() {
        Menu m = new Menu(file.name()).icon(Icons.ARCHIVE, 0);
        m.add(Icons.ARCHIVE, "Look inside", this::lookInside);
        m.add(Icons.UNPACK, "Unpack…", this::unpack);
        m.add(Icons.SHIELD, "Test", this::test);
        ArchiveSource a = archive;
        if (a != null && a.charset() != null) m.add(Icons.FONT, "Names look wrong…", () -> NameChoice.ask(a));
        m.add(Icons.OPEN_WITH, "Open as…", () -> Deck.openAs(file, item, Collections.singletonList(item)));
        m.show();
    }
}
