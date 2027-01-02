package dev.thorfiles.fs;

import java.io.IOException;

/**
 * A {@link FileSource} can't do what it was asked. The message is one short sentence that the user can read as it is,
 * and never has a password, a token or a key in it. A source may throw a subclass that carries more, such as the
 * question that has to be answered first.
 */
public class SourceException extends IOException {
    public enum Kind {
        NOT_FOUND,
        /** Android, the server or the archive doesn't allow it. */
        DENIED,
        /** It needs its password first: an archive, the vault. */
        LOCKED,
        /** Something is there already, or a folder to delete isn't empty. */
        EXISTS,
        NO_SPACE,
        /** The file system can't hold a file of this size. */
        TOO_BIG,
        /** The name has a character that isn't allowed there, or is too long. */
        BAD_NAME,
        /** The card is out, the server doesn't answer. */
        OFFLINE,
        /** The server or the account needs an answer from the user first. */
        SIGN_IN,
        DAMAGED,
        UNSUPPORTED
    }

    public final Kind kind;

    public SourceException(Kind kind, String message) {
        super(message);
        this.kind = kind;
    }

    public SourceException(Kind kind, String message, Throwable cause) {
        super(message, cause);
        this.kind = kind;
    }

    /** The kind of a failure, or null if it isn't one of these. */
    public static Kind kind(Throwable t) {
        return t instanceof SourceException ? ((SourceException) t).kind : null;
    }
}
