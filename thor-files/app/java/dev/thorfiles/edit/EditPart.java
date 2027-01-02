package dev.thorfiles.edit;

import dev.thorfiles.app.Action;
import dev.thorfiles.app.Deck;
import dev.thorfiles.app.Life;
import dev.thorfiles.app.Opener;
import dev.thorfiles.app.Opening;
import dev.thorfiles.app.Part;
import dev.thorfiles.app.Pick;
import dev.thorfiles.app.Registry;
import dev.thorfiles.app.Screen;
import dev.thorfiles.app.Tool;
import dev.thorfiles.fs.Events;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.Kind;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.nav.Order;
import dev.thorfiles.ui.Icon;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.ui.Look;
import dev.thorfiles.ui.Menu;
import dev.thorfiles.ui.Say;
import dev.thorfiles.ui.Texts;
import dev.thorfiles.ui.Work;
import dev.thorfiles.view.Boxes;
import dev.thorfiles.view.Keep;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** What the editor adds to the app. */
public final class EditPart implements Part {
    /** More than this nobody wants to look through in a menu. */
    private static final int MOST = 300, REMIND_MS = 3000;

    /** Opens texts of every kind, also those whose name says nothing. */
    private static final class Editor implements Opener {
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
        r.opener(new Editor());
        r.life(new Life() {
            @Override
            public void front() {
                EditScreen.appShows();
                // Until then the editors that come back by themselves have taken their texts.
                Work.later(REMIND_MS, EditPart::remind);
            }

            @Override
            public void back() {
                EditScreen.appHides();
            }
        });
        Events.listen(new Events.Listener() {
            @Override
            public void forget(String source, String path) {
                Drafts.forget(source, path);
            }

            @Override
            public void moved(String source, String from, String toSource, String to) {
                Drafts.moved(source, from, toSource, to);
            }
        });
        r.tool(new Tool("edit.drafts", "Unsaved texts", "What you wrote and haven't saved", Icons.EDIT, state -> new DraftsScreen()));
        r.action(Action.onItems("edit.edit", "Edit", Icons.EDIT).group(Action.Group.OPEN).when(p -> p.items.size() == 1 && text(p.one()))
                .run(p -> Deck.editFile(p.spot(p.one()), p.one())));
        r.action(Action.onItems("edit.compare", "Compare", Icons.COMPARE).group(Action.Group.MORE).label(p -> p.items.size() == 2 ? "Compare" : "Compare with…")
                .when(p -> (p.items.size() == 2 || p.items.size() == 1 && p.other != null) && p.items.stream().allMatch(EditPart::perhaps)).run(EditPart::compare));
    }

    private static void remind() {
        Clip.tidy();
        Work.run(stop -> Drafts.news(), n -> {
            if (n > 0) Say.it(n == 1 ? "A text has unsaved changes." : Texts.number(n) + " texts have unsaved changes.", "Show", () -> Deck.openTool("edit.drafts"));
        }, e -> { });
    }

    private static boolean text(FileItem f) {
        Kind k = Kind.of(f);
        return !f.folder && (k == Kind.TEXT || k == Kind.CODE || Languages.knows(f.name));
    }

    /** Nothing says that it isn't a text. */
    private static boolean perhaps(FileItem f) {
        return text(f) || !f.folder && Kind.of(f) == Kind.OTHER;
    }

    /** Two files of one folder, or a file and one of the folder in the other pane. */
    private static void compare(Pick p) {
        Spot first = p.spot(p.items.get(0));
        if (p.items.size() == 2) {
            // The older one comes first, so that a plus is what the newer one has more.
            Spot second = p.spot(p.items.get(1));
            if (p.items.get(0).modified <= p.items.get(1).modified) compare(first, second);
            else compare(second, first);
            return;
        }
        Work.run(stop -> {
            List<FileItem> all = Deck.ask(p.other.source, () -> {
                List<FileItem> found = new ArrayList<>();
                p.other.source.list(p.other.path, f -> {
                    if (perhaps(f) && !p.other.child(f.name).equals(first)) found.add(f);
                }, stop);
                return found;
            }, stop);
            Order.NORMAL.sort(all);
            // Most likely it is about another version of the same file.
            all.sort(Comparator.comparing(f -> !f.name.equalsIgnoreCase(first.name())));
            return all;
        }, all -> {
            if (all.isEmpty()) {
                Say.it("The folder in the other pane has no text to compare it with.");
                return;
            }
            Menu m = new Menu("Compare with").note(first.name()).icon(Icons.COMPARE, Look.now().dim);
            for (FileItem f : all.subList(0, Math.min(MOST, all.size()))) m.add(text(f) ? Icons.TEXT : Icons.FILE, f.name, () -> compare(first, p.other.child(f.name)));
            Boxes.show(m, p.other);
        }, Say::failed);
    }

    private static void compare(Spot a, Spot b) {
        Deck.open(new CompareScreen(new CompareScreen.Side(a), new CompareScreen.Side(b)));
    }
}
