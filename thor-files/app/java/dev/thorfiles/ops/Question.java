package dev.thorfiles.ops;

import dev.thorfiles.fs.FileItem;

import java.io.IOException;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** Something only the user can decide. The engine gives the facts, the screen finds the words. */
public final class Question {
    public enum Kind {
        /** Something with this name is already there. */
        EXISTS,
        /** The next step can't be undone. */
        FOREVER,
        /** The job needs more room than there is. */
        ROOM,
        /** Some files are bigger than the target can store. They would be left out. */
        TOO_BIG,
        /** The target got full in the middle of the work. */
        FULL,
        /** The place is locked or wants a sign-in. Whoever made the source knows what to ask; "cause" is what it threw. */
        UNLOCK,
        /** One item after the other fails. */
        FAILING
    }

    /** Why something can't be undone. */
    public enum Why {
        /** This place has no trash. */
        NO_TRASH,
        /** It already lies in the trash. */
        IN_TRASH,
        /** It goes into the trash of the place itself, and only its own app can bring it back from there. */
        OWN_TRASH,
        /** The originals of a move into a private place don't stay behind in a trash. */
        INTO_PRIVATE,
        /** The user wants to delete it for good. */
        ASKED
    }

    /** One of two files or folders in a conflict, with the source that it is in. */
    public static final class Side {
        public final String source;
        public final FileItem item;

        public Side(String source, FileItem item) {
            this.source = source;
            this.item = item;
        }
    }

    public final Kind kind;
    public final List<Choice> choices;
    /** EXISTS: the one that comes and the one that is there. */
    public Side coming, there;
    /** EXISTS: how many more conflicts of this sort follow, for "do this for all the others". */
    public int more;
    /** EXISTS: this app can't bring a replaced file back. "why" is NO_TRASH or OWN_TRASH. */
    public boolean forever;
    public Why why;
    /** FOREVER and TOO_BIG: how many items, and the first one. */
    public int count;
    public String first;
    /** In bytes. ROOM and FULL: what is needed and what is free. TOO_BIG: the biggest file that fits is in "free". */
    public long need, free;
    /** The place that it is about. */
    public String source, folder;
    public IOException cause;

    public Question(Kind kind, Choice... choices) {
        this.kind = kind;
        this.choices = Collections.unmodifiableList(Arrays.asList(choices));
    }
}
