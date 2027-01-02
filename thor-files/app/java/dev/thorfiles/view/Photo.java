package dev.thorfiles.view;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.BitmapRegionDecoder;
import android.graphics.ImageDecoder;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.AnimatedImageDrawable;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.media.ExifInterface;

import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.Kind;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.ui.Say;
import dev.thorfiles.ui.Texts;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.util.List;
import java.util.Map;

/**
 * A picture from a file. At first it is only as large as the display needs it. {@link #piece} reads a part of it in its
 * full size. Its size is checked before anything of it is decoded.
 */
final class Photo {
    /** So many pixels can be read by a decoder that makes them smaller while it reads, and by one that can't. */
    private static final long MOST = 400_000_000, MOST_AT_ONCE = 130_000_000;
    /** Android refuses to draw more than 100 MB at once, and no side may be longer than this. */
    private static final int LARGE = 24_000_000, SIDE = 8192;
    private static final String JPEG = "image/jpeg", PNG = "image/png", WEBP = "image/webp";
    private static final Map<String, String> TYPES = Map.ofEntries(Map.entry(JPEG, "JPEG"), Map.entry(PNG, "PNG"), Map.entry(WEBP, "WebP"), Map.entry("image/gif", "GIF"),
            Map.entry("image/heif", "HEIF"), Map.entry("image/heic", "HEIF"), Map.entry("image/avif", "AVIF"), Map.entry("image/bmp", "BMP"), Map.entry("image/x-ico", "Icon"),
            Map.entry("image/x-adobe-dng", "Camera RAW"), Map.entry("image/vnd.wap.wbmp", "WBMP"), Map.entry("image/svg+xml", "SVG"));

    /** A part of the picture as it is stored, in full size or a little smaller. */
    static final class Piece {
        final Bitmap bitmap;
        /** Where it belongs in the stored picture, which has this size and lies like this. */
        final RectF in;
        final int width, height, lie;

        private Piece(Bitmap bitmap, RectF in, int width, int height, int lie) {
            this.bitmap = bitmap;
            this.in = in;
            this.width = width;
            this.height = height;
            this.lie = lie;
        }
    }

    final FileItem file;
    /** In its own pixels, as it is to be seen. */
    int width, height;
    String type = "";
    /** One of these two, or a problem. */
    Bitmap bitmap;
    AnimatedImageDrawable film;
    String problem;
    /** The problem is that it needs a password. */
    boolean locked;
    /** Something of it is missing. */
    boolean broken;
    /** How often the user turned it to the right. It is only turned for the eyes, the file stays as it is. */
    int turn;
    private Handle handle;
    private BitmapRegionDecoder regions;
    private int lie = 1;
    private Bitmap whole;
    private Svg svg;

    private Photo(FileItem file) {
        this.file = file;
    }

    /** Whether the name of a file is that of a picture. */
    static boolean is(FileItem f) {
        FileKind k = FileKind.of(f.name);
        return Kind.of(f) == Kind.IMAGE || k == FileKind.IMAGE || k == FileKind.DRAWING;
    }

    /** For a file that can't be shown. */
    static Photo failed(FileItem file, Throwable why) {
        Photo p = new Photo(file);
        p.problem = Say.why(why);
        p.locked = SourceException.kind(why) == SourceException.Kind.LOCKED;
        return p;
    }

    /** So small that it fits into a box of this size. Blocks. */
    static Photo read(Spot held, FileItem file, int w, int h, Stop stop) throws IOException {
        Photo p = new Photo(file);
        p.handle = Handle.of(held, stop);
        if (p.isDrawing()) {
            p.svg = p.drawing(stop);
            p.type = "image/svg+xml";
            p.width = p.svg.width;
            p.height = p.svg.height;
            float s = Math.min(w / (float) p.width, h / (float) p.height);
            p.bitmap = p.svg.draw(new RectF(0, 0, p.width, p.height), s, stop);
            return p;
        }
        Drawable d = p.decode(w, h, Long.MAX_VALUE, ImageDecoder.ALLOCATOR_DEFAULT, true);
        if (d instanceof AnimatedImageDrawable) p.film = (AnimatedImageDrawable) d;
        else p.bitmap = ((BitmapDrawable) d).getBitmap();
        return p;
    }

    /** For the lists: a still picture, about this large. Null if there is none. Blocks. */
    static Bitmap small(Spot held, FileItem file, int size, Stop stop) throws IOException {
        Photo p = new Photo(file);
        p.handle = Handle.of(held, stop);
        if (p.isDrawing()) {
            Svg v = p.drawing(stop);
            return v.draw(new RectF(0, 0, v.width, v.height), size / (float) Math.max(v.width, v.height), stop);
        }
        return ((BitmapDrawable) p.decode(size, size, Long.MAX_VALUE, ImageDecoder.ALLOCATOR_SOFTWARE, false)).getBitmap();
    }

    /** A still picture from bytes that were in another file, such as a cover. Null if it can't be read. */
    static Bitmap small(byte[] bytes, int size) {
        if (bytes == null || bytes.length == 0) return null;
        try {
            return new Photo(null).inside(bytes, size, ImageDecoder.ALLOCATOR_SOFTWARE);
        } catch (IOException | RuntimeException | OutOfMemoryError e) {
            return null;
        }
    }

    interface Sized<T> {
        /** width, height: of the picture itself. */
        T of(Bitmap b, int width, int height);
    }

    /** The same for a picture that is drawn large, and with the size that it really has. */
    static <T> T small(byte[] bytes, int size, Sized<T> out) throws IOException {
        Photo p = new Photo(null);
        Bitmap b = p.inside(bytes, size, ImageDecoder.ALLOCATOR_DEFAULT);
        return out.of(b, p.width, p.height);
    }

    private Bitmap inside(byte[] bytes, int size, int where) throws IOException {
        return ((BitmapDrawable) decode(ImageDecoder.createSource(ByteBuffer.wrap(bytes)), size, size, Long.MAX_VALUE, where, false)).getBitmap();
    }

    private boolean isDrawing() throws IOException {
        try (InputStream in = handle.stream()) {
            return Svg.is(in);
        }
    }

    private Svg drawing(Stop stop) throws IOException {
        try (InputStream in = handle.stream()) {
            return Svg.read(in, stop);
        }
    }

    private Drawable decode(int w, int h, long most, int where, boolean moves) throws IOException {
        return decode(handle.picture(), w, h, most, where, moves);
    }

    private Drawable decode(ImageDecoder.Source from, int w, int h, long most, int where, boolean moves) throws IOException {
        ImageDecoder.OnHeaderDecodedListener fit = (decoder, info, source) -> {
            int iw = info.getSize().getWidth(), ih = info.getSize().getHeight();
            width = iw;
            height = ih;
            type = info.getMimeType();
            check();
            double s = Math.min(1, Math.min(w / (double) iw, h / (double) ih));
            s = Math.min(s, Math.sqrt(most / ((double) iw * ih)));
            decoder.setTargetSize(Math.max(1, (int) Math.round(iw * s)), Math.max(1, (int) Math.round(ih * s)));
            decoder.setAllocator(where);
            decoder.setOnPartialImageListener(e -> broken = true);
        };
        try {
            return moves ? ImageDecoder.decodeDrawable(from, fit) : new BitmapDrawable(null, ImageDecoder.decodeBitmap(from, fit));
        } catch (UncheckedIOException e) {
            throw e.getCause();
        } catch (IOException | RuntimeException e) {
            throw new SourceException(SourceException.Kind.DAMAGED, width == 0 ? "Android can't read this kind of picture, or the file is damaged." : "Android can't read this picture. It may be damaged.", e);
        }
    }

    private void check() {
        long n = (long) width * height;
        // A JPEG gets smaller while it is read. Others may need room for all of it.
        if (n > (type.equals(JPEG) ? MOST : MOST_AT_ONCE)) {
            throw new UncheckedIOException(new SourceException(SourceException.Kind.TOO_BIG, "This picture has " + Texts.number(n / 1_000_000) + " million pixels. That is too much for this app."));
        }
    }

    /** Whether the corners or other parts of it may be empty. */
    boolean clear() {
        return film != null ? film.getOpacity() != PixelFormat.OPAQUE : bitmap != null && bitmap.hasAlpha();
    }

    boolean drawn() {
        return svg != null;
    }

    String kind() {
        String s = TYPES.get(type);
        return s != null ? s : type.startsWith("image/x-") ? "Camera RAW" : type.replace("image/", "");
    }

    /** What the camera wrote into it. Blocks. */
    List<PhotoFacts.Fact> facts() throws IOException {
        if (svg != null) return List.of();
        ExifInterface exif = handle.exif();
        float[] place = new float[2];
        return PhotoFacts.of(exif::getAttribute, exif.getLatLong(place) ? place : null);
    }

    /**
     * The part of the picture that shows, for a display with so many pixels for each of its own. area: left, top, right
     * and bottom of it as it is to be seen. Blocks, and may take some memory: there should only be one at a time.
     */
    synchronized Piece piece(float[] area, float scale, Stop stop) throws IOException {
        if (svg != null) {
            RectF r = new RectF(area[0], area[1], area[2], area[3]);
            return new Piece(svg.draw(r, scale, stop), r, width, height, 1);
        }
        stop.check();
        if (!type.equals(JPEG) && !type.equals(PNG) && !type.equals(WEBP)) return whole();
        if (regions == null) {
            try (InputStream in = handle.stream()) {
                regions = BitmapRegionDecoder.newInstance(in);
            }
            lie = handle.exif().getAttributeInt(ExifInterface.TAG_ORIENTATION, 1);
            if (lie < 1 || lie > 8) lie = 1;
            stop.check();
        }
        int w = regions.getWidth(), h = regions.getHeight();
        if ((Upright.swaps(lie) ? h : w) != width || (Upright.swaps(lie) ? w : h) != height) return whole();
        float[] s = Upright.stored(lie, w, h, area);
        Rect r = new Rect(Math.max(0, (int) s[0]), Math.max(0, (int) s[1]), Math.min(w, (int) Math.ceil(s[2])), Math.min(h, (int) Math.ceil(s[3])));
        if (r.isEmpty()) return null;
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inSampleSize = sample(scale);
        while ((long) r.width() * r.height() / o.inSampleSize / o.inSampleSize > LARGE) o.inSampleSize *= 2;
        o.inPreferredConfig = Bitmap.Config.HARDWARE;
        Bitmap b = regions.decodeRegion(r, o);
        if (b == null) throw new SourceException(SourceException.Kind.DAMAGED, "The file is damaged.");
        return new Piece(b, new RectF(r), w, h, lie);
    }

    /** Only every so many pixels of it are needed on a display with so many pixels for each of its own. */
    static int sample(float scale) {
        int s = 1;
        while (s * 2 * scale <= 1) s *= 2;
        return s;
    }

    /** For the kinds that Android can't read a part of. */
    private Piece whole() throws IOException {
        if (whole == null) whole = ((BitmapDrawable) decode(SIDE, SIDE, LARGE, ImageDecoder.ALLOCATOR_DEFAULT, false)).getBitmap();
        return new Piece(whole, new RectF(0, 0, width, height), width, height, 1);
    }

    /** Frees what only the picture in use needs. */
    void away() {
        whole = null;
        if (film != null) film.stop();
    }

    /** Nobody shows it any more. */
    void close() {
        away();
        // A piece may be on its way, and the decoder must not go away under it. The garbage collector frees it then.
        bitmap = null;
    }
}
