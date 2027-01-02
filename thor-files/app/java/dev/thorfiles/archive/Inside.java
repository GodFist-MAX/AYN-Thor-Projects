package dev.thorfiles.archive;

import dev.thorfiles.app.FolderFile;
import dev.thorfiles.app.Prefs;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.ui.Icon;
import dev.thorfiles.ui.Icons;

/** Archives open like folders. */
final class Inside implements FolderFile {
    static final String TAP = "tap";

    static Prefs prefs() {
        return Prefs.of("archive");
    }

    @Override
    public String name() {
        return "Look inside";
    }

    @Override
    public Icon icon() {
        return Icons.ARCHIVE;
    }

    @Override
    public boolean fits(FileSource source, FileItem item) {
        return !item.folder && Formats.canLookInside(item.name);
    }

    @Override
    public boolean opensSo(FileItem item) {
        return Formats.opens(item.name) && prefs().is(TAP, true);
    }

    @Override
    public String source(Spot file) {
        return ArchiveSource.id(file);
    }
}
