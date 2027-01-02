package dev.thorfiles.cloud;

import dev.thorfiles.fs.FileSink;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.SourceException.Kind;
import dev.thorfiles.fs.Stop;

import java.io.IOException;
import java.security.MessageDigest;
import java.util.Arrays;

/**
 * A file that goes to a service piece by piece. The last piece only goes out with {@link #commit}, so nothing shows
 * before that, and afterwards the service's checksum has to be the one of what was written here.
 */
final class CloudSink extends FileSink {
    interface Done {
        void done(Node made) throws IOException;
    }

    private final Remote remote;
    private final Upload upload;
    private final Stop stop;
    private final Done done;
    private final long size;
    private final boolean over;
    private final String part;
    private final MessageDigest digest;
    private byte[] piece;
    private int filled;
    private long written;
    private boolean finished, checked;

    /** Over: it becomes the new version of a file that is there. Part: see {@link #part}. */
    CloudSink(Remote remote, Upload upload, long size, boolean over, String part, Stop stop, Done done) {
        this.remote = remote;
        this.upload = upload;
        this.size = size;
        this.over = over;
        this.part = part;
        this.stop = stop;
        this.done = done;
        digest = Sum.digest(remote.uploadSum());
        // A small file doesn't need the whole piece, and many of them can be on their way at the same time.
        piece = new byte[size >= 0 ? (int) Math.min(size, upload.piece) : 64 << 10];
    }

    @Override
    public void setTime(long modified) {
        upload.modified = modified;
    }

    @Override
    public boolean checked() {
        return checked;
    }

    @Override
    public String part() {
        return part;
    }

    @Override
    public void write(int b) throws IOException {
        write(new byte[] {(byte) b}, 0, 1);
    }

    @Override
    public void write(byte[] b, int off, int len) throws IOException {
        if (finished) throw new IOException("closed");
        if (size >= 0 && written + len > size) throw new SourceException(Kind.DAMAGED, "“" + upload.name + "” is bigger than expected.");
        written += len;
        digest.update(b, off, len);
        while (len > 0) {
            if (filled == upload.piece) {
                upload.next(piece, stop);
                filled = 0;
            }
            if (filled == piece.length) piece = Arrays.copyOf(piece, Math.min(upload.piece, Math.max(64 << 10, piece.length * 2)));
            int n = Math.min(len, piece.length - filled);
            System.arraycopy(b, off, piece, filled, n);
            filled += n;
            off += n;
            len -= n;
        }
    }

    @Override
    public void commit() throws IOException {
        if (finished) throw new IOException("closed");
        if (size >= 0 && written < size) {
            throw new SourceException(Kind.DAMAGED, "Only " + written + " of " + size + " bytes of “" + upload.name + "” arrived.");
        }
        Sum sum = Sum.of(remote.uploadSum(), Sum.hex(digest.digest()));
        Node made = Branch.change(stop, late -> upload.last(piece, filled, sum, late));
        finished = true;
        if (made.sum != null && !made.sum.digits.equals(sum.digits) || made.size >= 0 && made.size != written) {
            // The trash would take the older versions along.
            if (!over) remote.trash(made, Stop.NEVER);
            throw new SourceException(Kind.DAMAGED, "“" + upload.name + "” arrived damaged at " + remote.api.service.name
                    + (over ? ". Its website still has the version from before." : ". Try it again."));
        }
        checked = made.sum != null;
        done.done(made);
        upload.close();
    }

    @Override
    public void close() {
        finished = true;
        piece = new byte[0];
        upload.close();
    }
}
