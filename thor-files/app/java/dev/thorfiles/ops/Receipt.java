package dev.thorfiles.ops;

import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.SourceException;

/**
 * What one gets for a file that a quiet job has put into a trash: one text, with which the same file comes back. It also
 * works after a restart, when nobody knows that job any more.
 */
final class Receipt {
    /** In our trash, where the last part is its path. In the trash of its own place, where that is what the place calls it. */
    private static final char OURS = 'o', THEIRS = 't';

    /** Back to where it was. */
    final Way way;
    private final long size, modified;

    private Receipt(Way way, long size, long modified) {
        this.way = way;
        this.size = size;
        this.modified = modified;
    }

    /** Null if it isn't in a trash, or if only its place can bring it back. */
    static String of(Ops.Result r, FileItem file) {
        boolean ours = r.to != null && Trash.holds(r.to);
        if (!r.done || !ours && r.note == null) return null;
        return (ours ? OURS : THEIRS) + part(r.source) + part(r.path) + file.size + ":" + file.modified + ":" + (ours ? r.to : r.note);
    }

    private static String part(String s) {
        return s.length() + ":" + s;
    }

    static Receipt read(String text) throws SourceException {
        try {
            int[] at = {1};
            String source = word(text, at), was = word(text, at);
            long size = number(text, at), modified = number(text, at);
            String now = text.substring(at[0]);
            if (text.charAt(0) == THEIRS) return new Receipt(Way.back(source, now, was), size, modified);
            if (text.charAt(0) == OURS && Trash.holds(now)) return new Receipt(Way.of(source, now).to(source, was), size, modified);
        } catch (RuntimeException e) {
            throw lost(e);
        }
        throw lost(null);
    }

    private static long number(String s, int[] at) {
        int end = s.indexOf(':', at[0]);
        long n = Long.parseLong(s.substring(at[0], end));
        at[0] = end + 1;
        return n;
    }

    private static String word(String s, int[] at) {
        int end = Math.toIntExact(number(s, at)) + at[0];
        String t = s.substring(at[0], end);
        at[0] = end;
        return t;
    }

    /** Whether this looks like the same file. */
    boolean is(FileItem there) {
        return there != null && !there.folder && there.size == size && Desk.sameTime(there.modified, modified);
    }

    static SourceException lost(Throwable cause) {
        return new SourceException(SourceException.Kind.NOT_FOUND, "It isn't in the trash any more.", cause);
    }
}
