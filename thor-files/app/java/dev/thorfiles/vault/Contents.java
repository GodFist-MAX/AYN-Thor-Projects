package dev.thorfiles.vault;

import com.google.crypto.tink.subtle.AesGcmHkdfStreaming;

import dev.thorfiles.fs.SourceException;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.channels.ClosedChannelException;
import java.nio.channels.NonWritableChannelException;
import java.nio.channels.SeekableByteChannel;
import java.security.GeneralSecurityException;

/** What is in the files: Tink's streaming encryption in pieces of 64 KB, after the two labels. */
final class Contents {
    static final int PIECE = 65536, START = 2 * Label.SIZE, HEADER = 40;
    private static final int FIRST = PIECE - START - HEADER - Crypto.TAG;

    private final AesGcmHkdfStreaming streaming;

    Contents(byte[] key) {
        try {
            streaming = new AesGcmHkdfStreaming(key, "HmacSha256", Crypto.KEY, PIECE, START);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /** How long the contents of a file are that has this length on the storage, or -1 if no whole file has. */
    static long plainSize(long length) {
        long pieces = (length + PIECE - 1) / PIECE;
        long plain = length - START - HEADER - pieces * Crypto.TAG;
        long last = length - (pieces - 1) * PIECE;
        return plain < 0 || last < Crypto.TAG ? -1 : plain;
    }

    static long sealedSize(long plain) {
        long pieces = plain <= FIRST ? 1 : 1 + (plain - FIRST + PIECE - Crypto.TAG - 1) / (PIECE - Crypto.TAG);
        return START + HEADER + plain + pieces * Crypto.TAG;
    }

    /** Takes what belongs into the file. Closing it writes the last piece, and leaves the file itself open. */
    OutputStream writer(Disk.Handle file, Id item) throws IOException {
        try {
            return streaming.newEncryptingStream(new Out(file), item.bytes);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Checks the last piece at once, so that a file that was cut off or made longer never opens. */
    SeekableByteChannel reader(Disk.Handle file, Id item) throws IOException {
        if (plainSize(file.size()) < 0) throw new Changed(null);
        try {
            In in = new In(file);
            Reader r = new Reader(in, streaming.newSeekableDecryptingChannel(in, item.bytes));
            r.position(r.size());
            r.read(ByteBuffer.allocate(1));
            r.position(0);
            return r;
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /** The storage gave everything that it was asked for, but that isn't what the app once wrote. */
    static final class Changed extends SourceException {
        Changed(Throwable cause) {
            super(Kind.DAMAGED, "This file was damaged or changed in the vault's folder. It can't be shown.", cause);
        }
    }

    private static final class Reader implements SeekableByteChannel {
        private final In in;
        private final SeekableByteChannel plain;

        Reader(In in, SeekableByteChannel plain) {
            this.in = in;
            this.plain = plain;
        }

        /** Fills the buffer up to the end of the file, or throws and leaves buffer and position as they were. */
        @Override
        public synchronized int read(ByteBuffer to) throws IOException {
            in.file.check();
            if (!to.hasRemaining()) return 0;
            int start = to.position();
            long from = plain.position();
            IOException why = null;
            try {
                int n = plain.read(to);
                // Tink gives 0 if the file on the storage has become shorter since it was opened.
                if (n != 0) return n;
            } catch (IOException e) {
                why = e;
            }
            to.position(start);
            plain.position(from);
            if (in.closed) throw new ClosedChannelException();
            throw in.trouble != null ? in.trouble : new Changed(why);
        }

        @Override
        public synchronized long position() throws IOException {
            return plain.position();
        }

        @Override
        public synchronized SeekableByteChannel position(long at) throws IOException {
            if (at < 0) throw new IllegalArgumentException();
            plain.position(at);
            return this;
        }

        @Override
        public long size() throws IOException {
            return plain.size();
        }

        @Override
        public boolean isOpen() {
            return !in.closed;
        }

        @Override
        public void close() throws IOException {
            in.close();
        }

        @Override
        public int write(ByteBuffer from) {
            throw new NonWritableChannelException();
        }

        @Override
        public SeekableByteChannel truncate(long size) {
            throw new NonWritableChannelException();
        }
    }

    /** The file as Tink reads it. It keeps trouble with the storage apart from contents that don't check out. */
    private static final class In implements SeekableByteChannel {
        private final Disk.Handle file;
        private final long size;
        private long at;
        private volatile boolean closed;
        private IOException trouble;

        In(Disk.Handle file) throws IOException {
            this.file = file;
            this.size = file.size();
        }

        @Override
        public int read(ByteBuffer to) throws IOException {
            int start = to.position();
            trouble = null;
            try {
                int n = file.read(to, at);
                if (n > 0) at += n;
                return n;
            } catch (IOException e) {
                to.position(start);
                trouble = e;
                throw e;
            }
        }

        @Override
        public long position() {
            return at;
        }

        @Override
        public SeekableByteChannel position(long to) {
            at = to;
            return this;
        }

        @Override
        public long size() {
            return size;
        }

        @Override
        public boolean isOpen() {
            return !closed;
        }

        @Override
        public void close() throws IOException {
            closed = true;
            file.close();
        }

        @Override
        public int write(ByteBuffer from) {
            throw new NonWritableChannelException();
        }

        @Override
        public SeekableByteChannel truncate(long size) {
            throw new NonWritableChannelException();
        }
    }

    private static final class Out extends OutputStream {
        private final Disk.Handle file;
        private long at = START;

        Out(Disk.Handle file) {
            this.file = file;
        }

        @Override
        public void write(int b) throws IOException {
            write(new byte[]{(byte) b}, 0, 1);
        }

        @Override
        public void write(byte[] b, int from, int length) throws IOException {
            file.write(ByteBuffer.wrap(b, from, length), at);
            at += length;
        }
    }
}
