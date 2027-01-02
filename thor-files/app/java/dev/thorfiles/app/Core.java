package dev.thorfiles.app;

import android.os.Environment;

import dev.thorfiles.nav.Favorites;
import dev.thorfiles.nav.PaneActions;
import dev.thorfiles.nav.PanesPage;
import dev.thorfiles.nav.ToolsPage;
import dev.thorfiles.ui.Icon;
import dev.thorfiles.ui.Icons;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/** What the core itself adds to the app. */
final class Core {
    private Core() {
    }

    static void register(Registry r) {
        r.places(new Favorites());
        r.places(new Device());
        r.settings(new Style());
        r.settings(new PanesPage());
        r.settings(new ToolsPage());
        r.settings(new ButtonsPage());
        PaneActions.register(r);
    }

    /** What comes after everything that the parts have added. */
    static void last(Registry r) {
        r.settings(new AboutPage());
    }

    /** The built-in storage, cards and drives, and the best known folders. */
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
            List<Place> all = new ArrayList<>(Volumes.places());
            for (int i = 0; i < FOLDERS.length; i++) {
                if (new File(Environment.getExternalStorageDirectory(), FOLDERS[i]).isDirectory()) {
                    all.add(new Place(FOLDERS[i], NAMES[i], ICONS[i]).at(Volumes.INTERNAL, "/" + FOLDERS[i]));
                }
            }
            return all;
        }
    }
}
