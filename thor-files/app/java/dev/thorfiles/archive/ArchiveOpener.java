package dev.thorfiles.archive;

import dev.thorfiles.app.Opener;
import dev.thorfiles.app.Opening;
import dev.thorfiles.app.Screen;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.ui.Icon;
import dev.thorfiles.ui.Icons;

/** For archives that don't open like folders, because nothing in their names says what they are, or because the user wants it so. */
final class ArchiveOpener implements Opener {
    @Override
    public String id() {
        return "archive.page";
    }

    @Override
    public String name() {
        return "Archive";
    }

    @Override
    public Icon icon() {
        return Icons.ARCHIVE;
    }

    @Override
    public int fits(FileItem item, byte[] head) {
        if (head != null) return Formats.fits(head) ? 40 : 0;
        return Formats.opens(item.name) ? 60 : Formats.canLookInside(item.name) ? 10 : 0;
    }

    @Override
    public Screen open(Opening what) {
        return new ArchivePage(what.file, what.item);
    }
}
