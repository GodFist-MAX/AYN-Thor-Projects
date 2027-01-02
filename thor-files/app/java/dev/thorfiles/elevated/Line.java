package dev.thorfiles.elevated;

import java.io.IOException;

/** The way to the process that may do more than the app: one call goes there, one answer comes back. */
interface Line {
    /** Takes the parts of a long answer while the call goes on. False means that nobody wants more. */
    interface Pages {
        boolean page(byte[] page);
    }

    /** Throws if the other process doesn't answer. Any thread may call, several at once. */
    byte[] send(byte[] call, Pages pages) throws IOException;
}
