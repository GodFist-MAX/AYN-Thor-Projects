package dev.thorfiles.apk;

import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.content.pm.VersionedPackage;

import dev.thorfiles.archive.PageBox;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.ui.Ask;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.ui.Say;
import dev.thorfiles.ui.Texts;
import dev.thorfiles.ui.Work;

import java.io.IOException;
import java.util.List;

/** Takes apps off the device. Android asks the user about each of them, and only Android does it. */
final class Removing {
    private Removing() {
    }

    private static Answer remove(String id, Stop stop) throws IOException {
        PackageInstaller all = Phone.apps().getPackageInstaller();
        return Answer.wait(answer -> all.uninstall(new VersionedPackage(id, PackageManager.VERSION_CODE_HIGHEST), answer), stop);
    }

    static void start(String id, String label) {
        Work.run(stop -> remove(id, stop), a -> {
            if (a.done()) {
                Say.it(Phone.installed(id) == null ? "“" + label + "” is uninstalled." : "The updates of “" + label + "” are uninstalled.");
            } else if (!a.refused()) {
                Ask q = new Ask("“" + PageBox.brief(label) + "” is still there").icon(Icons.WARNING).text(Said.why(a.status, a.words));
                if (a.words != null) q.mono(a.words);
                q.main("OK", null).show();
            }
        }, Say::failed);
    }

    static void start(List<AppFile> apps) {
        if (apps.size() == 1) {
            start(apps.get(0).id, apps.get(0).label);
            return;
        }
        new Ask("Uninstall " + Texts.count(apps.size(), "app", "apps") + "?").icon(Icons.TRASH).text("What is saved in them goes too. Android asks you about each one.").danger("Go on", () -> Work.run(stop -> {
            int gone = 0;
            for (AppFile a : apps) if (remove(a.id, stop).done()) gone++;
            return gone;
        }, n -> Say.it(Texts.count(n, "app is", "apps are") + " uninstalled."), Say::failed)).cancel("Cancel").show();
    }
}
