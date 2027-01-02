package dev.thorfiles.net;

import java.io.IOException;

/** Where a server's password and key come from. The app reads them from its encrypted store only when it connects. */
public interface Secrets {
    /** Null if nothing is saved under this name. */
    char[] password(Server server) throws IOException;

    /** The file with the SSH key, or null. */
    byte[] key(Server server) throws IOException;

    /** The password that protects the SSH key, or null. */
    char[] keyPassword(Server server) throws IOException;
}
