package dev.thorfiles.archive;

import dev.thorfiles.app.Deck;
import dev.thorfiles.app.Pick;
import dev.thorfiles.app.Registry;
import dev.thorfiles.app.Sign;
import dev.thorfiles.fs.Can;
import dev.thorfiles.fs.Events;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Sources;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.fs.StopSwitch;
import dev.thorfiles.fs.StoppedException;
import dev.thorfiles.ui.Ask;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.ui.Menu;
import dev.thorfiles.ui.Say;
import dev.thorfiles.ui.Texts;
import dev.thorfiles.ui.Work;

import java.io.Closeable;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Takes everything out of archives. The copying itself is the same as for all other files. */
final class Unpacking {
    static final String FOLDER = "own-folder";

    private Unpacking() {
    }

    /** What is chosen, or the archive that the pane shows. The parts of a split one count as one. */
    static List<Spot> archives(Pick p) {
        List<Spot> all = new ArrayList<>();
        if (p.items.isEmpty()) {
            all.add(p.source.inside());
            return all;
        }
        Map<String, Spot> byName = new LinkedHashMap<>();
        for (FileItem i : p.items) {
            String whole = Parts.whole(i.name);
            byName.putIfAbsent((whole == null ? i.name : whole).toLowerCase(Locale.ROOT), p.spot(i));
        }
        all.addAll(byName.values());
        return all;
    }

    static void ask(Pick p) {
        ask(archives(p), p.other, "The other pane: ");
    }

    /** @param there a place to offer besides the one where the archives are, or null, and what to call it */
    static void ask(List<Spot> archives, Spot there, String called) {
        Spot here = archives.get(0).up();
        Menu m = new Menu(archives.size() == 1 ? archives.get(0).name() : archives.size() + " archives").icon(Icons.UNPACK, 0).note("Unpack to");
        if (writable(here)) m.add(Icons.FOLDER, "Here: " + here.name(), () -> start(archives, here));
        if (writable(there) && !same(here, there)) m.add(Icons.FOLDER, called + there.name(), () -> start(archives, there));
        m.add(Icons.FOLDER_LINES, "Choose a folder…", () -> Deck.chooseFolder("Unpack to", writable(here) ? here : there, to -> start(archives, to)));
        m.show();
    }

    static boolean writable(Spot s) {
        return s != null && s.source.can().contains(Can.WRITE);
    }

    private static boolean same(Spot a, Spot b) {
        return a != null && a.source.id().equals(b.source.id()) && a.path.equals(b.path);
    }

    private static void start(List<Spot> archives, Spot to) {
        Sign sign = new Sign(Icons.UNPACK, null).text("Looking into " + (archives.size() == 1 ? name(archives.get(0)) : archives.size() + " archives"));
        StopSwitch work = Work.run(stop -> {
            for (Spot a : archives) {
                try {
                    unpack(a, to, sign, stop);
                } catch (StoppedException e) {
                    throw e;
                } catch (IOException e) {
                    // The others can still be fine.
                    Say.failed(e);
                }
            }
            return null;
        }, x -> sign.hide(), e -> {
            sign.hide();
            Say.failed(e);
        });
        sign.onStop(() -> {
            work.stop();
            sign.hide();
        }).show();
    }

    static String name(Spot archive) {
        return archive.source.can().contains(Can.PRIVATE) ? "an archive" : "“" + archive.name() + "”";
    }

    private static void unpack(Spot file, Spot to, Sign sign, Stop stop) throws IOException {
        ArchiveSource a = (ArchiveSource) Sources.hold(ArchiveSource.id(file));
        FileSource target = null;
        boolean given = false;
        try (Closeable heard = a.onNote(() -> {
            ArchiveSource.Progress p = a.progress();
            sign.part(p == null ? -1 : p.part());
        })) {
            target = Sources.hold(to.source);
            List<FileItem> top = top(a, stop);
            if (top == null) return;
            if (top.isEmpty()) {
                Say.it("“" + a.name() + "” is empty.");
                return;
            }
            boolean own = top.size() > 1 && Inside.prefs().is(FOLDER, true);
            String into = own ? folder(target, to.path, Formats.stem(a.name()), stop) : to.path;
            List<String> paths = new ArrayList<>();
            for (FileItem i : top) paths.add(i.path);
            FileSource t = target;
            given = true;
            Work.main(() -> {
                Registry.get().jobs().copy(a, paths, t, into);
                letGo(a, t);
            });
        } finally {
            if (!given) letGo(a, target);
        }
    }

    /** Closing an archive can take a moment. */
    private static void letGo(FileSource a, FileSource b) {
        Work.run(() -> {
            Sources.release(a);
            if (b != null) Sources.release(b);
        });
    }

    /** What lies at the top of the archive. Null if the user doesn't want it after a warning. */
    private static List<FileItem> top(ArchiveSource a, Stop stop) throws IOException {
        List<FileItem> top = new ArrayList<>();
        try {
            Deck.ask(a, () -> {
                top.clear();
                a.list("/", top::add, stop);
                return null;
            }, stop);
        } catch (SourceException e) {
            if (e.kind != SourceException.Kind.DAMAGED || top.isEmpty()) throw e;
            if (new Ask("“" + a.name() + "” is damaged").icon(Icons.WARNING).text(e.getMessage())
                    .main("Unpack what is there", null).cancel("Cancel").answer(stop) != 0) return null;
        }
        // While it is read, a file can come twice, and the later one counts.
        Map<String, FileItem> last = new LinkedHashMap<>();
        for (FileItem i : top) last.put(i.path, i);
        ArchiveSource.Total t = a.total(stop);
        if (t.trap && new Ask("This archive looks like a trap").icon(Icons.WARNING)
                .text("“" + a.name() + "” has " + Texts.size(t.packed) + " and would become " + Texts.size(t.bytes) + " in " + Texts.count(t.files, "file", "files")
                        + ". Archives like that are made to fill a storage.")
                .danger("Unpack it anyway", null).cancel("Don't unpack it").answer(stop) != 0) return null;
        return new ArrayList<>(last.values());
    }

    /** A new folder for what comes out. */
    private static String folder(FileSource target, String in, String name, Stop stop) throws IOException {
        // Not every card and server takes the name that the archive has somewhere else.
        String safe = name.replaceAll("[\\\\:*?\"<>|]", "_").replaceAll("[. ]+$", "");
        if (safe.isEmpty()) safe = "Unpacked";
        for (int n = 1; ; n++) {
            String path = FilePath.join(in, Names.fit(n == 1 ? safe : safe + " (" + n + ")"));
            if (Deck.ask(target, () -> target.stat(path, stop), stop) != null) continue;
            target.makeFolder(path, stop);
            Events.changed(target.id(), in);
            return path;
        }
    }
}
