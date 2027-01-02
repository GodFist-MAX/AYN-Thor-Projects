package dev.thorfiles.archive;

import dev.thorfiles.app.Form;
import dev.thorfiles.app.SettingsPage;
import dev.thorfiles.ui.Icon;
import dev.thorfiles.ui.Icons;

/** The settings of this part. */
final class ArchiveSettings implements SettingsPage {
    @Override
    public String id() {
        return "archive";
    }

    @Override
    public String name() {
        return "Archives";
    }

    @Override
    public String note() {
        return "How archives open and where they unpack";
    }

    @Override
    public Icon icon() {
        return Icons.ARCHIVE;
    }

    @Override
    public void build(Form f) {
        f.toggle(Inside.prefs(), Inside.TAP, true, "Open archives like folders", "A tap on a .zip, .7z or .tar.gz shows what is inside. Off: a page about the archive comes first.");
        f.toggle(Inside.prefs(), Unpacking.FOLDER, true, "Unpack into a folder of its own",
                "Named like the archive, unless all of it lies in one folder anyway.");
    }
}
