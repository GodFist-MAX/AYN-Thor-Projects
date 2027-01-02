package dev.thorfiles.view;

import dev.thorfiles.app.Life;
import dev.thorfiles.app.Opener;
import dev.thorfiles.app.Opening;
import dev.thorfiles.app.Part;
import dev.thorfiles.app.Registry;
import dev.thorfiles.app.Screen;
import dev.thorfiles.app.Tool;
import dev.thorfiles.edit.EditPart;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.Kind;
import dev.thorfiles.ui.Icon;
import dev.thorfiles.ui.Icons;

import java.util.function.Function;

/** What the viewers add to the app. */
public final class ViewPart implements Part {
    /** An opener for the files of one kind, by their names and, for strange names, by their first bytes. */
    private static final class Kinds implements Opener {
        private final String id, name;
        private final Icon icon;
        private final Kind kind;
        private final FileKind inside;
        private final Function<Opening, Screen> open;

        Kinds(String id, String name, Icon icon, Kind kind, FileKind inside, Function<Opening, Screen> open) {
            this.id = id;
            this.name = name;
            this.icon = icon;
            this.kind = kind;
            this.inside = inside;
            this.open = open;
        }

        @Override
        public String id() {
            return id;
        }

        @Override
        public String name() {
            return name;
        }

        @Override
        public Icon icon() {
            return icon;
        }

        @Override
        public int fits(FileItem file, byte[] head) {
            if (Kind.of(file) == kind) return 80;
            FileKind f = head == null ? FileKind.of(file.name) : FileKind.of(file.name, head, head.length);
            if (f == FileKind.DRAWING) f = FileKind.IMAGE;
            return f == inside ? 70 : 0;
        }

        @Override
        public Screen open(Opening what) {
            return open.apply(what);
        }
    }

    /** An opener for documents and sheets. Some of them are texts as well, and to change them is a matter for the editor. */
    private static final class Papers implements Opener {
        private final String id, name;
        private final Icon icon;
        private final FileKind kind;
        private final Function<Opening, Screen> open;

        Papers(String id, String name, Icon icon, FileKind kind, Function<Opening, Screen> open) {
            this.id = id;
            this.name = name;
            this.icon = icon;
            this.kind = kind;
            this.open = open;
        }

        @Override
        public String id() {
            return id;
        }

        @Override
        public String name() {
            return name;
        }

        @Override
        public Icon icon() {
            return icon;
        }

        @Override
        public int fits(FileItem file, byte[] head) {
            FileKind f = head == null ? FileKind.of(file.name) : FileKind.of(file.name, head, head.length);
            return f == kind ? 75 : 0;
        }

        @Override
        public Screen open(Opening what) {
            return EditPart.wants(what) ? EditPart.open(what) : open.apply(what);
        }
    }

    @Override
    public void register(Registry r) {
        Keep.start();
        Music.start();
        Boxes.start();
        Previews.register(r);
        r.opener(new Kinds("view.image", "Picture", Icons.IMAGE, Kind.IMAGE, FileKind.IMAGE, PhotoScreen::new));
        r.opener(new Kinds("view.video", "Film", Icons.VIDEO, Kind.VIDEO, FileKind.VIDEO, FilmScreen::new));
        r.opener(new Kinds("view.audio", "Music", Icons.AUDIO, Kind.AUDIO, FileKind.AUDIO, MusicScreen::new));
        r.opener(new Kinds("view.pdf", "PDF", Icons.PDF, Kind.PDF, FileKind.PDF, PdfScreen::new));
        r.opener(new Papers("view.document", "Document", Icons.BOOK, FileKind.DOCUMENT, DocScreen::new));
        r.tool(new Tool(Music.TOOL, "Music", "What plays, and what played last", Icons.AUDIO, state -> new MusicScreen(null)));
        r.life(new Life() {
            @Override
            public void back() {
                FilmScreen.away();
            }

            @Override
            public void dark() {
                FilmScreen.away();
            }
        });
    }
}
