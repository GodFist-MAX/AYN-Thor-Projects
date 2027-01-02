package dev.thorfiles.ops.screens;

import android.view.KeyEvent;

import dev.thorfiles.app.Action;
import dev.thorfiles.app.Deck;
import dev.thorfiles.app.Pick;
import dev.thorfiles.app.Registry;
import dev.thorfiles.fs.Can;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.ops.Job;
import dev.thorfiles.ops.Phrases;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.ui.Press;
import dev.thorfiles.ui.Say;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** Everything that changes files, as it stands in the menus, in the tool bar and on the buttons. */
final class Acts {
    private final Board board;

    private Acts(Board board) {
        this.board = board;
    }

    static void register(Registry r, Board board) {
        new Acts(board).register(r);
    }

    private void register(Registry r) {
        r.action(Action.onItems("ops.copy", "Copy to the other pane", Icons.COPY).group(Action.Group.TRANSFER).brief("Copy")
                .button(Press.second(Press.Key.A)).key(KeyEvent.KEYCODE_F5, false).label(p -> toOther(p, false)).run(p -> other(p, false)));
        r.action(Action.onItems("ops.move", "Move to the other pane", Icons.MOVE).group(Action.Group.TRANSFER).brief("Move")
                .button(Press.second(Press.Key.X)).key(KeyEvent.KEYCODE_F6, false).when(Acts::writes).label(p -> toOther(p, true)).run(p -> other(p, true)));
        r.action(Action.onItems("ops.copy-to", "Copy to another folder…", Icons.COPY).group(Action.Group.TRANSFER).brief("Copy to").when(Acts::hasOther).run(p -> choose(p, false)));
        r.action(Action.onItems("ops.move-to", "Move to another folder…", Icons.MOVE).group(Action.Group.TRANSFER).brief("Move to")
                .when(p -> writes(p) && hasOther(p)).run(p -> choose(p, true)));
        r.action(Action.onItems("ops.mark-copy", "Copy, to paste it later", Icons.COPY).group(Action.Group.TRANSFER).brief("Copy later")
                .key(KeyEvent.KEYCODE_C, true).run(p -> keep(p, false)));
        r.action(Action.onItems("ops.mark-cut", "Cut, to paste it later", Icons.CUT).group(Action.Group.TRANSFER).brief("Cut")
                .key(KeyEvent.KEYCODE_X, true).when(Acts::writes).run(p -> keep(p, true)));

        r.action(Action.onItems("ops.rename", "Rename…", Icons.RENAME).group(Action.Group.CHANGE).brief("Rename").key(KeyEvent.KEYCODE_F2, false).when(Acts::writes)
                .label(p -> p.one() != null ? "Rename…" : "Rename " + p.items.size() + " items…").run(Acts::rename));
        r.action(Action.onItems("ops.gather", "New folder with these…", Icons.NEW_FOLDER).group(Action.Group.CHANGE).brief("Gather").when(Acts::writes).run(NameBox::gather));

        r.action(Action.onItems("ops.trash", "Delete", Icons.TRASH).group(Action.Group.DELETE).brief("Delete").danger()
                .button(Press.second(Press.Key.Y)).key(KeyEvent.KEYCODE_FORWARD_DEL, false).when(Acts::writes)
                .label(p -> p.can(Can.MOVE) || p.can(Can.TRASH) ? "Move into the trash" : "Delete…").run(Acts::trash));
        r.action(Action.onItems("ops.delete", "Delete for good…", Icons.TRASH).group(Action.Group.DELETE).brief("For good").danger()
                .when(p -> writes(p) && p.can(Can.MOVE) && !p.can(Can.TRASH)).run(p -> {
                    Hub.ops().delete(p.source.id(), p.paths(), false);
                    unmark(p);
                }));

        // An item's menu has those of its folder at its far end, and this is what somebody came here for.
        r.action(Action.onItems("ops.paste-beside", "Paste", Icons.PASTE).group(Action.Group.TRANSFER).brief("Paste")
                .when(p -> p.folder != null && !Clip.isEmpty() && writes(p)).label(p -> (Clip.isCut() ? "Move " : "Paste ") + clip() + " into " + Where.name(p.spot())).run(Acts::paste));
        r.action(Action.onFolder("ops.paste", "Paste", Icons.PASTE).group(Action.Group.TRANSFER).brief("Paste").key(KeyEvent.KEYCODE_V, true)
                .when(p -> !Clip.isEmpty() && writes(p)).label(p -> (Clip.isCut() ? "Move " : "Paste ") + clip() + " here").run(Acts::paste));
        r.action(Action.onFolder("ops.new-folder", "New folder…", Icons.NEW_FOLDER).group(Action.Group.MAKE).brief("New folder").key(KeyEvent.KEYCODE_F7, false)
                .when(Acts::writes).run(p -> NameBox.newFolder(p.spot(), items(p))));
        r.action(Action.onFolder("ops.new-file", "New file…", Icons.NEW_FILE).group(Action.Group.MAKE).brief("New file")
                .when(Acts::writes).run(p -> NameBox.newFile(p.spot(), items(p))));
        r.action(Action.onFolder("ops.rename-all", "Rename all files here…", Icons.RENAME).group(Action.Group.CHANGE).brief("Rename all")
                .when(p -> writes(p) && p.pane != null && files(p).size() > 1).run(p -> Batch.open(p.source, files(p), () -> { })));
        r.action(Action.onFolder("ops.undo", "Undo", Icons.UNDO).group(Action.Group.CHANGE).brief("Undo").button(Press.second(Press.Key.B)).key(KeyEvent.KEYCODE_Z, true)
                .label(p -> label("Undo: ", Hub.ops().undoable())).run(p -> board.undo()));
        r.action(Action.onFolder("ops.redo", "Redo", Icons.REDO).group(Action.Group.CHANGE).brief("Redo").key(KeyEvent.KEYCODE_Y, true)
                .when(p -> Hub.ops().redoable() != null).label(p -> label("Redo: ", again())).run(p -> board.redo()));
    }

    private static boolean writes(Pick p) {
        return p.can(Can.WRITE);
    }

    private static boolean hasOther(Pick p) {
        return p.other != null;
    }

    private static List<FileItem> items(Pick p) {
        return p.pane == null ? null : p.pane.items();
    }

    private static List<FileItem> files(Pick p) {
        List<FileItem> all = new ArrayList<>();
        for (FileItem i : p.pane.items()) if (!i.folder) all.add(i);
        return all;
    }

    private static void unmark(Pick p) {
        if (p.pane != null) p.pane.unmark();
    }

    /** What "Redo" does again. */
    private static Job again() {
        Job undo = Hub.ops().redoable();
        return undo == null ? null : Hub.ops().job(undo.undoes());
    }

    private static String label(String before, Job j) {
        return j == null ? before.replace(": ", "") : before + Phrases.title(j);
    }

    // To another folder.

    private static boolean here(Pick p) {
        return p.spot().equals(p.other);
    }

    private static String toOther(Pick p, boolean move) {
        if (p.other == null || move && here(p)) return move ? "Move to…" : "Copy to…";
        return here(p) ? "Make a second copy here" : (move ? "Move to " : "Copy to ") + Where.name(p.other);
    }

    private static void other(Pick p, boolean move) {
        if (p.other == null || move && here(p)) choose(p, move);
        else send(p, move, p.other);
    }

    private static void choose(Pick p, boolean move) {
        Deck.chooseFolder((move ? "Move " : "Copy ") + Where.what(p) + " to", p.other != null ? p.other : p.spot(), to -> send(p, move, to));
    }

    private static void send(Pick p, boolean move, Spot to) {
        if (!to.source.can().contains(Can.WRITE)) {
            Say.it("Nothing can be written to " + Where.name(to) + ".");
            return;
        }
        if (move && p.spot().equals(to)) {
            Say.it("They are in that folder already.");
            return;
        }
        if (move) Registry.get().jobs().move(p.source, p.paths(), to.source, to.path);
        else Registry.get().jobs().copy(p.source, p.paths(), to.source, to.path);
        unmark(p);
    }

    private static void keep(Pick p, boolean cut) {
        Clip.set(p.source, p.paths(), cut);
        unmark(p);
        Say.it(Where.what(p) + (p.items.size() == 1 ? " is" : " are") + " ready. Go to another folder and choose “" + (cut ? "Move" : "Paste") + "” in its menu.");
    }

    private static String clip() {
        List<String> all = Clip.paths();
        return all.size() == 1 ? "“" + FilePath.name(all.get(0)) + "”" : all.size() + " items";
    }

    private static void paste(Pick p) {
        FileSource from = Clip.source();
        List<String> paths = Clip.paths();
        if (Clip.isCut()) {
            boolean here = from.id().equals(p.source.id());
            for (String s : paths) here &= Objects.equals(FilePath.parent(s), p.folder);
            if (here) {
                Say.it("They are in this folder already.");
                return;
            }
            Registry.get().jobs().move(from, paths, p.source, p.folder);
            Clip.clear();
        } else {
            Registry.get().jobs().copy(from, paths, p.source, p.folder);
        }
    }

    // In this folder.

    private static void rename(Pick p) {
        if (p.one() != null) {
            NameBox.rename(p.spot(p.one()), items(p));
        } else {
            Batch.open(p.source, p.items, () -> unmark(p));
        }
    }

    private static void trash(Pick p) {
        Registry.get().jobs().trash(p.source, p.paths());
        unmark(p);
    }
}
