package dev.thorfiles.scan;

import dev.thorfiles.app.Part;
import dev.thorfiles.app.Registry;
import dev.thorfiles.scan.screens.ScanTools;

/** Looks through many files at once: sizes of folders, search, what takes up space, and comparing two folders. */
public final class ScanPart implements Part {
    @Override
    public void register(Registry r) {
        ScanTools.register(r);
    }
}
