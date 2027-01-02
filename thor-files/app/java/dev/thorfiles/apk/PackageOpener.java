package dev.thorfiles.apk;

import dev.thorfiles.app.Opener;
import dev.thorfiles.app.Opening;
import dev.thorfiles.app.Screen;
import dev.thorfiles.archive.Formats;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.ui.Icon;
import dev.thorfiles.ui.Icons;

import java.nio.charset.StandardCharsets;

/** Shows an app package before anything is done with it. */
final class PackageOpener implements Opener {
    @Override
    public String id() {
        return "apk.package";
    }

    @Override
    public String name() {
        return "App";
    }

    @Override
    public Icon icon() {
        return Icons.APP;
    }

    @Override
    public int fits(FileItem file, byte[] head) {
        if (head == null) return Formats.isPackage(file.name) ? 90 : 0;
        boolean zip = head.length > 4 && head[0] == 'P' && head[1] == 'K' && head[2] == 3 && head[3] == 4;
        if (!zip) return 0;
        return new String(head, StandardCharsets.ISO_8859_1).contains(Apk.MANIFEST) ? 80 : 5;
    }

    @Override
    public Screen open(Opening what) {
        if (what.file.source == AppsSource.ALL) return new InstalledPage(what.file);
        return new PackagePage(what.file, what.around.size() > 1 ? what.around : null, what.state);
    }
}
