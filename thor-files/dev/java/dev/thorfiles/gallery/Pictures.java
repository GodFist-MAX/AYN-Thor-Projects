package dev.thorfiles.gallery;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import dev.thorfiles.app.ThumbMaker;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.Kind;
import dev.thorfiles.fs.Stop;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.channels.Channels;

/** Small pictures of photos, as simple as it gets. */
final class Pictures implements ThumbMaker {
    @Override
    public boolean fits(FileItem file) {
        return Kind.of(file) == Kind.IMAGE;
    }

    @Override
    public Bitmap make(FileSource source, FileItem file, int size, Stop stop) throws IOException {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        read(source, file, o, stop);
        o.inSampleSize = Math.max(1, Math.min(o.outWidth, o.outHeight) / size);
        o.inJustDecodeBounds = false;
        return read(source, file, o, stop);
    }

    private static Bitmap read(FileSource source, FileItem file, BitmapFactory.Options o, Stop stop) throws IOException {
        try (InputStream in = new BufferedInputStream(Channels.newInputStream(source.open(file.path, stop)))) {
            return BitmapFactory.decodeStream(in, null, o);
        }
    }
}
