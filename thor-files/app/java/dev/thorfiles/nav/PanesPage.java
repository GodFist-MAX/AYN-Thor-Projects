package dev.thorfiles.nav;

import dev.thorfiles.app.Deck;
import dev.thorfiles.app.Form;
import dev.thorfiles.app.Prefs;
import dev.thorfiles.app.SettingsPage;
import dev.thorfiles.app.Thumbs;
import dev.thorfiles.ui.Icon;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.ui.Say;
import dev.thorfiles.ui.Texts;
import dev.thorfiles.ui.Work;

/** The settings of the panes. */
public final class PanesPage implements SettingsPage {
    private static final String ROWS = "rows", TREE = "tree", SIZES = "sizes", THUMBS = "thumbs", THUMBS_FAR = "thumbs-far", START = "start", DROP = "drop";

    static Prefs prefs() {
        return Prefs.of("panes");
    }

    /** From 0 for many rows to 2 for large ones. */
    static int density() {
        String s = prefs().text(ROWS, "normal");
        return s.equals("tight") ? 0 : s.equals("roomy") ? 2 : 1;
    }

    /** Whether the tree stands beside the files of the top pane. */
    static boolean tree() {
        return prefs().is(TREE, true);
    }

    static void tree(boolean on) {
        prefs().put(TREE, on);
    }

    static boolean sizes() {
        return prefs().is(SIZES, true);
    }

    /** Whether the tabs of the last time come back. */
    static boolean goesOn() {
        return prefs().text(START, "last").equals("last");
    }

    /** What letting go of a dragged file does: "ask", "copy" or "move". */
    static String drop() {
        return prefs().text(DROP, "ask");
    }

    static void drop(String how) {
        prefs().put(DROP, how);
    }

    @Override
    public String id() {
        return "panes";
    }

    @Override
    public String name() {
        return "Panes";
    }

    @Override
    public String note() {
        return "Rows, folder tree, small pictures";
    }

    @Override
    public Icon icon() {
        return Icons.LIST;
    }

    @Override
    public void build(Form f) {
        Prefs p = prefs();
        f.choice(p, ROWS, "normal", "Rows", null, PanesPage::again, "tight", "Many", "normal", "Normal", "roomy", "Large");
        f.toggle(p, TREE, true, "Folder tree on top", "Beside the files, while both screens are in use. Start opens it everywhere else.", b -> again());
        f.choice(p, START, "last", "At the start", null, null, "last", "Go on with the last tabs", "places", "Show the places");
        f.choice(p, DROP, "ask", "Dragging files to another folder", null, null, "ask", "Ask me", "copy", "Copies them", "move", "Moves them");
        f.head("What the rows show");
        f.toggle(p, SIZES, true, "Sizes of folders", "Counted while a folder is open.", b -> again());
        f.toggle(p, THUMBS, true, "Small pictures", "Of photos, videos, music and apps.", b -> again());
        f.toggle(p, THUMBS_FAR, false, "Also for servers and the cloud", "Each picture has to be loaded first.", b -> again());
        f.link(Icons.TRASH, "Delete the small pictures", "They are made again when they are needed.", () -> Work.run(() -> {
            long size = Thumbs.used();
            Thumbs.clear();
            Say.it(size == 0 ? "There are none." : Texts.size(size) + " are free again.");
        }));
    }

    private static void again() {
        Deck.panesAgain();
    }
}
