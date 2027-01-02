package dev.thorfiles.nav;

import dev.thorfiles.app.Deck;
import dev.thorfiles.app.Place;
import dev.thorfiles.app.PlaceGroup;
import dev.thorfiles.app.Prefs;
import dev.thorfiles.fs.Events;
import dev.thorfiles.fs.Kind;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.ui.Ask;
import dev.thorfiles.ui.Field;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.ui.Menu;
import dev.thorfiles.ui.Say;
import dev.thorfiles.ui.Work;

import org.json.JSONArray;
import org.json.JSONException;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Folders and files that the user wants at hand. Nothing from a private place is in it. */
public final class Favorites extends PlaceGroup {
    private static final String LIST = "list";

    private static final class One {
        final String saved;
        final boolean folder;
        String name;

        One(String saved, boolean folder, String name) {
            this.saved = saved;
            this.folder = folder;
            this.name = name;
        }
    }

    private static Favorites it;
    private final List<One> all = new ArrayList<>();

    public Favorites() {
        super("favorites", "Favorites");
        it = this;
        try {
            JSONArray a = new JSONArray(prefs().text(LIST, "[]"));
            for (int i = 0; i + 2 < a.length(); i += 3) all.add(new One(a.getString(i), a.getBoolean(i + 1), a.getString(i + 2)));
        } catch (JSONException e) {
            // Then it starts empty.
        }
        Events.listen(new Events.Listener() {
            @Override
            public void forget(String source, String path) {
                String saved = Spot.save(source, path), below = saved + "/";
                Work.main(() -> {
                    if (all.removeIf(o -> o.saved.equals(saved) || o.saved.startsWith(below))) keep();
                });
            }
        });
    }

    private static Prefs prefs() {
        return Prefs.of("favorites");
    }

    private void keep() {
        JSONArray a = new JSONArray();
        for (One o : all) a.put(o.saved).put(o.folder).put(o.name);
        prefs().put(LIST, a.toString());
        changed();
    }

    static boolean has(Spot s) {
        String saved = s.save();
        for (One o : it.all) if (o.saved.equals(saved)) return true;
        return false;
    }

    /** Puts it in or takes it out. */
    static void turn(Spot s, boolean folder) {
        String saved = s.save();
        if (it.all.removeIf(o -> o.saved.equals(saved))) {
            Say.it("“" + s.name() + "” is no favorite any more.");
        } else {
            it.all.add(new One(saved, folder, s.name()));
            Say.it("“" + s.name() + "” is a favorite now.");
        }
        it.keep();
    }

    @Override
    public List<Place> places() {
        List<Place> list = new ArrayList<>();
        for (One o : all) {
            Place p = new Place(o.saved, o.name, o.folder ? Icons.STAR : Icons.of(Kind.of(o.name))).menu(m -> menu(m, o));
            if (o.folder) p.at(o.saved);
            else p.run(() -> Work.run(stop -> Spot.parse(o.saved), Deck::openFile, Say::failed));
            list.add(p);
        }
        return list;
    }

    private void menu(Menu m, One o) {
        int i = all.indexOf(o);
        if (i > 0) m.add(Icons.UP, "Further up", () -> move(i, i - 1));
        if (i + 1 < all.size()) m.add(Icons.DOWN, "Further down", () -> move(i, i + 1));
        m.add(Icons.RENAME, "Another name…", () -> rename(o));
        m.add(Icons.CLOSE, "Take out of favorites", () -> {
            all.remove(o);
            keep();
        });
    }

    private void move(int from, int to) {
        Collections.swap(all, from, to);
        keep();
    }

    private void rename(One o) {
        String[] typed = {o.name};
        new Ask("Another name").text("The file itself keeps its name.").view(k -> {
            Field f = k.field("Name", typed[0]);
            f.onChange(s -> typed[0] = s);
            return f;
        }).main("Save", () -> {
            if (!typed[0].trim().isEmpty()) o.name = typed[0].trim();
            keep();
        }).cancel("Cancel").show();
    }
}
