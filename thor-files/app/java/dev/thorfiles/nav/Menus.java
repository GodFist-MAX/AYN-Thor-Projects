package dev.thorfiles.nav;

import dev.thorfiles.app.Action;
import dev.thorfiles.app.Deck;
import dev.thorfiles.app.FolderFile;
import dev.thorfiles.app.Pick;
import dev.thorfiles.app.Registry;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.Kind;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.ui.Look;
import dev.thorfiles.ui.Menu;
import dev.thorfiles.ui.Texts;

import java.util.Collections;

/** The menu of what is marked or has the focus, or of the folder itself. */
final class Menus {
    private Menus() {
    }

    static Menu of(Pick p) {
        FileItem one = p.one();
        Menu m;
        if (one != null) {
            Kind kind = Kind.of(one);
            m = new Menu(one.name).icon(Icons.of(kind), Look.now().kind(kind));
            String size = one.folder ? "" : Texts.size(one.size), when = Texts.when(one.modified);
            m.note(size.isEmpty() || when.isEmpty() ? size + when : size + ", " + when);
        } else if (!p.items.isEmpty()) {
            long size = 0;
            for (FileItem i : p.items) size += Math.max(0, i.size);
            m = new Menu(Texts.count(p.items.size(), "item", "items")).icon(Icons.CHECK_ALL, 0);
            if (size > 0) m.note(Texts.size(size));
        } else {
            m = new Menu(p.spot().name()).icon(Icons.FOLDER, 0);
        }
        FolderFile inside = one == null ? null : Registry.get().folderFile(p.source, one);
        Action.Group last = null;
        if (inside != null) {
            last = Action.Group.OPEN;
            m.add(inside.icon(), inside.name(), () -> Deck.lookInside(inside, p.spot(one)));
        }
        for (Action.Group g : Action.Group.values()) {
            for (Action a : Registry.get().actions()) {
                if (a.group() != g || !a.fits(p)) continue;
                if (last != null && last != g) m.line();
                last = g;
                if (a.isDanger()) m.danger(a.icon, a.label(p), a.button(), () -> a.start(p));
                else m.add(a.icon, a.label(p), a.button(), () -> a.start(p));
            }
        }
        if (p.pane != null && !p.items.isEmpty()) {
            m.line();
            m.sub(Icons.FOLDER_LINES, "This folder", of(new Pick(p.pane, p.source, p.folder, Collections.emptyList(), p.other)));
        }
        return m;
    }
}
