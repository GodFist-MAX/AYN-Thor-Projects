package dev.thorfiles.ops.screens;

import dev.thorfiles.app.Pick;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.ops.Names;
import dev.thorfiles.ops.Phrases;
import dev.thorfiles.ui.Texts;

/** Words for menus and questions. */
final class Where {
    private Where() {
    }

    /** "“Movies”", or the name of the whole place for its top folder. */
    static String name(Spot folder) {
        return Phrases.place(folder.source.id(), folder.path);
    }

    /** "Internal storage › Pictures › Trip", where a name alone could be one of several. */
    static String path(FileSource source, String folder) {
        StringBuilder b = new StringBuilder(source.name());
        for (String p : FilePath.chain(folder)) if (!p.equals("/")) b.append(" › ").append(FilePath.name(p));
        return b.toString();
    }

    static String what(Pick p) {
        return p.one() != null ? "“" + p.one().name + "”" : Texts.count(p.items.size(), "item", "items");
    }

    static String fault(Names.Fault f) {
        switch (f) {
            case EMPTY: return "It needs a name.";
            case DOTS: return "“.” and “..” are taken: they mean folders.";
            case SLASH: return "A name can't have a “/” in it.";
            case CONTROL: return "There is a character in it that nobody can see.";
            case TOO_LONG: return "This name is too long.";
            default: return "SD cards and shared storage can't have \\ : * ? \" < > | in a name.";
        }
    }
}
