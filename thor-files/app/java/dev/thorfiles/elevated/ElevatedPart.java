package dev.thorfiles.elevated;

import android.os.Environment;

import dev.thorfiles.app.Deck;
import dev.thorfiles.app.Helper;
import dev.thorfiles.app.Life;
import dev.thorfiles.app.Part;
import dev.thorfiles.app.Place;
import dev.thorfiles.app.PlaceGroup;
import dev.thorfiles.app.Registry;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.Note;
import dev.thorfiles.ui.Icon;
import dev.thorfiles.ui.Icons;

import java.util.ArrayList;
import java.util.List;

/** The folders that Android keeps closed, through Shizuku or root. Both are off until the user turns them on. */
public final class ElevatedPart implements Part {
    @Override
    public void register(Registry r) {
        Permit permit = new Permit();
        RootLink root = new RootLink(permit);
        ShizukuLink shizuku = new ShizukuLink(permit);
        Link[] links = {root, shizuku};
        String shared = Environment.getExternalStorageDirectory().getPath();
        Folder data = new Folder(shared + "/Android/data", "Android/data", "What apps and games store", Icons.APP);
        Folder obb = new Folder(shared + "/Android/obb", "Android/obb", "Big files of games", Icons.GAME);
        for (Link l : links) {
            r.sources(l.id, id -> l.source);
            r.solver(l.id, l::solve);
            if (l.on()) l.begin();
        }
        r.places(new Folders(shizuku, data, obb));
        r.places(new Folders(root, new Folder("/", "Whole device", "Android's own files as well", Icons.ROOT), data, obb));
        r.life(permit);
        r.life(new Life() {
            /** The user may come back from Shizuku's own app. */
            @Override
            public void front() {
                for (Link l : links) if (l.on()) l.changed();
            }
        });
        r.helper(new Reach(links));
        r.settings(new ElevatedPage(shizuku, root));
    }

    /** The path under which apps see what one of these two sources has at a path. Null for other sources, and if apps can't see it. */
    public static String shown(FileSource s, String path) {
        return s instanceof ElevatedSource ? Free.shown(path) : null;
    }

    private static final class Folder {
        final String path, name, note;
        final Icon icon;

        Folder(String path, String name, String note, Icon icon) {
            this.path = path;
            this.name = name;
            this.note = note;
            this.icon = icon;
        }
    }

    /** The places of one link, for as long as it is turned on. */
    private static final class Folders extends PlaceGroup {
        private final Link link;
        private final Folder[] folders;

        Folders(Link link, Folder... folders) {
            super(link.id, link.name);
            this.link = link;
            this.folders = folders;
            link.onChange(this::changed);
        }

        @Override
        public List<Place> places() {
            List<Place> all = new ArrayList<>();
            Link.State s = link.state();
            if (s == Link.State.OFF) return all;
            // Opening a folder is also how the app gets allowed in, so that one isn't in the way.
            boolean open = s == Link.State.READY || s == Link.State.FORBIDDEN;
            for (Folder f : folders) {
                Place p = new Place(link.id + " " + f.name, f.name, f.icon);
                all.add(open ? p.note(f.note).at(link.id, f.path) : p.warning(link.says(s)).run(() -> Deck.settings(ElevatedPage.ID)));
            }
            return all;
        }
    }

    private static final class Reach implements Helper {
        private final Link[] links;

        Reach(Link[] links) {
            this.links = links;
        }

        @Override
        public FileSource forPath(String path) {
            for (Link l : links) if (l.state() == Link.State.READY && l.reaches(path)) return l.source;
            return null;
        }

        @Override
        public Note advice(String path) {
            Runnable settings = () -> Deck.settings(ElevatedPage.ID);
            for (Link l : links) {
                Link.State s = l.state();
                if (s != Link.State.OFF && s != Link.State.READY) return Note.warning(l.says(s)).button("Settings", settings);
            }
            return Note.of(Free.shared(path) != null ? "Android keeps this folder closed for apps. Shizuku or root can open it."
                    : "Android keeps this folder closed for apps. Root can open it.").button("How", settings);
        }
    }
}
