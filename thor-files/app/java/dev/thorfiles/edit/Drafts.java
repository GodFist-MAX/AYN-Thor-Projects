package dev.thorfiles.edit;

import dev.thorfiles.app.Deck;
import dev.thorfiles.app.Prefs;
import dev.thorfiles.app.Secrets;
import dev.thorfiles.fs.FilePath;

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

    private Drafts() {
    }

    static File folder() {
        return new File(Deck.context().getNoBackupFilesDir(), "texts");
    }

    /** Deletes what was written in a file, or in any file of a folder, because it went to a private place. */
    static void forget(String source, String path) {
        for (EditFile.Left l : EditFile.left(folder(), KEYS)) if (l.source.equals(source) && FilePath.isIn(path, l.path)) l.discard();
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
