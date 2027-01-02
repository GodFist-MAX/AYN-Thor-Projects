package dev.thorfiles.apk;

import dev.thorfiles.fs.SourceException;

import java.io.IOException;
import java.util.List;

/** What an app is called, and what its icon is: the texts and pictures that its manifest points to. */
final class Looks {
    static final String TABLE = "resources.arsc";
    static final int LARGEST_TABLE = 64 << 20;
    private static final int LONGEST = 200;

    final Config.Want want;
    /** Null if the app has none, or none that can be read. */
    final Table table;
    /** Whether all of it could be read. */
    final boolean whole;
    private final List<ApkFile> files;

    /** @param files the app's main part, and then those that bring texts and pictures for this device */
    Looks(List<ApkFile> files, Config.Want want) throws IOException {
        this.files = files;
        this.want = want;
        Table t = null;
        boolean all = true;
        for (ApkFile f : files) {
            byte[] b = null;
            try {
                b = f.file(TABLE, LARGEST_TABLE);
            } catch (SourceException e) {
                if (e.kind == SourceException.Kind.OFFLINE || e.kind == SourceException.Kind.LOCKED) throw e;
                all = false;
            }
            if (b == null) continue;
            if (Table.system(b)) throw Apk.hides();
            try {
                if (t == null) t = new Table(b);
                else t.add(b);
            } catch (SourceException e) {
                // Damaged. Then it is shown without.
                all = false;
            }
        }
        table = t;
        whole = all;
    }

    Looks(ApkFile file, Config.Want want) throws IOException {
        this(List.of(file), want);
    }

    /** A file that a resource names, or null. */
    byte[] file(String path, int most) throws IOException {
        for (ApkFile f : files) {
            byte[] b = f.file(path, most);
            if (b != null) return b;
        }
        return null;
    }

    Value solve(Value v) throws IOException {
        return v == null || table == null ? v : table.solve(v, want);
    }

    /** The text, in the user's language if the app has it. "" if there is none. */
    String text(Value v) {
        Value s;
        try {
            s = solve(v);
        } catch (IOException e) {
            return "";
        }
        return s == null || s.isReference() ? "" : plain(s.toString());
    }

    /** One line without signs that don't show or that turn the order of the letters around. */
    static String plain(String s) {
        return plain(s, LONGEST);
    }

    static String plain(String s, int most) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < s.length(); ) {
            if (b.length() >= most) return b.substring(0, Character.isLowSurrogate(b.charAt(most - 1)) ? most - 2 : most - 1).trim() + "…";
            int c = s.codePointAt(i), type = Character.getType(c);
            i += Character.charCount(c);
            if (Character.isWhitespace(c) || Character.isSpaceChar(c)) {
                if (b.length() > 0 && b.charAt(b.length() - 1) != ' ') b.append(' ');
            } else if (type != Character.CONTROL && type != Character.FORMAT && type != Character.SURROGATE && type != Character.PRIVATE_USE && type != Character.UNASSIGNED) {
                b.appendCodePoint(c);
            }
        }
        return b.toString().trim();
    }
}
