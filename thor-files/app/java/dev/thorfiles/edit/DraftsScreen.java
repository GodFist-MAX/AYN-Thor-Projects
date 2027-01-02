package dev.thorfiles.edit;

import android.view.View;
import android.view.ViewGroup;

import dev.thorfiles.app.Deck;
import dev.thorfiles.app.Screen;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.Sources;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.ui.Ask;
import dev.thorfiles.ui.Hints;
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

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** All texts that were never saved, because the user wanted to go on later or because the app was ended. */
final class DraftsScreen extends Screen {
    /** A text, and where its file is if that can be reached. */
    private static final class Item {
        final EditFile.Left left;
        final String title, note;

        Item(EditFile.Left left, String title, String note) {
            this.left = left;
            this.title = title;
            this.note = note;
        }
    }

    private List<Item> items;
    private Lines list;
    private ViewGroup place;

    DraftsScreen() {
        read();
    }

    private void read() {
        Work.run(stop -> {
            List<Item> all = new ArrayList<>();
            for (EditFile.Left l : EditFile.left(Drafts.folder(), Drafts.KEYS)) all.add(item(l));
            return all;
        }, all -> {
            items = all;
            show();
        }, e -> {
            Say.failed(e);
            items = new ArrayList<>();
            show();
        });
    }

    /** The name of a text from a locked place stays hidden. */
    private static Item item(EditFile.Left l) {
        String when = "Written " + Texts.when(l.changed);
        FileSource s;
        try {
            s = Sources.hold(l.source);
        } catch (IOException e) {
            return new Item(l, "A text from a place that can't be reached now", when);
        }
        try {
            return new Item(l, l.name, when + "  ·  " + s.name() + FilePath.parent(l.path));
        } finally {
            Sources.release(s);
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
            ((Row) v).title(items.get(i).title).note(items.get(i).note);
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

    private void open(Item i) {
        Work.run(stop -> {
            try {
                FileSource s = Sources.hold(i.left.source);
                return new Spot(s, i.left.path);
            } catch (IOException e) {
                return e;
            }
        }, r -> {
            if (r instanceof Spot) {
                close();
                Deck.open(new EditScreen((Spot) r, i.left));
                Sources.release(((Spot) r).source);
            } else {
                new Ask("The place of this text can't be reached").icon(Icons.WARNING).text(Say.why((IOException) r) + "\n\nThe text itself is here, and can be saved somewhere else.").main("Open it", () -> {
                    close();
                    Deck.open(new EditScreen((Spot) null, i.left));
                }).cancel("Cancel").show();
            }
        }, Say::failed);
    }

    private void menu(Item i) {
        new Menu(i.title).note(i.note).icon(Icons.TEXT, Kit.of(place).look.dim).add(Icons.EDIT, "Go on writing", () -> open(i)).danger(Icons.TRASH, "Delete", null, () -> delete(i)).show();
    }

    private void delete(Item i) {
        new Ask("Delete the unsaved text?").icon(Icons.TRASH).text(i.title + "\n\nThe file itself stays as it was saved last.").danger("Delete", () -> {
            Work.run(stop -> {
                i.left.discard();
                return null;
            }, x -> read(), Say::failed);
        }).cancel("Cancel").show();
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
    protected void detach() {
        place = null;
        list = null;
    }
}
