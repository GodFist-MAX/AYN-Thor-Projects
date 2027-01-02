package dev.thorfiles.share;

/** What guests may do in the shared folder. */
public enum Rights {
    /** See and download. */
    READ,
    /** Also upload and make folders. Nothing that is there already changes. */
    ADD,
    /** Also rename, move, replace and delete. */
    ALL;

    boolean add() {
        return this != READ;
    }

    boolean change() {
        return this == ALL;
    }
}
