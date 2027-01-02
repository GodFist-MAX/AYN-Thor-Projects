package dev.thorfiles.archive;

import dev.thorfiles.fs.SourceException;

/** What can go wrong with an archive, in words for the person who opened it. */
final class Fail {
    private Fail() {
    }

    static SourceException damaged(String what) {
        return new SourceException(SourceException.Kind.DAMAGED, what);
    }

    /** The data ends before it should. What came until then is all right. */
    static final class Cut extends SourceException {
        private Cut(String what) {
            super(Kind.DAMAGED, what);
        }
    }

    static SourceException cut() {
        return cut("This file is cut off: its end is missing.");
    }

    static SourceException cut(String what) {
        return new Cut(what);
    }

    static SourceException unsupported(String what) {
        return new SourceException(SourceException.Kind.UNSUPPORTED, what);
    }

    static SourceException locked(String what) {
        return new SourceException(SourceException.Kind.LOCKED, what);
    }

    static SourceException missing(String what) {
        return new SourceException(SourceException.Kind.NOT_FOUND, what);
    }
}
