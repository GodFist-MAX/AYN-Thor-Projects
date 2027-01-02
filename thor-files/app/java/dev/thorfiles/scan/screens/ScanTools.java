package dev.thorfiles.scan.screens;

import android.view.KeyEvent;

import dev.thorfiles.app.Action;
import dev.thorfiles.app.Deck;
import dev.thorfiles.app.Registry;
import dev.thorfiles.app.Tool;
import dev.thorfiles.ops.Ops;
import dev.thorfiles.ops.screens.Hub;
import dev.thorfiles.scan.FolderSizes;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.ui.Press;

import java.util.Collections;

/** What this part adds to the app. */
public final class ScanTools {
    private ScanTools() {
    }

    public static void register(Registry r) {
        FolderSizes sizes = Running.add(new FolderSizes());
        r.sizes(sizes);
        r.life(Running.life());
        Running.watchVolumes();
        Hub.ops().listen(new Ops.Listener() {
            @Override
            public void moved(String source, String from, String toSource, String to) {
                sizes.moved(source, from, toSource, to);
            }

            @Override
            public void gone(String source, String path) {
                sizes.gone(source, path);
            }
        });
        r.action(Action.onFolder("ops.search", "Search here", Icons.SEARCH).brief("Search").group(Action.Group.OPEN)
                .button(Press.of(Press.Key.SELECT)).key(KeyEvent.KEYCODE_F, true)
                .run(p -> SearchScreen.open(Collections.singletonList(p.spot()))));
        // In the menu of a file that no pane shows. In a pane it is in its folder already.
        r.action(Action.onItems("scan.show", "Show in its folder", Icons.FOLDER_LINES).group(Action.Group.OPEN)
                .when(p -> p.pane == null && p.one() != null).run(p -> Deck.showItem(p.spot(p.one()))));
        r.action(Action.onFolder("scan.usage", "What takes up space", Icons.CHART).group(Action.Group.MORE)
                .run(p -> StorageScreen.open(Collections.singletonList(p.spot()), true)));
        r.tool(new Tool(SearchScreen.ID, "Search", "Finds files by name or content", Icons.SEARCH, SearchScreen::new));
        r.tool(new Tool(StorageScreen.ID, "Storage", "What takes up space", Icons.CHART, StorageScreen::new));
    }
}
