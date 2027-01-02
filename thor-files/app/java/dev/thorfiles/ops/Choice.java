package dev.thorfiles.ops;

/**
 * What the user can answer to a question. Orders and logs have it by its number, also those of earlier versions. So a new
 * one only goes at the end.
 */
public enum Choice {
    /** Puts the new one in place of the old one, which goes to the trash where there is one. */
    REPLACE,
    /** Puts the contents of both folders together. */
    MERGE,
    /** Gives the new one a number: "Photo (1).jpg". */
    KEEP_BOTH,
    /** Leaves both as they are. */
    SKIP,
    /** Replaces only what is older than the new one. */
    NEWER,
    /** Replaces only what has another size or time than the new one. */
    DIFFERENT,
    GO_ON,
    RETRY,
    STOP
}
