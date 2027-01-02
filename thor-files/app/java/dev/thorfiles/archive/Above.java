package dev.thorfiles.archive;

import dev.thorfiles.app.Sign;
import dev.thorfiles.fs.Can;
import dev.thorfiles.fs.Note;
import dev.thorfiles.ui.Ask;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.ui.Texts;
import dev.thorfiles.ui.Type;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

/** What the app says about an archive: in the line above its files, and while a file in it takes longer. */
final class Above implements ArchiveSource.Talk {
    /** Nothing is said about what takes less than this, in milliseconds. */
    private static final long PATIENCE = 700;

    private final Map<ArchiveSource, Sign> signs = new WeakHashMap<>();

    @Override
    public Note note(ArchiveSource a, String folder) {
        ArchiveSource.Progress p = a.progress();
        if (p != null && p.list && p.time > PATIENCE) {
            return Note.of("Reading the list: " + Texts.count(a.count(), "file", "files") + " so far" + left(p)).at(p.part());
        }
        List<String> all = all(a);
        if (!all.isEmpty()) {
            String more = all.size() == 1 ? "" : " And " + (all.size() - 1) + " more.";
            Note n = Note.warning(all.get(0) + more);
            return all.size() == 1 && a.charset() == null ? n : n.button("Details", () -> details(a));
        }
        if (a.guessed()) {
            return Note.of("The names in this archive don't say their encoding. They are read as " + NameChoice.label(a.charset()) + ".")
                    .button("Change", () -> NameChoice.ask(a));
        }
        if (a.slow()) return Note.of("A ." + a.kind() + " can only be read from its start, so files far back in it take longer to open.");
        return null;
    }

    /** Everything that is wrong with it or odd about it. */
    static List<String> all(ArchiveSource a) {
        List<String> all = new ArrayList<>();
        if (a.fault() != null) all.add(a.fault().getMessage());
        for (String s : a.notes()) if (!all.contains(s)) all.add(s);
        return all;
    }

    private static String left(ArchiveSource.Progress p) {
        return p.left < 1000 ? "" : ", about " + Texts.about(p.left) + " left";
    }

    private static void details(ArchiveSource a) {
        Ask q = new Ask(PageBox.brief(a.name())).icon(Icons.WARNING);
        for (String s : all(a)) q.view(k -> k.text(Type.BODY, s));
        if (a.charset() != null) q.button("Change the names' encoding", () -> NameChoice.ask(a));
        q.main("OK", null).show();
    }

    @Override
    public void slow(ArchiveSource a, ArchiveSource.Progress p) {
        synchronized (signs) {
            Sign s = signs.get(a);
            if (p == null || p.list || p.time < PATIENCE) {
                if (s != null && (p == null || p.list)) {
                    s.hide();
                    signs.remove(a);
                }
                return;
            }
            if (s == null) {
                s = new Sign(Icons.ARCHIVE, null);
                signs.put(a, s);
            }
            String where = a.can().contains(Can.PRIVATE) ? "an archive" : "“" + a.name() + "”";
            s.text(p.all < 0 ? "Measuring " + where + ": " + Texts.size(p.done) + " so far"
                    : "Unpacking " + where + " up to this file" + left(p)).part(p.part());
            s.show();
        }
    }
}
