package dev.crossbeat.core;

import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/** What {@link LyricsTranslator} needs from a library that translates. */
interface Engine {
    /** A download on its way. */
    final class Progress {
        final long done;
        /** There's no connection. It goes on by itself when there is one again. */
        final boolean waits;

        Progress(long done, boolean waits) {
            this.done = done;
            this.waits = waits;
        }
    }

    interface Session extends AutoCloseable {
        /** Throws {@link MusicException#CANCELLED} soon after its thread is interrupted, which stays interrupted. */
        String translate(String line) throws MusicException;

        @Override
        void close();
    }

    /** What the language takes to download, in bytes. */
    long size(String language);

    /**
     * Starts a download, or goes on with one from before the app was closed.
     *
     * @param done gets null when the language is there, or why it isn't
     */
    void download(String language, Consumer<MusicException> done);

    /** Returns at once. The language may still arrive when it was nearly there. */
    void cancel(String language);

    void delete(String language) throws MusicException;

    Map<String, Progress> downloads();

    /** The languages that are really there. */
    Set<String> downloaded() throws MusicException;

    Session open(String from, String to);
}
