package dev.thorfiles.scan.screens;

import dev.thorfiles.app.Deck;
import dev.thorfiles.app.Pane;
import dev.thorfiles.app.Volumes;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.ops.Phrases;
import dev.thorfiles.ui.Icon;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.ui.Menu;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

/** Where a screen looks, and the menu in which the user says so. */
final class Places {
    private Places() {
    }

    /** All volumes of the device. */
    static List<Spot> device() {
        List<Spot> all = new ArrayList<>();
        for (FileSource s : Volumes.all()) all.add(new Spot(s, "/"));
        return all;
    }

    /** What the pane in use shows, or the whole device if that is its start page. */
    static List<Spot> here() {
        Spot s = Deck.front().spot();
        return s == null ? device() : Collections.singletonList(s);
    }

    /** For a heading. */
    static String name(Collection<Spot> places) {
        if (places.size() == 1) return places.iterator().next().name();
        return places.isEmpty() ? "Nowhere" : "Everything on this device";
    }

    /** For the end of a sentence, as the queue says it too. */
    static String called(Collection<Spot> places) {
        if (places.size() == 1) return called(places.iterator().next());
        return places.isEmpty() ? "no place" : "everything on this device";
    }

    static String called(Spot s) {
        return Phrases.place(s.source.id(), s.path);
    }

    /** What the name leaves out. */
    static String note(Collection<Spot> places) {
        if (places.size() == 1) return note(places.iterator().next());
        List<String> names = new ArrayList<>();
        for (Spot s : places) names.add(s.source.name());
        return String.join(", ", names);
    }

    static String note(Spot s) {
        Spot up = s.up();
        return up == null ? "All of it" : up.source.name() + (up.path.equals("/") ? "" : ", " + up.path.substring(1));
    }

    static Icon icon(Collection<Spot> places) {
        return places.size() == 1 ? icon(places.iterator().next()) : Icons.STORAGE;
    }

    static Icon icon(Spot s) {
        if (!s.path.equals("/")) return Icons.FOLDER;
        if (s.source.id().equals(Volumes.INTERNAL)) return Icons.STORAGE;
        return Volumes.all().contains(s.source) ? Icons.CARD : Icons.FOLDER_LINES;
    }

    static boolean isPrivate(Collection<Spot> places) {
        for (Spot s : places) if (s.isPrivate()) return true;
        return false;
    }

    static List<String> save(Collection<Spot> places) {
        List<String> all = new ArrayList<>();
        for (Spot s : places) all.add(s.save());
        return all;
    }

    /** What {@link #save} wrote down, without the places that are gone. */
    static List<Spot> parse(Collection<String> saved) {
        List<Spot> all = new ArrayList<>();
        for (String s : saved) {
            try {
                all.add(Spot.parse(s));
            } catch (IOException e) {
                // Such as a server that the user has removed.
            }
        }
        return all;
    }

    /** Asks for a place. Several together are only offered if the screen can work with them. */
    static void ask(String title, Collection<Spot> now, boolean several, Consumer<List<Spot>> chosen) {
        Menu m = new Menu(title).icon(Icons.FOLDER_LINES, 0);
        Set<Spot> near = new LinkedHashSet<>();
        for (Pane p : new Pane[]{Deck.front(), Deck.other()}) if (p != null && p.spot() != null) near.add(p.spot());
        Set<Spot> whole = new LinkedHashSet<>(device());
        for (Spot s : near) whole.add(new Spot(s.source, "/"));
        near.removeAll(whole);
        for (Spot s : near) m.add(Icons.FOLDER, s.name(), () -> chosen.accept(Collections.singletonList(s)));
        if (!near.isEmpty()) m.line();
        for (Spot s : whole) m.add(icon(s), s.source.name(), () -> chosen.accept(Collections.singletonList(s)));
        List<Spot> device = device();
        if (several && device.size() > 1) m.add(Icons.DECK, "Everything on this device", () -> chosen.accept(device));
        m.line();
        Spot start = now.isEmpty() ? Deck.front().spot() : now.iterator().next();
        m.add(Icons.FOLDER_LINES, "Another folder…", () -> Deck.chooseFolder(title, start, s -> chosen.accept(Collections.singletonList(s))));
        m.show();
    }
}
