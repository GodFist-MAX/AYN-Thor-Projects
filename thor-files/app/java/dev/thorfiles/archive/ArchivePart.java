package dev.thorfiles.archive;

import dev.thorfiles.app.Action;
import dev.thorfiles.app.Part;
import dev.thorfiles.app.Pick;
import dev.thorfiles.app.Registry;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.ui.Icons;

import java.util.function.Predicate;

/** What this part adds to the app: archives open like folders, and can be unpacked, tested and made. */
public final class ArchivePart implements Part {
    @Override
    public void register(Registry r) {
        ArchiveSource.register();
        ArchiveSource.talk = new Above();
        r.folderFile(new Inside());
        r.opener(new ArchiveOpener());
        r.solver("archive", new Unlock());
        r.action(Action.onItems("archive.unpack", "Unpack…", Icons.UNPACK).brief("Unpack").group(Action.Group.TRANSFER)
                .when(ArchivePart::archives).run(Unpacking::ask));
        r.action(Action.onFolder("archive.unpack-all", "Unpack all of it…", Icons.UNPACK).brief("Unpack").group(Action.Group.TRANSFER)
                .when(p -> p.source instanceof ArchiveSource).run(Unpacking::ask));
        r.action(Action.onItems("archive.take", "Take out…", Icons.UNPACK).brief("Take out").group(Action.Group.TRANSFER)
                .when(p -> p.source instanceof ArchiveSource).run(Unpacking::some));
        r.action(Action.onItems("archive.make", "Make an archive…", Icons.PACK).brief("Pack").group(Action.Group.TRANSFER)
                .when(p -> !p.items.isEmpty()).run(Making::ask));
        r.action(Action.onItems("archive.test", "Test", Icons.SHIELD).group(Action.Group.MORE)
                .when(ArchivePart::archives).run(Testing::start));
        r.action(Action.onFolder("archive.test-this", "Test this archive", Icons.SHIELD).brief("Test").group(Action.Group.MORE)
                .when(p -> p.source instanceof ArchiveSource).run(Testing::start));
        r.action(Action.onFolder("archive.names", "Names look wrong…", Icons.FONT).brief("Names").group(Action.Group.MORE)
                .when(p -> p.source instanceof ArchiveSource && ((ArchiveSource) p.source).charset() != null)
                .run(p -> NameChoice.ask((ArchiveSource) p.source)));
        r.settings(new ArchiveSettings());
    }

    private static boolean archives(Pick p) {
        return all(p, i -> !i.folder && Formats.opens(i.name));
    }

    static boolean all(Pick p, Predicate<FileItem> fits) {
        for (FileItem i : p.items) if (!fits.test(i)) return false;
        return !p.items.isEmpty();
    }
}
