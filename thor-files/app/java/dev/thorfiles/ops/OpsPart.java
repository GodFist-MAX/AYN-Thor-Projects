package dev.thorfiles.ops;

import dev.thorfiles.app.Part;
import dev.thorfiles.app.Registry;
import dev.thorfiles.ops.screens.Hub;
import dev.thorfiles.ops.screens.Queue;

/** Copies, moves, renames and deletes files, and takes all of that back. */
public final class OpsPart implements Part {
    @Override
    public void register(Registry r) {
        r.jobs(new Queue());
        Hub.start();
    }
}
