package dev.thorfiles.edit;

import android.util.Log;

import dev.thorfiles.app.Deck;
import dev.thorfiles.app.Prefs;
import dev.thorfiles.app.Secrets;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.view.Keep;
import dev.thorfiles.view.Places;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Where unsaved texts wait until they are saved. The store for secrets writes each draft as a whole, which is too slow
 * to do after every few letters of a large file. So it only keeps the key of each one, and the text itself lies encrypted
 * with that key in the app's own files.
 */
final class Drafts implements Draft.Keys {
    static final Drafts KEYS = new Drafts();
    private static final String PREFIX = "edit/", TOLD = "told";
    /** Files that got another path: source, from, source, to. */
    private static final List<String[]> MOVES = new ArrayList<>();

    private Drafts() {
    }

    static File folder() {
        return new File(Deck.context().getNoBackupFilesDir(), "texts");
    }

    /**
     * A file went to a private place, or a folder is on its way there. Nobody wants to lose what is unsaved, so it goes
     * along instead: {@link #moved} says where to, and until then nothing of it shows.
     */
    static void forget(String source, String path) {
        Keep.inOrder(() -> {
            for (EditFile.Left l : EditFile.left(folder(), KEYS)) {
                String at = Spot.save(l.source, l.path);
                try {
                    if (!l.hidden && Places.isAt(at, source, path) && !stays(at, source, path)) l.hide();
                } catch (IOException e) {
                    Log.w("FileDeck", "Nobody knows whether the file of an unsaved text is private now: " + e.getMessage());
                }
            }
        });
    }

    /** Whether the file still lies in the folder, or the archive that it is in. The news about a folder come with its first file. */
    private static boolean stays(String file, String source, String folder) throws IOException {
        for (Spot s = Spot.parse(file); s != null; s = s.source.inside()) {
            if (s.source.id().equals(source)) return !s.path.equals(folder) && s.source.stat(s.path, Stop.NEVER) != null;
        }
        return false;
    }

    /** What is unsaved stays with its file when that gets another path. */
    static void moved(String source, String from, String toSource, String to) {
        synchronized (MOVES) {
            MOVES.add(new String[] {source, from, toSource, to});
            // A folder can bring thousands of files, and the texts are looked through only once for all that wait.
            if (MOVES.size() > 1) return;
        }
        Keep.inOrder(Drafts::follow);
    }

    private static void follow() {
        List<String[]> moves;
        synchronized (MOVES) {
            moves = new ArrayList<>(MOVES);
            MOVES.clear();
        }
        for (EditFile.Left l : EditFile.left(folder(), KEYS)) {
            String was = Spot.save(l.source, l.path), now = was;
            for (String[] m : moves) now = Spot.moved(now, m[0], m[1], m[2], m[3]);
            if (now.equals(was)) continue;
            try {
                l.moved(Spot.parse(now));
            } catch (IOException e) {
                // The text still waits in the list of unsaved texts, only under its old name.
                Log.w("FileDeck", "An unsaved text didn't follow its file: " + e.getMessage());
            }
        }
    }

    /** How many texts wait that the user wasn't told about yet. From now on they count as told. */
    static int news() {
        Prefs p = Prefs.of("edit");
        Set<String> told = p.texts(TOLD), now = new HashSet<>();
        int n = 0;
        for (EditFile.Left l : EditFile.left(folder(), KEYS)) {
            now.add(l.id());
            if (!told.contains(l.id())) n++;
        }
        if (!now.equals(told)) p.put(TOLD, now);
        return n;
    }

    /** The user knows that this one waits. */
    static void known(String id) {
        Prefs p = Prefs.of("edit");
        Set<String> told = p.texts(TOLD);
        if (told.add(id)) p.put(TOLD, told);
    }

    @Override
    public void put(String draft, byte[] key) throws IOException {
        try (OutputStream out = Secrets.writeDraft(PREFIX + draft)) {
            out.write(key);
        }
    }

    @Override
    public byte[] get(String draft) throws IOException {
        try (InputStream in = Secrets.readDraft(PREFIX + draft)) {
            return in == null ? null : in.readAllBytes();
        }
    }

    @Override
    public void remove(String draft) {
        Secrets.removeDraft(PREFIX + draft);
    }

    @Override
    public List<String> drafts() {
        List<String> all = new ArrayList<>();
        for (String s : Secrets.drafts(PREFIX)) all.add(s.substring(PREFIX.length()));
        return all;
    }
}
