package dev.thorfiles.edit;

import dev.thorfiles.app.Deck;
import dev.thorfiles.app.Secrets;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * Where unsaved texts wait until they are saved. The store for secrets writes each draft as a whole, which is too slow
 * to do after every few letters of a large file. So it only keeps the key of each one, and the text itself lies encrypted
 * with that key in the app's own files.
 */
final class Drafts implements Draft.Keys {
    static final Drafts KEYS = new Drafts();
    private static final String PREFIX = "edit/";

    private Drafts() {
    }

    static File folder() {
        return new File(Deck.context().getNoBackupFilesDir(), "texts");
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
