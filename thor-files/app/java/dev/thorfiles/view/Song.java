package dev.thorfiles.view;

import android.graphics.Bitmap;
import android.graphics.ImageDecoder;
import android.media.MediaDataSource;
import android.media.MediaMetadataRetriever;

import dev.thorfiles.fs.Can;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.fs.Stop;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/** A song and what its file says about it. */
final class Song {
    private static final int MOST_COVER = 40 << 20, COVER_SIDE = 1080;
    private static final Pattern COVER = Pattern.compile("(?i)(cover|folder|front|album|albumart.*|artwork)\\.(jpe?g|png|webp)");

    final Spot spot;
    /** Null until {@link #read}, or if the file doesn't say. */
    String title, artist, album;
    long length, size = -1;
    Bitmap cover;
    Subtitles lyrics;
    FileItem item;
    /** Everything is there, or only its name was asked for. */
    boolean read, named;

    Song(Spot spot) {
        this.spot = spot;
    }

    /** Nothing of it may show outside of the app. */
    boolean isPrivate() {
        return spot.source.can().contains(Can.PRIVATE);
    }

    /** Takes over what {@link #read} found. */
    void take(Song r) {
        if (r == this) return;
        name(r);
        size = r.size;
        cover = r.cover;
        lyrics = r.lyrics;
        item = r.item;
        read = true;
    }

    void name(Song r) {
        title = r.title;
        artist = r.artist;
        album = r.album;
        length = r.length;
    }

    /** Gives its picture back. */
    void small() {
        if (cover == null) return;
        cover = null;
        read = false;
    }

    String name() {
        return title != null ? title : FilePath.stem(spot.name());
    }

    /** What to show under its name; empty if nothing is known. */
    String from() {
        return artist == null ? album == null ? "" : album : album == null ? artist : artist + " · " + album;
    }

    /** Reads what the file says. Blocks, and gives a new song, because this one belongs to the main thread. */
    static Song read(Spot spot) {
        Song s = new Song(spot);
        s.read = true;
        Spot held = null;
        try {
            held = spot.hold();
            s.item = held.source.stat(held.path, Stop.NEVER);
            s.size = s.item == null ? 0 : s.item.size;
            byte[] picture = s.tags(held);
            List<FileItem> beside = new ArrayList<>();
            held.source.list(FilePath.parent(held.path), beside::add, Stop.NEVER);
            s.cover = decode(picture);
            String stem = FilePath.stem(held.name());
            for (FileItem i : beside) {
                if (i.folder) continue;
                if (s.cover == null && COVER.matcher(i.name).matches() && i.size <= MOST_COVER) s.cover = decode(bytes(held, i, MOST_COVER));
                if (FilePath.ending(i.name).equals("lrc") && FilePath.stem(i.name).equalsIgnoreCase(stem) && i.size <= Subtitles.MOST_BYTES) {
                    s.lyrics = Subtitles.parse(Documents.text(bytes(held, i, Subtitles.MOST_BYTES), Keep.GUESS), "lrc");
                }
            }
        } catch (IOException e) {
            // It plays without them, and if it doesn't play, the player says why.
        } finally {
            if (held != null) held.release();
        }
        return s;
    }

    /** Only what the file says about its name. Blocks. */
    static Song named(Spot spot) throws IOException {
        Song s = new Song(spot);
        Spot held = spot.hold();
        try {
            s.tags(held);
        } finally {
            held.release();
        }
        return s;
    }

    private static byte[] bytes(Spot held, FileItem f, int most) throws IOException {
        try (SeekableByteChannel in = held.source.open(f.path, Stop.NEVER)) {
            return Documents.all(in, most, Stop.NEVER);
        }
    }

    private byte[] tags(Spot held) {
        try (Feed feed = new Feed(held, 1 << 18); MediaMetadataRetriever r = new MediaMetadataRetriever()) {
            r.setDataSource(new MediaDataSource() {
                @Override
                public int readAt(long position, byte[] buffer, int offset, int n) throws IOException {
                    return n == 0 ? 0 : feed.read(position, buffer, offset, n);
                }

                @Override
                public long getSize() throws IOException {
                    return feed.size();
                }

                @Override
                public void close() {
                }
            });
            title = said(r, MediaMetadataRetriever.METADATA_KEY_TITLE);
            artist = said(r, MediaMetadataRetriever.METADATA_KEY_ARTIST);
            if (artist == null) artist = said(r, MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST);
            album = said(r, MediaMetadataRetriever.METADATA_KEY_ALBUM);
            String t = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
            length = t == null ? 0 : Long.parseLong(t);
            return r.getEmbeddedPicture();
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    private static String said(MediaMetadataRetriever r, int key) {
        String s = r.extractMetadata(key);
        s = s == null ? "" : s.replaceAll("\\p{Cntrl}", " ").trim();
        return s.isEmpty() || s.toLowerCase(Locale.ROOT).equals("<unknown>") ? null : s.length() > 300 ? s.substring(0, 300) : s;
    }

    private static Bitmap decode(byte[] b) {
        if (b == null || b.length == 0 || b.length > MOST_COVER) return null;
        try {
            return ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(b)), (d, info, source) -> {
                int w = info.getSize().getWidth(), h = info.getSize().getHeight();
                double s = Math.min(1, (double) COVER_SIDE / Math.max(w, h));
                d.setTargetSize(Math.max(1, (int) (w * s)), Math.max(1, (int) (h * s)));
                d.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
            });
        } catch (IOException | RuntimeException | OutOfMemoryError e) {
            return null;
        }
    }
}
