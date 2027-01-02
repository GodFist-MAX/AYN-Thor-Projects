package dev.thorfiles.view;

import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Matrix;
import android.media.ExifInterface;
import android.media.MediaMetadataRetriever;

import dev.thorfiles.app.Registry;
import dev.thorfiles.app.ThumbMaker;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.fs.StopSwitch;
import dev.thorfiles.fs.StoppedException;
import dev.thorfiles.ui.Work;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;
import java.util.Arrays;
import java.util.function.Predicate;

/** The small pictures of files: of pictures, films, songs, PDF files, books and office documents. */
final class Previews {
    /** A camera writes a small picture into the beginning of each large one. */
    private static final int HEAD = 1 << 17, MOST_PICTURE = 40 << 20;
    private static final String[] OFFICE = {"docProps/thumbnail.jpeg", "docProps/thumbnail.jpg", "docProps/thumbnail.png", "Thumbnails/thumbnail.png"};
    private static final int DARK = 24;
    /** How long the first page of a PDF file may take, in milliseconds. The other small pictures wait for it. */
    private static final int MOST_TIME = 3000;

    private interface Make {
        Bitmap from(Spot file, FileItem item, int size, Stop stop) throws IOException;
    }

    private Previews() {
    }

    static void register(Registry r) {
        add(r, f -> is(f, FileKind.IMAGE) || is(f, FileKind.DRAWING), Previews::picture);
        add(r, f -> is(f, FileKind.VIDEO), Previews::film);
        add(r, f -> is(f, FileKind.AUDIO), Previews::song);
        add(r, f -> is(f, FileKind.PDF), Previews::pdf);
        add(r, f -> FilePath.ending(f.name).matches("epub|docx|docm|pptx|ppsx|xlsx|xlsm|odt|odp|ods|cbz"), Previews::packed);
    }

    private static boolean is(FileItem f, FileKind k) {
        return FileKind.of(f.name) == k;
    }

    private static void add(Registry r, Predicate<FileItem> fits, Make make) {
        r.thumbs(new ThumbMaker() {
            @Override
            public boolean fits(FileItem file) {
                return fits.test(file);
            }

            @Override
            public Bitmap make(FileSource source, FileItem file, int size, Stop stop) throws IOException {
                return make.from(new Spot(source, file.path), file, size, stop);
            }
        });
    }

    private static Bitmap picture(Spot file, FileItem item, int size, Stop stop) throws IOException {
        Bitmap b = item.size > HEAD && FilePath.ending(item.name).matches("jpe?g") ? camera(file, size, stop) : null;
        return b != null ? b : Photo.small(file, item, size, stop);
    }

    /** The small picture that the camera made, if there is one and it is large enough. */
    private static Bitmap camera(Spot file, int size, Stop stop) throws IOException {
        byte[] head = new byte[HEAD];
        try (SeekableByteChannel in = file.source.open(file.path, stop)) {
            ByteBuffer to = ByteBuffer.wrap(head);
            while (to.hasRemaining() && in.read(to) >= 0) stop.check();
        }
        ExifInterface exif = new ExifInterface(new ByteArrayInputStream(head));
        Bitmap b = exif.hasThumbnail() ? Photo.small(exif.getThumbnailBytes(), size) : null;
        if (b == null || Math.max(b.getWidth(), b.getHeight()) < size) return null;
        double w = exif.getAttributeInt(ExifInterface.TAG_PIXEL_X_DIMENSION, 0), h = exif.getAttributeInt(ExifInterface.TAG_PIXEL_Y_DIMENSION, 0);
        // Some cameras fill it up with black bars.
        if (w <= 0 || h <= 0 || Math.abs(w / h - b.getWidth() / (double) b.getHeight()) > 0.03) return null;
        int lie = exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, 1);
        if (lie < 2 || lie > 8) return b;
        Matrix m = new Matrix();
        m.setValues(Upright.matrix(lie, b.getWidth(), b.getHeight()));
        return Bitmap.createBitmap(b, 0, 0, b.getWidth(), b.getHeight(), m, true);
    }

    private static Bitmap film(Spot file, FileItem item, int size, Stop stop) throws IOException {
        try (Feed feed = new Feed(file, 1 << 18); MediaMetadataRetriever r = new MediaMetadataRetriever()) {
            stop.onStop(feed::close);
            r.setDataSource(new FeedSource(feed));
            Bitmap b = Photo.small(r.getEmbeddedPicture(), size);
            if (b != null) return b;
            String t = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
            long length = t == null ? 0 : Long.parseLong(t) * 1000;
            b = r.getScaledFrameAtTime(length / 10, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, size, size);
            stop.check();
            if (b != null && !dark(b)) return b;
            Bitmap later = r.getScaledFrameAtTime(length / 3, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, size, size);
            return later != null ? later : b;
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** Whether there is almost nothing to see on it. */
    private static boolean dark(Bitmap b) {
        for (int y = 1; y < 8; y++) {
            for (int x = 1; x < 8; x++) {
                int c = b.getPixel(x * b.getWidth() / 8, y * b.getHeight() / 8);
                if (Math.max(Color.red(c), Math.max(Color.green(c), Color.blue(c))) > DARK) return false;
            }
        }
        return true;
    }

    private static Bitmap song(Spot file, FileItem item, int size, Stop stop) throws IOException {
        try (Feed feed = new Feed(file, 1 << 18); MediaMetadataRetriever r = new MediaMetadataRetriever()) {
            stop.onStop(feed::close);
            r.setDataSource(new FeedSource(feed));
            return Photo.small(r.getEmbeddedPicture(), size);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static Bitmap pdf(Spot file, FileItem item, int size, Stop stop) throws IOException {
        StopSwitch over = new StopSwitch();
        Runnable end = over::stop;
        stop.onStop(end);
        Work.later(MOST_TIME, end);
        try (Pdf p = new Pdf(file, item.size, null, over)) {
            over.onStop(p::close);
            if (p.count() == 0) return null;
            float[] s = p.sizes(0, 1);
            if (s[0] <= 0 || s[1] <= 0) return null;
            float by = size / Math.max(s[0], s[1]);
            int w = Math.max(1, Math.round(s[0] * by)), h = Math.max(1, Math.round(s[1] * by));
            return p.draw(0, w, h, 0, 0, w, h);
        } catch (StoppedException e) {
            stop.check();
            return null;
        } finally {
            Work.never(end);
            stop.forget(end);
        }
    }

    /** What lies in a zip: the cover of a book, the first page of a comic, or the picture that an office program left there. */
    private static Bitmap packed(Spot file, FileItem item, int size, Stop stop) throws IOException {
        try (Zip zip = new Zip(file.source.open(file.path, stop), stop)) {
            Zip.Entry e = null;
            switch (FilePath.ending(item.name)) {
                case "epub":
                    e = Epub.cover(zip, stop);
                    break;
                case "cbz":
                    String[] names = zip.entries().stream().map(x -> x.name).filter(n -> FileKind.of(FilePath.name("/" + n)) == FileKind.IMAGE && !n.startsWith("__MACOSX/")).sorted().toArray(String[]::new);
                    e = names.length == 0 ? null : zip.get(names[0]);
                    break;
                default:
                    for (String n : Arrays.asList(OFFICE)) if (e == null) e = zip.get(n);
            }
            return e == null || e.size > MOST_PICTURE ? null : Photo.small(zip.bytes(e, MOST_PICTURE, stop), size);
        }
    }
}
