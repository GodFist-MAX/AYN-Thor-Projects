package dev.thorfiles.archive;

import android.view.View;
import android.widget.LinearLayout;

import dev.thorfiles.app.Deck;
import dev.thorfiles.app.Jobs;
import dev.thorfiles.app.Pick;
import dev.thorfiles.app.Registry;
import dev.thorfiles.fs.Can;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Sources;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.ui.Ask;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.ui.Kit;
import dev.thorfiles.ui.Texts;
import dev.thorfiles.ui.Work;

import java.io.Closeable;
import java.io.IOException;
import java.util.List;

/** Reads archives to their end and says which files are damaged. */
final class Testing {
    private static final int MOST_ROWS = 200;

    private Testing() {
    }

    static void start(Pick p) {
        start(Unpacking.archives(p));
    }

    static void start(List<Spot> archives) {
        for (Spot s : archives) Registry.get().jobs().start("Testing " + Unpacking.name(s), (progress, stop) -> test(s, progress, stop));
    }

    private static void test(Spot file, Jobs.Progress progress, Stop stop) throws IOException {
        Checkup c = read(file, null, false, 0, 0, progress, stop);
        Work.main(() -> show(file.name(), c));
    }

    /**
     * Reads all of an archive. The password is only for one that was just made, and otherwise the user is asked. The
     * progress goes on from what was done before.
     */
    static Checkup read(Spot file, char[] password, boolean hidden, long bytesBefore, long filesBefore, Jobs.Progress progress, Stop stop) throws IOException {
        ArchiveSource a = (ArchiveSource) Sources.hold(ArchiveSource.id(file));
        Closeable busy = a.busy();
        try {
            if (password != null) a.unlock(password, stop);
            try {
                Deck.ask(a, () -> {
                    a.list("/", i -> { }, stop);
                    return null;
                }, stop);
            } catch (SourceException e) {
                // What is wrong with the list stands in the result.
                if (e.kind != SourceException.Kind.DAMAGED || a.fault() == null) throw e;
            }
            ArchiveSource.Total all = a.total(stop);
            progress.total(bytesBefore + all.bytes, filesBefore + all.files);
            boolean nameless = hidden || a.can().contains(Can.PRIVATE);
            Checkup c = new Checkup(a);
            Deck.ask(a, () -> {
                c.run((bytes, files, path) -> {
                    progress.done(bytesBefore + bytes, filesBefore + files);
                    if (path != null && !nameless) progress.now(FilePath.name(path));
                }, stop);
                return null;
            }, stop);
            return c;
        } finally {
            busy.close();
            Sources.release(a);
        }
    }

    static void show(String name, Checkup c) {
        String read = Texts.count(c.files(), "file", "files") + " with " + Texts.size(c.bytes()) + " were read.";
        if (c.bad.isEmpty() && c.fault() == null) {
            String sums = "tar".equals(c.kind()) ? " A .tar has no checksums for its files, so this only says that nothing is missing." : "";
            new Ask("“" + PageBox.brief(name) + "” is all right").icon(Icons.SHIELD).text(read + sums).main("OK", null).show();
            return;
        }
        Ask q = new Ask(c.bad.isEmpty() ? "“" + PageBox.brief(name) + "” is damaged" : Texts.count(c.bad.size(), "file is", "files are") + " damaged").icon(Icons.WARNING);
        if (c.fault() != null) q.text(c.fault());
        q.text(read);
        if (!c.bad.isEmpty()) q.view(k -> rows(k, c));
        q.main("OK", null).show();
    }

    private static View rows(Kit k, Checkup c) {
        LinearLayout l = k.column();
        for (int i = 0; i < c.bad.size() && i < MOST_ROWS; i++) l.addView(k.row(Icons.WARNING, c.bad.get(i).path.substring(1), c.bad.get(i).why));
        if (c.bad.size() > MOST_ROWS) l.addView(k.row(null, "And " + (c.bad.size() - MOST_ROWS) + " more", null));
        return l;
    }
}
