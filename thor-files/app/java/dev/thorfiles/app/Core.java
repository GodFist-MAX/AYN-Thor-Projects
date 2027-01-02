package dev.thorfiles.app;

import android.os.Environment;
import android.os.StatFs;

import dev.thorfiles.fs.DeviceSource;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.ui.Icon;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.ui.Texts;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/** What the core itself adds to the app. */
final class Core {
    private Core() {
    }

    static void register(Registry r) {
        r.places(new Device());
        r.settings(new Style());
        r.action(Action.onItems("core.open-as", "Open as…", Icons.OPEN_WITH).group(Action.Group.OPEN).brief("Open as").when(p -> p.one() != null && !p.one().folder)
                .run(p -> Deck.openAs(p.spot(p.one()), p.one(), files(p))));
        r.action(Action.onItems("core.new-tab", "Open in a new tab", Icons.PLUS).group(Action.Group.OPEN)
                .when(p -> p.pane != null && p.one() != null && p.one().folder).brief("New tab").run(p -> p.pane.newTab(p.spot(p.one()))));
        r.action(Action.onItems("core.share", "Share", Icons.SHARE).group(Action.Group.SHARE).when(p -> files(p).size() == p.items.size())
                .run(p -> Deck.share(p.source, p.items)));
    }

    private static List<FileItem> files(Pick p) {
        List<FileItem> all = new ArrayList<>();
        for (FileItem i : p.items) if (!i.folder) all.add(i);
        return all;
    }

    /** The built-in storage, its best known folders, and the SD card. */
    private static final class Device extends PlaceGroup {
        private static final String[] FOLDERS = {Environment.DIRECTORY_DOWNLOADS, Environment.DIRECTORY_DCIM, Environment.DIRECTORY_PICTURES,
                Environment.DIRECTORY_MOVIES, Environment.DIRECTORY_MUSIC, Environment.DIRECTORY_DOCUMENTS};
        private static final String[] NAMES = {"Downloads", "Camera", "Pictures", "Videos", "Music", "Documents"};
        private static final Icon[] ICONS = {Icons.DOWNLOADS, Icons.CAMERA, Icons.IMAGE, Icons.VIDEO, Icons.AUDIO, Icons.TEXT};

        Device() {
            super("device", "This device");
            Volumes.onChange(this::changed);
        }

        @Override
        public List<Place> places() {
            List<Place> all = new ArrayList<>();
            for (DeviceSource s : Volumes.all()) {
                File root = s.file("/");
                Place p = new Place(s.id(), s.name(), s.id().equals(Volumes.INTERNAL) ? Icons.STORAGE : Icons.CARD).at(s.id(), "/");
                try {
                    StatFs f = new StatFs(root.getPath());
                    p.note(Texts.size(f.getAvailableBytes()) + " free of " + Texts.size(f.getTotalBytes())).used(1 - f.getAvailableBytes() / (double) f.getTotalBytes());
                } catch (IllegalArgumentException e) {
                    p.warning("Not there");
                }
                all.add(p);
            }
            for (int i = 0; i < FOLDERS.length; i++) {
                if (new File(Environment.getExternalStorageDirectory(), FOLDERS[i]).isDirectory()) {
                    all.add(new Place(FOLDERS[i], NAMES[i], ICONS[i]).at(Volumes.INTERNAL, "/" + FOLDERS[i]));
                }
            }
            return all;
        }
    }
}
