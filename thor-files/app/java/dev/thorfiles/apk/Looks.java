package dev.thorfiles.apk;

import dev.thorfiles.fs.StoppedException;

import java.io.IOException;

/** What an app is called, and what its icon is: the texts and pictures that its manifest points to. */
final class Looks {
    private static final int LARGEST = 64 << 20, LONGEST = 200;

    final Config.Want want;
    /** Null if the app has none, or none that can be read. */
    final Table table;

    Looks(ApkFile file, Config.Want want) throws IOException {
        this.want = want;
        Table t = null;
        try {
            byte[] b = file.file("resources.arsc", LARGEST);
            t = b == null ? null : new Table(b);
        } catch (StoppedException e) {
            throw e;
        } catch (IOException e) {
            // Then it is shown without.
        }
        table = t;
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
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < s.length() && b.length() < LONGEST; ) {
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
