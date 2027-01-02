package dev.thorfiles.edit;

import android.view.View;
import android.view.ViewGroup;

import dev.thorfiles.app.Deck;
import dev.thorfiles.app.Screen;
import dev.thorfiles.fs.Events;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.fs.StoppedException;
import dev.thorfiles.ui.Ask;
import dev.thorfiles.ui.Hints;
import dev.thorfiles.ui.Icon;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.ui.Kit;
import dev.thorfiles.ui.Lines;
import dev.thorfiles.ui.Menu;
import dev.thorfiles.ui.Press;
import dev.thorfiles.ui.Row;
import dev.thorfiles.ui.Say;
import dev.thorfiles.ui.Texts;
import dev.thorfiles.ui.Type;
import dev.thorfiles.ui.Work;
import dev.thorfiles.view.Boxes;
import dev.thorfiles.view.Keep;

import java.io.Closeable;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/** All texts that were never saved, because the user wanted to go on later or because the app was ended. */
final class DraftsScreen extends Screen {
    /** A text and what may show of it now. */
    private static final class Item {
        final EditFile.Left left;
        /** Null if its place is locked or can't be reached. */
        final Spot file;
        final String title, note;
        /** What the user can do about a private text that no password opens now. */
        final String help;

        Item(EditFile.Left left, Spot file, String title, String note) {
            this(left, file, title, note, null);
        }

        private Item(EditFile.Left left, Spot file, String title, String note, String help) {
            this.left = left;
            this.file = file;
            this.title = title;
            this.note = note;
            this.help = help;
        }

        static Item locked(EditFile.Left left) {
            return new Item(left, null, "A text from a locked vault", when(left));
        }

        /** known: whether the place is still there that its file left for a vault. */
        static Item lost(EditFile.Left left, boolean known) {
            return known ? new Item(left, null, "A text whose file went into a vault", when(left), "Its file went into a vault. Open the file there, then what you wrote is back.")
                    : new Item(left, null, "A text from a vault that isn't in the list any more", when(left),
                            "This text is from a vault that isn't in the list any more. Add the vault again and unlock it, then the text opens.");
        }

        Icon icon() {
            return left.hidden && file == null ? Icons.LOCK : Icons.TEXT;
        }

        private static String when(EditFile.Left left) {
            return "Written " + Texts.when(left.changed);
        }
    }

    private final Closeable events;
    private List<Item> items;
    /** Counts what was read, so that nothing from before a lock shows after it. */
    private int turn;
    private Lines list;
    private ViewGroup place;

    DraftsScreen() {
        events = Events.listen(new Events.Listener() {
            @Override
            public void locked(String source) {
                Work.main(() -> {
                    if (items != null) items.replaceAll(i -> i.file != null && i.file.isIn(source) ? Item.locked(i.left) : i);
                    show();
                    read();
                });
            }

            @Override
            public void forget(String source, String path) {
                Keep.inOrder(() -> Work.main(DraftsScreen.this::read));
            }

            @Override
            public void moved(String source, String from, String toSource, String to) {
                forget(source, from);
            }
        });
        read();
    }

    private void read() {
        int mine = ++turn;
        Work.run(stop -> {
            List<Item> all = new ArrayList<>();
            for (EditFile.Left l : EditFile.left(Drafts.folder(), Drafts.KEYS)) all.add(item(l, stop));
            return all;
        }, all -> {
            if (mine != turn) return;
            items = all;
            show();
        }, e -> {
            if (mine != turn) return;
            Say.failed(e);
            items = new ArrayList<>();
            show();
        });
    }

    /** A text from a vault only has its name here while that is unlocked. */
    private static Item item(EditFile.Left l, Stop stop) throws StoppedException {
        try {
            Spot s = Reach.of(l, null, stop);
            if (s != null) return new Item(l, s, l.name, Item.when(l) + "  ·  " + s.source.name() + FilePath.parent(l.path));
            if (l.hidden) return Item.lost(l, Reach.isKnown(l.source));
            return new Item(l, null, l.name, Item.when(l) + "  ·  Its place isn't there any more");
        } catch (StoppedException e) {
            throw e;
        } catch (IOException e) {
            return SourceException.kind(e) == SourceException.Kind.LOCKED ? Item.locked(l) : new Item(l, null, "A text from a vault that can't be read now", Item.when(l));
        }
    }

    @Override
    protected boolean both() {
        return false;
    }

    @Override
    protected String title() {
        return "Unsaved texts";
    }

    @Override
    protected void attach(ViewGroup top, ViewGroup bottom) {
        place = top;
        show();
    }

    private void show() {
        if (place == null || items == null) return;
        Kit k = Kit.of(place);
        place.setBackgroundColor(k.look.ground);
        if (items.isEmpty()) {
            list = null;
            Kit.fill(place, k.empty(Icons.EDIT, "Everything is saved", "When the app is closed while a text has changes that aren't saved, the text waits here.", null));
            changed();
            return;
        }
        list = new Lines(k, new Rows(k));
        Kit.fill(place, k.column(k.pad(k.text(Type.TITLE, title()), 16, 12), k.growDown(list)));
        changed();
    }

    private final class Rows extends Lines.Adapter {
        private final Kit k;

        Rows(Kit k) {
            this.k = k;
        }

        @Override
        public int count() {
            return items.size();
        }

        @Override
        public int height(int kind, int width) {
            return Row.height(k, false);
        }

        @Override
        public View make(Kit k, int kind) {
            return k.row(Icons.TEXT, "", "");
        }

        @Override
        public void bind(View v, int i) {
            Item t = items.get(i);
            ((Row) v).icon(t.icon()).title(t.title).note(t.note);
        }

        @Override
        public void click(int i) {
            open(items.get(i));
        }

        @Override
        public void hold(int i) {
            menu(items.get(i));
        }

        @Override
        public String hint(int i) {
            return "Go on writing";
        }
    }

    /** Asks for the password first if the text is from a vault, so that not even its name shows before. */
    private void open(Item i) {
        unlocked(i, now -> {
            if (now.file != null) {
                close();
                Deck.open(new EditScreen(now.file, now.left));
            } else if (now.help != null) {
                new Ask("This text can't be opened now").icon(Icons.LOCK).text(now.help).cancel("Close").show();
            } else if (!now.left.hidden) {
                isGone(now);
            }
        });
    }

    /** What may show of it after the user was asked for the password, if it needs one. */
    private static void unlocked(Item i, Consumer<Item> then) {
        Work.run(stop -> {
            Reach.of(i.left, Deck::ask, stop);
            return item(i.left, stop);
        }, then, Say::failed);
    }

    private void isGone(Item i) {
        new Ask("The place of this text isn't there any more").icon(Icons.WARNING).text("The text itself is here, and can be saved somewhere else.").main("Open it", () -> {
            close();
            Deck.open(new EditScreen((Spot) null, i.left));
        }).cancel("Cancel").show();
    }

    private void menu(Item i) {
        Boxes.show(new Menu(i.title).note(i.note).icon(i.icon(), Kit.of(place).look.dim).add(Icons.EDIT, "Go on writing", () -> open(i)).danger(Icons.TRASH, "Delete", null, () -> delete(i)), i.file);
    }

    /** The password comes first here too. Only a text whose vault is gone goes without one, or else it could never go. */
    private void delete(Item i) {
        if (!i.left.hidden) {
            confirm(i);
            return;
        }
        unlocked(i, now -> {
            read();
            confirm(now);
        });
    }

    private void confirm(Item i) {
        Boxes.show(new Ask("Delete the unsaved text?").icon(Icons.TRASH).text(i.title + "\n\nThe file itself stays as it was saved last.").danger("Delete", () -> {
            Work.run(stop -> {
                i.left.discard();
                return null;
            }, x -> read(), Say::failed);
        }).cancel("Cancel"), i.file);
    }

    @Override
    protected boolean press(Press p) {
        if (!p.is(Press.Key.Y) || list == null || list.row() < 0 || list.row() >= items.size()) return false;
        if (!p.again) menu(items.get(list.row()));
        return true;
    }

    @Override
    protected List<Hints.Hint> hints(boolean second) {
        return list == null ? super.hints(second) : Hints.of("Y", "Menu");
    }

    @Override
    protected boolean isPrivate() {
        return items != null && items.stream().anyMatch(i -> i.file != null && i.file.isPrivate());
    }

    @Override
    protected void detach() {
        place = null;
        list = null;
    }

    @Override
    protected void closed() {
        turn++;
        try {
            events.close();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
