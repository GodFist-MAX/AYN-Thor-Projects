package dev.thorfiles.apk;

import android.content.pm.ApplicationInfo;

import dev.thorfiles.app.Action;
import dev.thorfiles.app.Deck;
import dev.thorfiles.app.Dress;
import dev.thorfiles.app.Pick;
import dev.thorfiles.app.Place;
import dev.thorfiles.app.PlaceGroup;
import dev.thorfiles.app.Prefs;
import dev.thorfiles.app.Registry;
import dev.thorfiles.fs.Can;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.ui.Say;
import dev.thorfiles.ui.Texts;
import dev.thorfiles.ui.Work;

import java.util.Collections;
import java.util.List;

/** The installed apps in the panes: where they stand, how they look and what can be done with them. */
final class Apps {
    private static final String WHERE = "backup";

    private Apps() {
    }

    static void register(Registry r) {
        r.sources(AppsSource.ID, id -> AppsSource.ALL);
        r.places(new PlaceGroup("apps", "Apps") {
            @Override
            public List<Place> places() {
                return Collections.singletonList(new Place("apk.installed", "Installed apps", Icons.APP).at(AppsSource.ID, "/"));
            }
        });
        r.dress(AppsSource.ID, new Dress() {
            @Override
            public String note(FileItem i) {
                AppFile a = AppsSource.ALL.quick(i.path);
                return a == null ? null : a.id;
            }
        });
        r.action(Action.onItems("apk.start", "Open the app", Icons.OPEN_WITH).group(Action.Group.OPEN).when(p -> one(p) != null && Phone.start(one(p).id) != null)
                .run(p -> Deck.start(Phone.start(one(p).id), null)));
        r.action(Action.onItems("apk.backup", "Back up…", Icons.PACK).group(Action.Group.TRANSFER).brief("Back up").when(Apps::areApps)
                .label(p -> p.items.size() == 1 ? "Back up…" : "Back up " + Texts.count(p.items.size(), "app", "apps") + "…").run(p -> backUp(p.paths())));
        r.action(Action.onItems("apk.settings", "Android's settings for the app", Icons.SETTINGS).group(Action.Group.MORE).when(p -> one(p) != null)
                .run(p -> Deck.start(Phone.page(one(p).id), null)));
        r.action(Action.onItems("apk.uninstall", "Uninstall…", Icons.TRASH).group(Action.Group.DELETE).danger().brief("Uninstall").when(p -> areApps(p) && canGo(p))
                .label(p -> p.items.size() == 1 ? "Uninstall…" : "Uninstall " + Texts.count(p.items.size(), "app", "apps") + "…").run(p -> Removing.start(AppsSource.ALL.apps(p.items))));
    }

    private static boolean areApps(Pick p) {
        return p.source == AppsSource.ALL && AppsSource.ALL.apps(p.items).size() == p.items.size();
    }

    private static AppFile one(Pick p) {
        return areApps(p) && p.one() != null ? AppsSource.ALL.quick(p.one().path) : null;
    }

    private static boolean canGo(Pick p) {
        for (AppFile a : AppsSource.ALL.apps(p.items)) if (a.system && !a.updated) return false;
        return true;
    }

    /** Whether Android lets the user take it off the device, or at least its updates. */
    static boolean canGo(ApplicationInfo a) {
        return !Phone.isSystem(a) || Phone.isUpdated(a);
    }

    /** Copies apps to a folder that the user chooses. */
    static void backUp(List<String> paths) {
        Prefs p = Prefs.of("apk");
        Work.run(stop -> {
            try {
                Spot last = Spot.parse(p.text(WHERE, ""));
                return last.source.stat(last.path, stop) == null ? null : last;
            } catch (SourceException e) {
                return null;
            }
        }, last -> Deck.chooseFolder(paths.size() == 1 ? "Back up to" : "Back up " + Texts.count(paths.size(), "app", "apps") + " to", last, to -> {
            if (!to.source.can().contains(Can.PRIVATE)) p.put(WHERE, to.save());
            Registry.get().jobs().copy(AppsSource.ALL, paths, to.source, to.path);
        }), Say::failed);
    }
}
