package dev.thorfiles.elevated;

import java.io.Closeable;
import java.io.File;
import java.io.IOException;

/** What plain Java can't do on Android: say whom files belong to and who may use them, and keep hold of a place. */
interface Rights {
    /**
     * One file or folder that stays the same one, whatever happens to its name and to the folders above it meanwhile. It
     * isn't opened, so a pipe doesn't wait and a device doesn't start anything.
     */
    interface Held extends Closeable {
        /** Where it really is, with no link on the way. */
        File real();

        /** A path that leads to exactly this one until it is closed. */
        File way();

        @Override
        void close();
    }

    /** Takes hold of what is at the path. Links are followed. Plain Java can only say where that was a moment ago. */
    default Held hold(File f) throws IOException {
        File real = f.toPath().toRealPath().toFile();
        return new Held() {
            @Override
            public File real() {
                return real;
            }

            @Override
            public File way() {
                return real;
            }

            @Override
            public void close() {
            }
        };
    }

    /**
     * Gives something new the owner, the group, the label and the mode of the model. If the model is a folder and the new
     * thing is a file, then without the right to run it.
     */
    void give(File model, File item) throws IOException;

    /** Whether what is new in one of the folders gets the same rights as in the other. */
    boolean same(File folder, File other) throws IOException;
}
