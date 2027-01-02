package dev.thorfiles.fs;

/** What a {@link FileSource} can do, and what to keep in mind with it. */
public enum Can {
    WRITE,
    MOVE,
    COPY_INSIDE,
    SET_TIME,
    SPACE,
    WATCH,
    /** Keeps deleted things in a trash of its own, see {@link FileSource#trash}. */
    TRASH,
    /** Each look costs time or traffic, so nothing reads from it unasked: no folder sizes, no thumbnails. */
    FAR,
    /** Nothing from it may be kept outside of it, also no index, thumbnail or draft in the clear. */
    PRIVATE
}
