package dev.thorfiles.apk;

import android.content.ContentProvider;
import android.content.ContentProviderClient;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;
import android.os.Environment;
import android.os.ParcelFileDescriptor;
import android.os.RemoteException;

import dev.thorfiles.app.Deck;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.FileSink;
import dev.thorfiles.fs.SourceException;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;

/**
 * Writes the large files of an app into Android's closed folder for them. This runs in a process of its own, because
 * Android opens the folder only for processes that start after the user has allowed installing. The app itself may have
 * run since before that.
 */
public final class Large extends ContentProvider {
    private static final String AUTHORITY = "dev.thorfiles.large", PART = "part", DONE = "done", DROP = "drop", WORKED = "worked";

    // For the app.

    /** @param path such as "/Android/obb/com.example.game/main.1.com.example.game.obb". A file with that name is replaced. */
    static FileSink write(String path, long size) throws IOException {
        Uri to = new Uri.Builder().scheme("content").authority(AUTHORITY).path(path).appendQueryParameter(PART, FileSink.partName()).build();
        // Should that process die, this one doesn't have to go with it.
        ContentProviderClient other = Deck.context().getContentResolver().acquireUnstableContentProviderClient(AUTHORITY);
        if (other == null) throw closed(null);
        try {
            return new Sink(other, to, size);
        } catch (IOException | RuntimeException e) {
            other.close();
            throw e;
        }
    }

    private static SourceException closed(Exception e) {
        return new SourceException(SourceException.Kind.DENIED, "Android keeps its folder for such files closed for this app.", e);
    }

    private static final class Sink extends FileSink {
        private final ContentProviderClient other;
        private final Uri to;
        private final long size;
        private final ParcelFileDescriptor file;
        private final FileOutputStream out;
        private long done;
        private boolean over;

        Sink(ContentProviderClient other, Uri to, long size) throws IOException {
            this.other = other;
            this.to = to;
            this.size = size;
            try {
                file = other.openFile(to, "w");
            } catch (RemoteException | FileNotFoundException | SecurityException e) {
                throw closed(e);
            }
            if (file == null) throw closed(null);
            out = new FileOutputStream(file.getFileDescriptor());
        }

        @Override
        public void write(int b) throws IOException {
            write(new byte[] {(byte) b}, 0, 1);
        }

        @Override
        public void write(byte[] b, int off, int n) throws IOException {
            try {
                out.write(b, off, n);
            } catch (IOException e) {
                long free = Environment.getExternalStorageDirectory().getUsableSpace();
                throw free < n ? new SourceException(SourceException.Kind.NO_SPACE, "There is no room left on this device.", e) : e;
            }
            done += n;
        }

        @Override
        public void commit() throws IOException {
            if (done != size) throw new SourceException(SourceException.Kind.DAMAGED, "A file of this app changed in the meantime.");
            out.getFD().sync();
            file.close();
            if (!call(DONE)) throw closed(null);
            over = true;
        }

        private boolean call(String what) throws IOException {
            try {
                android.os.Bundle b = other.call(what, to.toString(), null);
                return b != null && b.getBoolean(WORKED);
            } catch (RemoteException e) {
                throw new IOException(e);
            }
        }

        @Override
        public void close() throws IOException {
            try {
                file.close();
                if (!over) call(DROP);
            } finally {
                over = true;
                other.close();
            }
        }
    }

    // In the process of its own.

    @Override
    public boolean onCreate() {
        return true;
    }

    private static File place(Uri u) throws FileNotFoundException {
        String path = FilePath.clean(u.getPath());
        if (path == null || !path.startsWith("/Android/obb/") && !path.startsWith("/Android/data/")) throw new FileNotFoundException();
        return new File(Environment.getExternalStorageDirectory(), path);
    }

    private static File part(Uri u) throws FileNotFoundException {
        String name = u.getQueryParameter(PART);
        if (name == null || !FileSink.isPart(name) || name.contains("/")) throw new FileNotFoundException();
        return new File(place(u).getParentFile(), name);
    }

    @Override
    public ParcelFileDescriptor openFile(Uri u, String mode) throws FileNotFoundException {
        File to = part(u);
        to.getParentFile().mkdirs();
        return ParcelFileDescriptor.open(to, ParcelFileDescriptor.MODE_CREATE | ParcelFileDescriptor.MODE_TRUNCATE | ParcelFileDescriptor.MODE_WRITE_ONLY);
    }

    @Override
    public android.os.Bundle call(String what, String address, android.os.Bundle more) {
        android.os.Bundle b = new android.os.Bundle();
        try {
            Uri u = Uri.parse(address);
            b.putBoolean(WORKED, what.equals(DONE) ? part(u).renameTo(place(u)) : what.equals(DROP) && part(u).delete());
        } catch (FileNotFoundException e) {
            b.putBoolean(WORKED, false);
        }
        return b;
    }

    @Override
    public Cursor query(Uri u, String[] columns, String where, String[] args, String order) {
        return null;
    }

    @Override
    public String getType(Uri u) {
        return null;
    }

    @Override
    public Uri insert(Uri u, ContentValues values) {
        return null;
    }

    @Override
    public int delete(Uri u, String where, String[] args) {
        return 0;
    }

    @Override
    public int update(Uri u, ContentValues values, String where, String[] args) {
        return 0;
    }
}
