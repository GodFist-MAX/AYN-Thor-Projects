package dev.thorfiles.ops;

import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.StoppedException;

import java.io.IOException;
import java.util.Locale;

/** One item that needs a word afterwards. Whatever went wrong, its file is still where it was. */
public final class Problem {
    /** Logs and summaries have it by its name, also those of earlier versions. So a name stays as it is. */
    public enum Why {
        NOT_FOUND, DENIED, LOCKED, EXISTS, NO_SPACE, TOO_BIG, BAD_NAME, OFFLINE, SIGN_IN, DAMAGED, UNSUPPORTED,
        /** It was written to while it was read, or since it was looked at. */
        CHANGED,
        /** The copy did not have the same content. It was deleted again. */
        CHECK_FAILED,
        /** A folder can't go into itself. */
        INTO_ITSELF,
        /** A link to a folder isn't followed, and no link moves to another place. */
        LINK,
        /** No other copy is left, so this one stays. */
        LAST_COPY,
        /** Copied, but the original could not be deleted. */
        ORIGINAL_STAYS,
        /** The folder holds the trash. */
        HOLDS_TRASH,
        /** So many folders inside each other that no path can reach them. */
        TOO_DEEP,
        /** Nothing can go to a trash there, and nobody was asked whether it may go for good. */
        NO_TRASH,
        /** The trash of a place only gives something back to the folder that it came from, and that one is gone. */
        NO_FOLDER,
        /**
         * A folder that only goes to the trash of its place as a whole. Not everything in it could be copied, so all of it
         * is still there.
         */
        NOT_WHOLE,
        /** It is in a folder that was copied, but not in the plan: it is new, or the folder's list was cut short by a card that came out. */
        NOT_LISTED,
        OTHER,

        /** Only for information: another file came to this name in the meantime, so both are there now. */
        KEPT_BOTH,
        /** Only for information: changed since the copy was made, so undo left it alone. */
        KEPT_CHANGED,
        /** Only for information: it was no longer there. */
        ALREADY_GONE,
        /** Only for information: the place doesn't take this name, so it got the closest one. */
        NEW_NAME,
        /** Only for information: something new came into the folder during the move, so the folder is still there. */
        NOT_EMPTY,
        /** Only for information: both paths lead to the same file, so there was nothing to do. */
        SAME_FILE,
        /** Only for information: what was deleted or replaced is in the trash of the place itself, and only its own app can bring it back. */
        OWN_TRASH,
        /** Only for information: as NOT_WHOLE, but what is missing in the copy was left out by choice. */
        LEFT_OUT,
        /** Only for information: the originals of what is private now are in the trash of the place that they were in. */
        STILL_IN_TRASH,
        /** Only for information: it was written to all the time, so the copy can be a mix of several states. */
        WAS_CHANGING,
        /** Only for information: this copy may not be the same as its original any more, so it went to the trash and not away for good. */
        NOT_SAME,
        /** As NOT_SAME, but only because comparing the two would take long. The title of the undo says where it is. */
        UNREAD,
        /** Only for information: this place is damaged, so the folders that were emptied there are still there. */
        FOLDERS_STAY;

        /** Nothing is missing and nothing has to be tried again. */
        public boolean note() {
            return ordinal() >= KEPT_BOTH.ordinal();
        }
    }

    public final Why why;
    /** The source and path that it is about, and where it should have gone, if anywhere. No path: it is about the whole job. */
    public final String source, path, toSource, to;
    /** What the source said. */
    public final String detail;

    Problem(Why why, String source, String path, String toSource, String to, String detail) {
        this.why = why;
        this.source = source;
        this.path = path;
        this.toSource = toSource;
        this.to = to;
        this.detail = detail;
    }

    static final class Trouble extends IOException {
        final Why why;

        Trouble(Why why) {
            super(why.name());
            this.why = why;
        }
    }

    /** A reason from the disk. Whatever another version called it, its job can still be undone. */
    static Why named(String name) {
        for (Why w : Why.values()) if (w.name().equals(name)) return w;
        return Why.OTHER;
    }

    /** What to tell the user beyond the reason, or null. */
    static String detail(Throwable x) {
        return x instanceof Trouble ? null : x.getMessage();
    }

    static Why why(Throwable x) {
        if (x instanceof Trouble) return ((Trouble) x).why;
        SourceException.Kind kind = SourceException.kind(x);
        if (kind != null) {
            // By name, so that a kind which comes later doesn't break anything here.
            for (Why w : Why.values()) if (w.name().equals(kind.name())) return w;
        }
        String m = String.valueOf(x.getMessage()).toLowerCase(Locale.ROOT);
        return m.contains("no space left") || m.contains("enospc") ? Why.NO_SPACE : Why.OTHER;
    }

    /** The way back from {@link #why}. What no place says by itself counts as broken, so that whoever asked shows the sentence. */
    static SourceException.Kind kind(Why why) {
        if (why == null) return SourceException.Kind.EXISTS;
        for (SourceException.Kind k : SourceException.Kind.values()) if (k.name().equals(why.name())) return k;
        return SourceException.Kind.DAMAGED;
    }

    /** Whether the place doesn't answer at all, so that nobody knows whether the last thing still happened. */
    static boolean away(Why why) {
        return why == Why.OFFLINE || why == Why.LOCKED || why == Why.SIGN_IN;
    }

    /** Whether the call may still have done its work: its answer got lost, a stop came first, or something broke halfway. */
    static boolean unknown(Throwable x) {
        return x instanceof StoppedException || away(why(x)) || odd(x) && why(x) != Why.UNSUPPORTED;
    }

    /** What a card answers while somebody pulls it out, before the place knows that it is gone. A broken one says the same. */
    static boolean odd(Throwable x) {
        if (x instanceof Trouble) return false;
        Why why = why(x);
        if (why == Why.DAMAGED || why == Why.UNSUPPORTED || why == Why.OTHER) return true;
        // After the first error, Linux only lets a card be read.
        for (Throwable t = x; t != null; t = t.getCause()) if (String.valueOf(t.getMessage()).toLowerCase(Locale.ROOT).contains("read-only")) return true;
        return false;
    }

    /** Whether the whole job has to wait for something, and not only this one item. */
    static boolean blocks(Why why) {
        return away(why) || why == Why.NO_SPACE;
    }
}
