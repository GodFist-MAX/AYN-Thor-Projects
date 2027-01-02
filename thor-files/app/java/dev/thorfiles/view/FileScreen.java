package dev.thorfiles.view;

import android.widget.LinearLayout;

import dev.thorfiles.app.Deck;
import dev.thorfiles.app.Opening;
import dev.thorfiles.app.Pick;
import dev.thorfiles.fs.Events;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.FileSink;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.fs.StopSwitch;
import dev.thorfiles.nav.Order;
import dev.thorfiles.ui.Hints;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.ui.Kit;
import dev.thorfiles.ui.Press;
import dev.thorfiles.ui.Say;
import dev.thorfiles.ui.Work;

import java.io.Closeable;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/** Shows one file of a folder, with a way to the one before it and to the next one. */
abstract class FileScreen extends DeskScreen {
    private static final long SOON = 400;

    final Opening what;
    final FileSource source;
    /** Where the file is, and so all the others. */
    private String folder;
    private final Predicate<FileItem> mine;
    private final Closeable events;
    private final Runnable look = this::look;
    private List<FileItem> files = new ArrayList<>();
    private int at;
    private StopSwitch looking;
    /** The file was there when its folder was listed. */
    private boolean seen;

    /** mine: the files of the folder that this kind of screen can show as well. */
    FileScreen(Opening what, Predicate<FileItem> mine) {
        this.what = what;
        this.mine = mine;
        source = what.file.source;
        folder = FilePath.parent(what.item.path);
        take(what.around, what.item);
        // After a restart and from other apps, only the file itself is known.
        seen = what.around.size() > 1;
        if (!seen) look();
        events = Events.listen(new Events.Listener() {
            @Override
            public void changed(String id, String in) {
                if (!id.equals(source.id())) return;
                Work.main(() -> {
                    if (!in.equals(folder)) return;
                    Work.never(look);
                    Work.later(SOON, look);
                });
            }

            @Override
            public void moved(String id, String from, String toId, String to) {
                if (id.equals(source.id()) && id.equals(toId)) Work.main(() -> follow(from, to));
            }
        });
    }

    /**
     * A file has another name now, or a folder above has. What shows stays then. But one that went to another folder is
     * none of these any more, see {@link #found}.
     */
    private void follow(String from, String to) {
        if (FilePath.isIn(from, folder)) folder = to + folder.substring(from.length());
        else if (!folder.equals(FilePath.parent(from)) || !folder.equals(FilePath.parent(to))) return;
        List<FileItem> all = new ArrayList<>();
        for (FileItem f : files) all.add(FilePath.isIn(from, f.path) ? new FileItem(to + f.path.substring(from.length()), false, f.link, f.size, f.modified) : f);
        boolean it = !all.get(at).path.equals(item().path);
        files = all;
        // A look at the folder that is on its way knows only the old names.
        if (looking != null) look();
        if (it) renamed();
        around();
        changed();
    }

    private void take(List<FileItem> all, FileItem now) {
        List<FileItem> some = new ArrayList<>();
        int i = -1;
        for (FileItem f : all) {
            boolean it = f.path.equals(now.path);
            if (!it && (f.folder || f.hidden() || FileSink.isPart(f.name) || !mine.test(f))) continue;
            if (it) i = some.size();
            some.add(f);
        }
        if (i < 0) {
            some.add(0, now);
            i = 0;
        }
        files = some;
        at = i;
    }

    /** Looks what is in the folder now. */
    private void look() {
        String in = folder;
        if (looking != null) looking.stop();
        looking = Work.run(stop -> {
            List<FileItem> all = new ArrayList<>();
            source.list(in, all::add, stop);
            return Order.NORMAL.sort(all);
        }, this::found, e -> { });
    }

    private void found(List<FileItem> now) {
        FileItem shown = item();
        Map<String, FileItem> there = new HashMap<>();
        for (FileItem f : now) there.put(f.path, f);
        FileItem to = there.get(shown.path);
        if (to == null && !seen) return;
        // One that was deleted makes room for the next one, or else for the one before it.
        for (int i = at + 1; to == null && i < files.size(); i++) to = there.get(files.get(i).path);
        for (int i = at - 1; to == null && i >= 0; i--) to = there.get(files.get(i).path);
        if (to == null) {
            close();
            return;
        }
        // The order of the pane stays, and what is new comes behind it. Without a pane, it is the order of the names.
        List<FileItem> next = new ArrayList<>();
        if (seen) for (FileItem f : files) if (there.containsKey(f.path)) next.add(there.remove(f.path));
        for (FileItem f : now) if (there.containsKey(f.path)) next.add(f);
        seen = true;
        take(next, to);
        if (!to.path.equals(shown.path) || to.size != shown.size || to.modified != shown.modified) opened();
        around();
        changed();
    }

    /**
     * In the background: asks for the password of this file if an archive has another one for it than for the file that
     * was opened from there.
     */
    static void unlock(Spot held, Stop stop) throws IOException {
        if (held.source.inside() == null) return;
        Deck.ask(held.source, () -> {
            held.source.open(held.path, stop).close();
            return null;
        }, stop);
    }

    final List<FileItem> files() {
        return Collections.unmodifiableList(files);
    }

    final int at() {
        return at;
    }

    final FileItem item() {
        return files.get(at);
    }

    @Override
    protected final Spot spot() {
        return new Spot(source, item().path);
    }

    @Override
    protected String title() {
        return item().name;
    }

    /** Another file is the one to show now, or this one has changed. */
    abstract void opened();

    /** The file that shows has another name now, or another folder above it. */
    void renamed() {
        opened();
    }

    /** The list of files has changed. */
    void around() {
    }

    final void go(int to) {
        if (to < 0 || to >= files.size()) {
            Say.it(to < 0 ? "This is the first one in the folder." : "This is the last one in the folder.");
            return;
        }
        if (to == at) return;
        int by = to - at;
        at = to;
        went(by);
        changed();
    }

    /** The user went so many files on, or back. */
    void went(int by) {
        opened();
    }

    public final void next() {
        go(at + 1);
    }

    public final void previous() {
        go(at - 1);
    }

    final boolean hasNext() {
        return at + 1 < files.size();
    }

    final void menu() {
        Deck.menu(new Pick(null, source, FilePath.parent(item().path), Collections.singletonList(item()), null));
    }

    final void elsewhere() {
        Deck.openElsewhere(spot(), item());
    }

    /** What stands at the end of the options. A single display has no room for the menu anywhere else. */
    final void links(Kit k, LinearLayout to) {
        to.addView(k.link(Icons.OPEN_WITH, "Open with another app", null, this::elsewhere));
        if (one()) to.addView(k.link(Icons.MORE, "More for this file", "Details, share, rename, delete", this::menu));
    }

    /** What the buttons do that every screen for files has. x: for that button, or null. one: what it calls one of its files. */
    final List<Hints.Hint> hintsFor(String x, String one) {
        List<Object> all = new ArrayList<>();
        if (x != null) Collections.addAll(all, "X", x);
        if (files.size() > 1) Collections.addAll(all, "L1/R1", "Previous, next" + one);
        Collections.addAll(all, "Y", "Menu");
        return hintsWith(all.toArray());
    }

    @Override
    protected boolean press(Press p) {
        if (p.is(Press.Key.L1)) previous();
        else if (p.is(Press.Key.R1)) next();
        else if (p.is(Press.Key.Y)) menu();
        else return super.press(p);
        return true;
    }

    @Override
    protected void closed() {
        if (looking != null) looking.stop();
        Work.never(look);
        try {
            events.close();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
