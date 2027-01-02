package dev.thorfiles.elevated;

import java.io.File;
import java.io.IOException;

/** Whom files belong to and who may use them. Plain Java can't say or change that on Android. */
interface Rights {
    /**
     * Gives something new the owner, the group, the label and the mode of the model. If the model is a folder and the new
     * thing is a file, then without the right to run it.
     */
    void give(File model, File item) throws IOException;

    /** Whether what is new in one of the folders gets the same rights as in the other. */
    boolean same(File folder, File other) throws IOException;
}
