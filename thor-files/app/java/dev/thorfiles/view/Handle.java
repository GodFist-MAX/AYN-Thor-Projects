package dev.thorfiles.view;

import android.graphics.ImageDecoder;
import android.media.ExifInterface;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;

import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.fs.Stop;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileDescriptor;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;

/**
 * A file for those parts of Android that only know real files. One that lies somewhere else is copied into memory first,
 * and never onto the disk. Any number of readers can use it at the same time.
 */
final class Handle {
    private static final long MOST = 256 << 20;

    private final File real;
    private final ByteBuffer copy;

    private Handle(File real, ByteBuffer copy) {
        this.real = real;
        this.copy = copy;
    }

    static Handle of(Spot held, Stop stop) throws IOException {
        File real = held.source.file(held.path);
        if (real != null) return new Handle(real, null);
        FileDescriptor memory;
        try {
            memory = Os.memfd_create("view", OsConstants.MFD_CLOEXEC);
        } catch (ErrnoException e) {
            throw new SourceException(SourceException.Kind.NO_SPACE, "There isn't enough memory for this file.", e);
        }
        Feed feed = new Feed(held);
        Runnable end = feed::close;
        stop.onStop(end);
        try (FileOutputStream out = new FileOutputStream(memory); FileInputStream in = new FileInputStream(memory)) {
            long n = feed.size();
            if (n > MOST) throw new SourceException(SourceException.Kind.TOO_BIG, "This file is too large to be opened from there. Copy it to this device first.");
            byte[] b = new byte[1 << 18];
            for (long at = 0; at < n; ) {
                stop.check();
                int r = feed.read(at, b, 0, b.length);
                if (r < 0) break;
                out.write(b, 0, r);
                at += r;
            }
            return new Handle(null, n == 0 ? ByteBuffer.allocate(0) : in.getChannel().map(FileChannel.MapMode.READ_ONLY, 0, n));
        } finally {
            stop.forget(end);
            feed.close();
            try {
                Os.close(memory);
            } catch (ErrnoException e) {
                // What is mapped stays there.
            }
        }
    }

    ImageDecoder.Source picture() {
        return real != null ? ImageDecoder.createSource(real) : ImageDecoder.createSource(copy.duplicate());
    }

    InputStream stream() throws IOException {
        return new BufferedInputStream(real != null ? new FileInputStream(real) : new Bytes(copy.duplicate()), 1 << 16);
    }

    ExifInterface exif() throws IOException {
        if (real != null) return new ExifInterface(real);
        try (InputStream in = stream()) {
            return new ExifInterface(in);
        }
    }

    private static final class Bytes extends InputStream {
        private final ByteBuffer from;

        Bytes(ByteBuffer from) {
            this.from = from;
        }

        @Override
        public int read() {
            return from.hasRemaining() ? from.get() & 0xFF : -1;
        }

        @Override
        public int read(byte[] b, int off, int len) {
            if (len == 0) return 0;
            int n = Math.min(len, from.remaining());
            if (n == 0) return -1;
            from.get(b, off, n);
            return n;
        }

        @Override
        public int available() {
            return from.remaining();
        }
    }
}
