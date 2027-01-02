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

/**
 * What is in the files: Tink's streaming encryption in pieces of 64 KB, between the two labels. The header that Tink
 * starts with lies in the labels. Without it nothing can be read, and there it is safe from a bad spot. Zeros fill up
 * the rest, so that no sector has both contents and a label: a card can lose all of a sector that it is writing.
 */
final class Contents {
    static final int PIECE = 65536, START = Label.SIZE, HEADER = 40;
    private static final int FIRST = PIECE - START - Crypto.TAG;

    private final AesGcmHkdfStreaming streaming;

    Contents(byte[] key) {
        try {
            // For Tink, the header has its place right before the first piece.
            streaming = new AesGcmHkdfStreaming(key, "HmacSha256", Crypto.KEY, PIECE, START - HEADER);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Where contents of this size end in the file on the storage. Zeros follow, up to the second label. */
    static long end(long plain) {
        long pieces = plain <= FIRST ? 1 : 1 + (plain - FIRST + PIECE - Crypto.TAG - 1) / (PIECE - Crypto.TAG);
        return START + plain + pieces * Crypto.TAG;
    }

    /** How long a file with contents of this size is on the storage, with both labels. */
    static long sealedSize(long plain) {
        return (end(plain) + Label.SIZE - 1) / Label.SIZE * Label.SIZE + Label.SIZE;
    }

    /** How much fits into a file that is this long on the storage at most. The other way round of {@link #sealedSize}. */
    static long plainSize(long sealed) {
        long body = sealed / Label.SIZE * Label.SIZE - START - Label.SIZE;
        if (body <= FIRST + Crypto.TAG) return Math.max(0, body - Crypto.TAG);
        long rest = body - FIRST - Crypto.TAG;
        return FIRST + rest / PIECE * (PIECE - Crypto.TAG) + Math.max(0, rest % PIECE - Crypto.TAG);
    }

    /**
     * Takes what belongs into the file. Closing it writes the last piece and the zeros behind it, and leaves the file
     * itself open. The header for the label is there at once.
     */
    OutputStream writer(Disk.Handle file, Id item, byte[] header) throws IOException {
        try {
            return streaming.newEncryptingStream(new Out(file, header), item.bytes);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Where the piece ends that has this byte of the contents. When a storage loses something, it is always whole pieces. */
    static long pieceEnd(long at) {
        int each = PIECE - Crypto.TAG;
        return at < FIRST ? FIRST : FIRST + ((at - FIRST) / each + 1) * each;
    }

    /** Reading fails in the pieces that are damaged or cut off, and works in all others. */
    SeekableByteChannel reader(Disk.Handle file, Label label) throws IOException {
        try {
            In in = new In(file, label);
            return new Reader(in, streaming.newSeekableDecryptingChannel(in, label.id.bytes));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /** The storage gave everything that it was asked for, but that isn't what the app once wrote. */
    static final class Changed extends SourceException {
        Changed(Throwable cause) {
            super(Kind.DAMAGED, "This file was damaged or changed in the vault's folder. A check of the vault can save what is left of it.", cause);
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
                // Tink gives 0 if the file on the storage ends too early.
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
        private final byte[] header;
        private final long size;
        private long at;
        private volatile boolean closed;
        private IOException trouble;

        In(Disk.Handle file, Label label) {
            this.file = file;
            this.header = label.header;
            this.size = end(label.size);
        }

        @Override
        public int read(ByteBuffer to) throws IOException {
            if (at < START) {
                int from = (int) at - START + HEADER, n = Math.min(to.remaining(), HEADER - from);
                to.put(header, from, n);
                at += n;
                return n;
            }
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
        private final ByteBuffer header;
        private long at = START;

        Out(Disk.Handle file, byte[] header) {
            this.file = file;
            this.header = ByteBuffer.wrap(header);
        }

        @Override
        public void write(int b) throws IOException {
            write(new byte[]{(byte) b}, 0, 1);
        }

        @Override
        public void write(byte[] b, int from, int length) throws IOException {
            int first = Math.min(header.remaining(), length), rest = length - first;
            header.put(b, from, first);
            if (rest > 0) file.write(ByteBuffer.wrap(b, from + first, rest), at);
            at += rest;
        }

        @Override
        public void close() throws IOException {
            int over = (int) (at % Label.SIZE);
            if (over > 0) write(new byte[Label.SIZE - over]);
        }
    }
}
