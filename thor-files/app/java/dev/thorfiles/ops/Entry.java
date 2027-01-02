package dev.thorfiles.ops;

import java.util.ArrayList;
import java.util.List;

/** One step of a plan, for one file or folder. */
final class Entry {
    /** In the plan by its number, also in those of earlier versions. So a new one only goes at the end, and there is room for 31. */
    enum Act {
        /** Makes "to" unless it is there. What follows up to its END goes into it. Without a "to", the contents are deleted for good. */
        FOLDER,
        /** Like FOLDER, for a folder that is there on both sides of a move inside a volume. */
        MERGE,
        /** Everything in the folder is done. Sets its time, and deletes "from" if the folder was to be removed and is empty. */
        END,
        COPY,
        /** To another place: copies, checks, and only then deletes the original. */
        CARRY,
        /** To another name or folder on the same volume, with everything in it. */
        MOVE,
        TRASH,
        /** To the trash, but only while another copy is there. */
        DROP,
        /** For good. */
        DELETE,
        /** Takes the copy at "to" back. */
        UNCOPY,
        /** Back to "to" from the trash of the place itself. */
        RESTORE,
        /** Makes the folder "to", without anything in it. "from" is the one that it is a copy of, if there is one. */
        MAKE,
        /** Makes the empty file "to". */
        EMPTY,
        /** Deletes the folder "from" if it is empty. "to" is the one that it is a copy of. */
        UNMAKE,
        /** Sets the time of "to". */
        TIME,
        /** To another place, for a folder that goes as a whole afterwards: copies, checks, and leaves the original to GIVE. */
        BRING,
        /**
         * Puts the folder "from" into the trash of its own place with one call, if everything in it was brought to "to".
         * Otherwise all of it stays. "before" is the entry with which that began, which is a FOLDER if "folder" says so.
         */
        GIVE,
        /** "to" is the copy of "from" that an earlier job has made and checked. Size and times are as for UNCOPY. */
        SAME
    }

    /** Another copy of the same content. */
    static final class Keeper {
        final int source;
        final String path;
        final long size, modified;

        Keeper(int source, String path, long size, long modified) {
            this.source = source;
            this.path = path;
            this.size = size;
            this.modified = modified;
        }
    }

    Act act;
    /** Which of the job's sources "from" and "to" belong to. */
    int a, b;
    String from, to;
    /**
     * The size and time of "from". UNCOPY: of the copy, and "before" is the time of its original. CARRY that takes a move
     * back: "before" is the time that the original had, for places that don't keep times. MAKE and UNMAKE: "before" is the
     * time of the folder that it is a copy of.
     */
    long size = -1, modified = -1, before = -1;
    /** Whether "from" is a folder. */
    boolean folder;
    /** FOLDER: delete "from" afterwards. END and GIVE: nothing in it was left out. DROP: there is no trash, so it goes for good. */
    boolean remove;
    /** The user picked this item itself and not a folder around it. */
    boolean root;
    /** What was at "to" when the plan was made. */
    boolean there, thereFolder;
    long thereSize = -1, thereModified = -1;
    List<Keeper> keepers;
    /** RESTORE: what the place calls it. MOVE: what it is a copy of, after the number of the source, if an undo put it into the trash. */
    String note;
    /** UNCOPY and RESTORE: GIVEN or CARRIED if they take back such a move. SAME: as in the record CHECKED. */
    int code;

    Entry() {
    }

    Entry(Act act) {
        this.act = act;
    }

    Entry from(int source, String path) {
        a = source;
        from = path;
        return this;
    }

    Entry to(int source, String path) {
        b = source;
        to = path;
        return this;
    }

    Entry keep(Keeper k) {
        if (keepers == null) keepers = new ArrayList<>();
        keepers.add(k);
        return this;
    }

    /** Whether what follows, up to an END, belongs to this folder. */
    boolean opens() {
        return act == Act.FOLDER || act == Act.MERGE;
    }

    /** Whether bytes go through the app. */
    boolean copies() {
        return act == Act.COPY || checks();
    }

    /** Whether the copy is read back. */
    boolean checks() {
        return act == Act.CARRY || act == Act.BRING;
    }

    /** How many bytes go through the app, and how many are read back, as far as anybody knows. */
    long bytes() {
        return copies() ? Math.max(0, size) : 0;
    }

    long checked() {
        return checks() ? bytes() : 0;
    }

    Entry code(int code) {
        this.code = code;
        return this;
    }

    Entry times(long size, long modified, long before) {
        this.size = size;
        this.modified = modified;
        this.before = before;
        return this;
    }

    /** Copied onto itself, which asks for a second copy beside it. */
    boolean same() {
        return a == b && from != null && from.equals(to);
    }

    /** Whether somebody has to say what to do with the thing at "to". Folders in a folder that is merged are merged as well. */
    boolean conflict() {
        if (!there || same()) return false;
        switch (act) {
            case FOLDER: case MERGE: return root || !thereFolder;
            case COPY: case CARRY: case BRING: case MOVE: return true;
            default: return false;
        }
    }
}
