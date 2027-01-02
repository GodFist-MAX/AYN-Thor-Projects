package dev.thorfiles.scan.screens;

import dev.thorfiles.app.Action;
import dev.thorfiles.app.Deck;
import dev.thorfiles.app.Pick;
import dev.thorfiles.app.Registry;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.scan.FileTable;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.ui.Menu;
import dev.thorfiles.ui.Press;
import dev.thorfiles.ui.Texts;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Turns files from anywhere into what the app's actions work with: files of one place. */
final class Picks {
    private Picks() {
    }

    /** One for each place. What lies in a folder that is there as well is left out, because it goes along anyway. */
    static List<Pick> of(FileTable table, Collection<Integer> rows) {
        Map<String, List<Integer>> places = new LinkedHashMap<>();
        Set<Integer> all = new HashSet<>(rows);
        for (int row : rows) {
            boolean goesAlong = table.is(row, FileTable.GONE);
            for (int p = table.parent(row); p != FileTable.NONE && !goesAlong; p = table.parent(p)) goesAlong = all.contains(p);
            if (!goesAlong) places.computeIfAbsent(table.source(row).id(), id -> new ArrayList<>()).add(row);
        }
        List<Pick> picks = new ArrayList<>();
        for (List<Integer> in : places.values()) picks.add(pick(table, in));
        return picks;
    }

    private static Pick pick(FileTable table, List<Integer> rows) {
        List<FileItem> items = new ArrayList<>();
        String folder = null;
        for (int row : rows) {
            FileItem item = table.item(row);
            items.add(item);
            String in = FilePath.parent(item.path);
            if (in == null) in = item.path;
            if (folder == null) folder = in;
            while (!FilePath.isIn(folder, in)) folder = FilePath.parent(folder);
        }
        return new Pick(null, table.source(rows.get(0)), folder, items, target());
    }

    /** Where files go to if nobody says something else. */
    private static Spot target() {
        return Deck.other() == null ? null : Deck.other().spot();
    }

    /** The app's menu for these files. If they come from several places, the user first says which ones he means. */
    static void menu(List<Pick> picks) {
        if (picks.size() == 1) Deck.menu(picks.get(0));
        if (picks.size() < 2) return;
        Menu m = new Menu("From which place?").icon(Icons.STORAGE, 0).note("The marked files come from several places.");
        for (Pick p : picks) {
            m.add(Places.icon(new Spot(p.source, "/")), Texts.count(p.items.size(), "item", "items") + " from " + p.source.name(), () -> Deck.menu(p));
        }
        m.show();
    }

    static void delete(List<Pick> picks) {
        for (Pick p : picks) Registry.get().jobs().trash(p.source, p.paths());
    }

    /** Starts what this button does in the whole app. True if there is something. */
    static boolean start(Press button, List<Pick> picks) {
        boolean any = false;
        for (Pick p : picks) {
            for (Action a : Registry.get().actions()) {
                if (!button.same(a.button()) || !a.items || !a.fits(p)) continue;
                a.start(p);
                any = true;
                break;
            }
        }
        return any;
    }
}
