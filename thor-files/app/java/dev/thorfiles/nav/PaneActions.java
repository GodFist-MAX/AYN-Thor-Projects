package dev.thorfiles.nav;

import android.view.KeyEvent;

import dev.thorfiles.app.Action;
import dev.thorfiles.app.Deck;
import dev.thorfiles.app.Pick;
import dev.thorfiles.app.Registry;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.ui.Press;
import dev.thorfiles.ui.Say;

import java.util.ArrayList;
import java.util.List;

/** What the panes themselves add to the menus: where to go, how to look at a folder, and what is known about files. */
public final class PaneActions {
    static final String LOOK = "core.look";

    private PaneActions() {
    }

    public static void register(Registry r) {
        r.action(Action.onItems("core.open-other", "Open in the other pane", Icons.SWAP).group(Action.Group.OPEN).brief("Other pane")
                .when(p -> inPane(p) && p.one() != null && p.one().folder).run(p -> pane(p).home.opposite(pane(p)).go(p.spot(p.one()))));
        r.action(Action.onItems("core.new-tab", "Open in a new tab", Icons.PLUS).group(Action.Group.OPEN).brief("New tab")
                .when(p -> inPane(p) && p.one() != null && p.one().folder).run(p -> p.pane.newTab(p.spot(p.one()))));
        r.action(Action.onItems(LOOK, "Quick look", Icons.EYE).group(Action.Group.OPEN).brief("Look").button(Press.of(Press.Key.R3))
                .when(PaneActions::inPane).run(p -> pane(p).home.look(pane(p))));
        r.action(Action.onItems("core.star", "Add to favorites", Icons.STAR).brief("Favorite").when(p -> p.one() != null && !p.spot().isPrivate())
                .label(p -> starLabel(p.spot(p.one()))).run(p -> Favorites.turn(p.spot(p.one()), p.one().folder)));
        r.action(Action.onItems("core.copy-path", "Copy the path", Icons.LINK).brief("Copy path").when(p -> !p.spot().isPrivate())
                .label(p -> p.one() == null ? "Copy the paths" : "Copy the path").run(PaneActions::copyPaths));
        r.action(Action.onItems("core.details", "Details", Icons.INFO).run(Details::show));

        r.action(Action.onFolder("core.view", "Order and view", Icons.EYE).group(Action.Group.OPEN).brief("View").button(Press.second(Press.Key.R3))
                .when(PaneActions::inPane).run(p -> ViewMenu.show(pane(p))));
        r.action(Action.onFolder("core.mark-all", "Mark all", Icons.CHECK_ALL).group(Action.Group.OPEN).key(KeyEvent.KEYCODE_A, true)
                .when(p -> inPane(p) && !p.pane.items().isEmpty()).run(p -> {
                    pane(p).tab().markAll();
                    pane(p).changed();
                }));
        r.action(Action.onFolder("core.refresh", "Refresh", Icons.REFRESH).group(Action.Group.OPEN).key(KeyEvent.KEYCODE_R, true)
                .when(PaneActions::inPane).run(p -> p.pane.refresh()));
        r.action(Action.onFolder("core.path", "Go to a path…", Icons.KEYBOARD).group(Action.Group.OPEN).brief("Path").key(KeyEvent.KEYCODE_L, true)
                .when(PaneActions::inPane).run(p -> GoTo.show(pane(p))));
        r.action(Action.onFolder("core.same", "The same folder in the other pane", Icons.SWAP).group(Action.Group.OPEN).brief("Same here")
                .when(p -> inPane(p) && !p.spot().equals(p.other)).run(p -> pane(p).home.opposite(pane(p)).go(p.spot())));
        r.action(Action.onFolder("core.star-folder", "Add to favorites", Icons.STAR).brief("Favorite").when(p -> !p.spot().isPrivate())
                .label(p -> starLabel(p.spot())).run(p -> Favorites.turn(p.spot(), true)));
        r.action(Action.onFolder("core.details-folder", "Details", Icons.INFO).run(Details::show));

        r.action(Action.onItems("core.share", "Share", Icons.SHARE).group(Action.Group.SHARE).when(p -> files(p).size() == p.items.size())
                .run(p -> Deck.share(p.source, p.items)));
        r.action(Action.onItems("core.open-as", "Open as…", Icons.OPEN_WITH).group(Action.Group.OPEN).brief("Open as").when(p -> p.one() != null && !p.one().folder)
                .run(p -> Deck.openAs(p.spot(p.one()), p.one(), files(p))));
    }

    private static boolean inPane(Pick p) {
        return p.pane instanceof PaneModel;
    }

    private static PaneModel pane(Pick p) {
        return (PaneModel) p.pane;
    }

    private static String starLabel(Spot s) {
        return Favorites.has(s) ? "Take out of favorites" : "Add to favorites";
    }

    private static List<FileItem> files(Pick p) {
        List<FileItem> all = new ArrayList<>();
        for (FileItem i : p.items) if (!i.folder) all.add(i);
        return all;
    }

    private static void copyPaths(Pick p) {
        List<String> all = new ArrayList<>();
        for (FileItem i : p.items) all.add(Details.path(p.spot(i)));
        Details.copyPath(all);
        Say.it(all.size() == 1 ? "The path is in the clipboard." : all.size() + " paths are in the clipboard.");
    }
}
