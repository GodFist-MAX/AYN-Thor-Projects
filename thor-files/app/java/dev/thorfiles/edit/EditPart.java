package dev.thorfiles.edit;

import dev.thorfiles.app.Action;
import dev.thorfiles.app.Deck;
import dev.thorfiles.app.Life;
import dev.thorfiles.app.Opener;
import dev.thorfiles.app.Opening;
import dev.thorfiles.app.Part;
import dev.thorfiles.app.Registry;
import dev.thorfiles.app.Screen;
import dev.thorfiles.app.Tool;
import dev.thorfiles.fs.Can;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.Kind;
import dev.thorfiles.ui.Icon;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.view.Keep;

/** What the editor adds to the app. */
public final class EditPart implements Part {
    /** Opens texts of every kind, also those whose name says nothing. */
    private static final class Texts implements Opener {
        @Override
        public String id() {
            return "edit.text";
        }

        @Override
        public String name() {
            return "Text editor";
        }

        @Override
        public Icon icon() {
            return Icons.EDIT;
        }

        @Override
        public int fits(FileItem file, byte[] head) {
            if (Languages.knows(file.name)) return 60;
            switch (Kind.of(file)) {
                case TEXT:
                case CODE:
                    return 60;
                default:
                    return head != null && Encoding.find(head, head.length, file.size == head.length, Keep.GUESS) != null ? 55 : 2;
            }
        }

        @Override
        public Screen open(Opening what) {
            return new EditScreen(what);
        }
    }

    /** Whether the editor is meant, and not a viewer for the same kind of file. */
    public static boolean wants(Opening what) {
        return EditScreen.wants(what);
    }

    public static Screen open(Opening what) {
        return new EditScreen(what);
    }

    @Override
    public void register(Registry r) {
        Clip.start();
        r.opener(new Texts());
        r.life(new Life() {
            @Override
            public void front() {
                EditScreen.appShows();
            }

            @Override
            public void back() {
                EditScreen.appHides();
            }
        });
        r.tool(new Tool("edit.drafts", "Unsaved texts", "What was written and never saved", Icons.EDIT, state -> new DraftsScreen()));
        r.action(Action.onItems("edit.edit", "Edit", Icons.EDIT).group(Action.Group.OPEN).when(p -> p.items.size() == 1 && !p.one().folder && text(p.one()))
                .run(p -> Deck.editFile(p.spot(p.one()), p.one())));
    }

    private static boolean text(FileItem f) {
        Kind k = Kind.of(f);
        return k == Kind.TEXT || k == Kind.CODE || Languages.knows(f.name);
    }
}
