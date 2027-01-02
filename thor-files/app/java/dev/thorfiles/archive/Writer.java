package dev.thorfiles.archive;

import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.StoppedException;

import java.io.Closeable;
import java.io.IOException;
import java.util.Arrays;
import java.util.Locale;
import java.util.regex.Pattern;
import java.util.zip.CRC32;

/**
 * Writes one kind of archive, file by file in the order in which they come. What goes wrong with a file is kept apart
 * from what goes wrong with the archive: without a file the work goes on.
 */
abstract class Writer {
    /** Files up to this size are read whole before anything of them is written. */
    static final int SMALL = 1 << 20;
    /** Files of these kinds are packed already. */
    private static final Pattern PACKED = Pattern.compile(".*\\.(jpe?g|png|webp|gif|heic|avif|jxl|mp4|m4v|m4a|mov|mkv|webm|avi|mp3|ogg|opus|flac"
            + "|aac|wma|wmv|3gp|zip|7z|rar|gz|tgz|xz|txz|bz2|tbz2?|zst|lz4|cab|jar|apk|apks|xapk|apkm|aab|obb|cbz|cbr|cb7|epub|docx|xlsx|pptx"
            + "|odt|ods|odp|cso|chd|rvz|wbfs|nsz|xci?z|woff2?)");

    /** A file that was read whole: its bytes, or why there are none. It has neither if it became too large for that. */
    static final class Small {
        byte[] bytes;
        IOException failed;
        long crc;
        boolean packs;
    }

    /** A file that is read piece by piece. */
    final class Large implements Closeable {
        private Input in;
        /** The size that it had at the start, or -1. */
        long size = -1;
        /** What went wrong. Nothing comes after that. */
        IOException failed;

        Large(Packer.Item i) throws StoppedException {
            try {
                in = new Input(w.from, i.path, w.access, w.stop);
                size = in.size;
            } catch (StoppedException e) {
                throw e;
            } catch (IOException e) {
                failed = e;
            }
        }

        /** Returns less than asked for only at the end of the file, or where it broke off. */
        int read(byte[] b, int off, int len) throws StoppedException {
            if (failed != null) return 0;
            try {
                return in.read(b, off, len);
            } catch (StoppedException e) {
                throw e;
            } catch (IOException e) {
                failed = e;
                return in.last();
            }
        }

        @Override
        public void close() {
            if (in != null) in.shut();
        }
    }

    final Packer.Work w;

    Writer(Packer.Work w) {
        this.w = w;
    }

    abstract void folder(Packer.Item i) throws IOException;

    /** A file that is in memory already. */
    abstract void small(Packer.Item i, Small s) throws IOException;

    abstract void large(Packer.Item i) throws IOException;

    /** Everything that is still missing. */
    abstract void finish() throws IOException;

    /** Small files are read several at once, and come back in their order. */
    void file(Packer.Item i) throws IOException {
        if (i.size < 0 || i.size > SMALL) {
            w.ahead.end();
            large(i);
        } else if (w.inOrder) {
            took(i, read(i));
        } else {
            w.ahead.add(i.size + 1024, () -> {
                Small s = read(i);
                return () -> took(i, s);
            });
        }
    }

    private void took(Packer.Item i, Small s) throws IOException {
        if (s.failed != null) gone(i, s.failed, 0);
        else if (s.bytes == null) large(i);
        else small(i, s);
    }

    /** On any thread. */
    final Small read(Packer.Item i) throws StoppedException {
        Small s = new Small();
        try (Large in = new Large(i)) {
            if (in.failed == null && (in.size < 0 || in.size > SMALL)) return s;
            byte[] b = new byte[(int) Math.max(0, in.size)];
            int n = in.read(b, 0, b.length);
            s.failed = in.failed;
            s.bytes = n == b.length ? b : Arrays.copyOf(b, n);
        }
        CRC32 c = new CRC32();
        c.update(s.bytes);
        s.crc = c.getValue();
        s.packs = packs(s.bytes, 0, s.bytes.length);
        return s;
    }

    final boolean packs(byte[] b, int off, int len) {
        return w.options.level != Packer.Level.STORE && len > 0 && w.squeeze.packs(b, off, len);
    }

    /** A file that isn't in the archive. So many of its bytes were counted already. */
    final void gone(Packer.Item i, IOException why, long counted) throws IOException {
        if (!(why instanceof SourceException)) throw why;
        w.leave(i, (SourceException) why);
        done(i, counted);
    }

    /** One more file is dealt with. */
    final void done(Packer.Item i, long counted) {
        w.moved(Math.max(0, i.size - counted), 1);
    }

    static boolean packed(String name) {
        return PACKED.matcher(name.toLowerCase(Locale.ROOT)).matches();
    }
}
