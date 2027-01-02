package dev.thorfiles.apk;

import android.content.pm.PackageManager;
import android.graphics.Bitmap;

import dev.thorfiles.app.ThumbMaker;
import dev.thorfiles.archive.Formats;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.fs.Stop;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Apps show their icon in the panes, installed or not. */
final class AppThumbs implements ThumbMaker {
    @Override
    public boolean fits(FileItem file) {
        return Formats.isPackage(file.name);
    }

    @Override
    public Bitmap make(FileSource source, FileItem file, int size, Stop stop) throws IOException {
        if (source == AppsSource.ALL) {
            AppFile a = AppsSource.ALL.need(file.path, stop);
            try {
                return Phone.icon(Phone.apps().getApplicationInfo(a.id, 0), size);
            } catch (PackageManager.NameNotFoundException e) {
                return null;
            }
        }
        Device d = Phone.device();
        try (Bundle b = Bundle.open(new Spot(source, file.path), Collections.emptyList(), d, stop)) {
            List<ApkFile> files = new ArrayList<>();
            try {
                files.add(b.base().open(stop));
                for (Fit.Line l : new Fit(b, d).lines) if (l.on && l.of.isEmpty() && l.kind == Fit.Kind.DENSITY) files.add(l.part.open(stop));
                return Drawing.icon(new Looks(files, d.want()), b.base().apk.icon, size);
            } finally {
                for (ApkFile f : files) f.close();
            }
        } catch (SourceException e) {
            if (e.kind == SourceException.Kind.DAMAGED || e.kind == SourceException.Kind.UNSUPPORTED) return null;
            throw e;
        }
    }
}
