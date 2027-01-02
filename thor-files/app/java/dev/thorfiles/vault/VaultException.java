package dev.thorfiles.vault;

import java.io.IOException;

/** Why a vault said no. The message is one sentence for the user and never has a password or a key in it. */
public final class VaultException extends IOException {
    public enum Why {
        WRONG_PASSWORD, NO_MEMORY, NOT_A_VAULT, NEWER, LOCKED,
        NOT_FOUND, EXISTS, NOT_EMPTY, INTO_ITSELF, NOT_A_FOLDER, NOT_A_FILE, BAD_NAME,
        DAMAGED, GONE, NO_SPACE, TOO_BIG, READ_ONLY
    }

    public final Why why;

    VaultException(Why why, String message) {
        this(why, message, null);
    }

    VaultException(Why why, String message, Throwable cause) {
        super(message, cause);
        this.why = why;
    }
}
