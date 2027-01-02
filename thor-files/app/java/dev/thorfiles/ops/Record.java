package dev.thorfiles.ops;

/** One line of a job's log: what is about to happen, or what has happened and how to take it back. */
final class Record {
    /** In the log by its number, also in those of earlier versions. So a new one only goes at the end. */
    enum Type {
        /** An answer: for all conflicts of one sort, or for one entry of the plan. */
        RULE, CHOICE,
        /** All questions are answered, and the work begins. */
        STARTED,
        /**
         * About to happen. After a crash, these say where to look. WILL_COPY has the lowest bit of its code set if the
         * original goes afterwards, and the code of WROTE in the others. Its "modified" is the moment from which on its
         * unfinished file can be. WILL_DELETE has the two paths if it is the copy that goes.
         */
        WILL_COPY, WILL_MOVE, WILL_DELETE,
        /** An unfinished file is at "to". With the entry -1, it is an empty folder that was made to try something out. */
        PART,
        /**
         * Goes into the trash of the place itself, or comes back from there. The text is what the place calls it. Without
         * one, nobody but the place can bring it back, and RESTORED then says that it is made from its copy.
         */
        WILL_TRASH, TRASHED, WILL_RESTORE, RESTORED,
        /** A folder, made or already there (code 1 or 0). */
        MADE,
        /** A finished copy at "to". */
        WROTE,
        /** Renamed inside one source. The text is what it is a copy of, after the number of the source, if an undo put it into the trash. */
        MOVED,
        /**
         * The original of a checked copy is deleted: together with WROTE, a move between two places. The text is what the
         * place calls it in its own trash, if it has one and says so.
         */
        GONE,
        /** A copy was taken back, its original is still there. */
        UNCOPIED,
        /** An empty folder, or something for good (code 1 or 0). "to" is the folder that it was a copy of, and "before" the time of that. */
        REMOVED,
        /** What this entry did before was taken back again. */
        VOID,
        /** Left alone: by choice (code 1), or because nothing was to do. */
        PASSED,
        FAILED,
        /** Something for the user to read at the end. */
        TOLD,
        /** A folder and everything in it is done. The code is its entry, and the size is 1 if something in it stays where it is. */
        CLOSED,
        /** The user ended the job. */
        ENDED,
        /**
         * The copy at "to" has the same content as "from", which stays until all of its folder goes at once. The size is the
         * number of bytes, "modified" the time of the copy, and "before" the one of the original.
         */
        CHECKED,
        /** The place "a" has said that it is damaged. From then on, its folders stay. */
        DAMAGED
    }

    /** What WILL_MOVE, MOVED and TRASHED are about: the item itself, what was at its target before, or a finished copy that gets its name. */
    static final int ITEM = 0, OLD = 1, NEW = 2;
    /**
     * TRASHED, RESTORED, UNCOPIED, WROTE and what comes before them: it belongs to a move out of a place with a trash of its
     * own, or takes one back. Either it is a folder that goes there as a whole, or something in it. Or it is a file that
     * went by itself.
     */
    static final int GIVEN = 3, CARRIED = 4;
    /** CHECKED, as bits: the place of the original or the one of the copy doesn't say how big it is, or an earlier job made the copy. */
    static final int FROM_UNSIZED = 1, TO_UNSIZED = 2, EARLIER = 4;

    Type type;
    /** The entry of the plan, and whether it is done with this record. */
    int entry;
    boolean last;
    /** The entry of the folder that it lies in, or -1. Only a hint that keeps the log small. */
    int in = -1;
    /** Which of the job's sources "from" and "to" belong to. */
    int a, b;
    String from, to, text;
    long size = -1, modified = -1, before = -1;
    int code;

    Record() {
    }

    Record(Type type, int entry) {
        this.type = type;
        this.entry = entry;
    }

    Record in(int folder) {
        in = folder;
        return this;
    }

    Record from(int source, String path) {
        a = source;
        from = path;
        return this;
    }

    Record to(int source, String path) {
        b = source;
        to = path;
        return this;
    }

    Record last() {
        last = true;
        return this;
    }

    Record code(int code) {
        this.code = code;
        return this;
    }

    Record text(String text) {
        this.text = text;
        return this;
    }

    Record times(long size, long modified, long before) {
        this.size = size;
        this.modified = modified;
        this.before = before;
        return this;
    }

    @Override
    public String toString() {
        return type + " " + entry + (last ? "." : "") + " (" + code + ") " + a + ":" + from + " -> " + b + ":" + to + " " + size + "/" + modified + "/" + before;
    }
}
