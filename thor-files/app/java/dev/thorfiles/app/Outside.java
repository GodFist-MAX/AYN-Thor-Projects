package dev.thorfiles.app;

import android.content.ClipData;
import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Intent;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.ParcelFileDescriptor;
import android.os.ProxyFileDescriptorCallback;
import android.os.storage.StorageManager;
import android.provider.OpenableColumns;
import android.system.ErrnoException;
import android.system.OsConstants;
import android.webkit.MimeTypeMap;

import dev.thorfiles.fs.Can;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.ui.Ask;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.ui.Say;
import dev.thorfiles.ui.Texts;
import dev.thorfiles.ui.Work;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.OutputStream;
import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Hands single files to other apps, for reading, and only those that the user chose for it. Each one gets an address
 * that can't be guessed and that ends with the app's process. Nothing is copied: what the other app reads comes straight
 * from the source, also from inside of an archive.
 */
public final class Outside extends ContentProvider {
    private static final String AUTHORITY = "dev.thorfiles.outside";
    private static final Map<String, Given> GIVEN = new ConcurrentHashMap<>();
    private static final SecureRandom RANDOM = new SecureRandom();
    private static Handler readers;

    private static final class Given {
        final Spot spot;
        final FileItem item;

        Given(Spot spot, FileItem item) {
            this.spot = spot;
            this.item = item;
        }
    }

    // For the app.

    /** The address under which another app can read this file, if it also gets the right to. */
    public static Uri give(Spot spot, FileItem item) {
        String token = new BigInteger(128, RANDOM).toString(36);
        GIVEN.put(token, new Given(spot, item));
        return new Uri.Builder().scheme("content").authority(AUTHORITY).appendPath(token).appendPath(item.name).build();
    }

    static void open(Spot file, FileItem item) {
        check(file.source, Collections.singletonList(item), () -> {
            Intent i = new Intent(Intent.ACTION_VIEW).setDataAndType(give(file, item), type(item.name)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            Deck.start(Intent.createChooser(i, null), null);
        });
    }

    static void share(FileSource source, List<FileItem> items) {
        List<FileItem> files = new ArrayList<>();
        for (FileItem i : items) if (!i.folder) files.add(i);
        if (files.isEmpty()) {
            Say.it("Folders can't be shared. Make an archive of them first.");
            return;
        }
        check(source, files, () -> {
            ArrayList<Uri> all = new ArrayList<>();
            String type = null;
            for (FileItem i : files) {
                all.add(give(new Spot(source, i.path), i));
                String t = type(i.name);
                type = type == null || type.equals(t) ? t : type.split("/")[0].equals(t.split("/")[0]) ? t.split("/")[0] + "/*" : "*/*";
            }
            Intent i = new Intent(all.size() == 1 ? Intent.ACTION_SEND : Intent.ACTION_SEND_MULTIPLE).setType(type).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            if (all.size() == 1) i.putExtra(Intent.EXTRA_STREAM, all.get(0));
            else i.putParcelableArrayListExtra(Intent.EXTRA_STREAM, all);
            ClipData clip = ClipData.newRawUri(null, all.get(0));
            for (int n = 1; n < all.size(); n++) clip.addItem(new ClipData.Item(all.get(n)));
            i.setClipData(clip);
            Deck.start(Intent.createChooser(i, null), null);
        });
    }

    private static void check(FileSource source, List<FileItem> files, Runnable go) {
        if (!source.can().contains(Can.PRIVATE)) {
            unlock(source, files, go);
            return;
        }
        new Ask("Hand over " + Texts.count(files.size(), "private file", "private files") + "?").icon(Icons.SHIELD)
                .text("The other app can keep a copy that isn't encrypted.").danger("Hand over", () -> unlock(source, files, go)).cancel("Cancel").show();
    }

    /** While the other app reads, nobody can be asked for a password any more. */
    private static void unlock(FileSource source, List<FileItem> files, Runnable go) {
        if (source.inside() == null) {
            go.run();
            return;
        }
        Work.run(stop -> {
            for (FileItem i : files) Openings.unlock(source, i.path, stop);
            return null;
        }, done -> go.run(), Say::failed);
    }

    public static String type(String name) {
        String t = MimeTypeMap.getSingleton().getMimeTypeFromExtension(FilePath.ending(name));
        return t == null ? "application/octet-stream" : t;
    }

    // For the other app.

    private static Given find(Uri u) {
        List<String> path = u.getPathSegments();
        return path.isEmpty() ? null : GIVEN.get(path.get(0));
    }

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public String getType(Uri u) {
        Given g = find(u);
        return g == null ? null : type(g.item.name);
    }

    @Override
    public Cursor query(Uri u, String[] wanted, String selection, String[] values, String order) {
        Given g = find(u);
        String[] columns = wanted == null ? new String[] {OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE} : wanted;
        MatrixCursor c = new MatrixCursor(columns);
        if (g == null) return c;
        Object[] row = new Object[columns.length];
        for (int i = 0; i < columns.length; i++) {
            if (columns[i].equals(OpenableColumns.DISPLAY_NAME)) row[i] = g.item.name;
            else if (columns[i].equals(OpenableColumns.SIZE) && g.item.size >= 0) row[i] = g.item.size;
        }
        c.addRow(row);
        return c;
    }

    @Override
    public ParcelFileDescriptor openFile(Uri u, String mode) throws FileNotFoundException {
        Given g = find(u);
        if (g == null) throw new FileNotFoundException("That address isn't valid any more.");
        if (!mode.equals("r")) throw new SecurityException("This file can only be read.");
        File real = g.spot.source.file(g.spot.path);
        if (real != null) return ParcelFileDescriptor.open(real, ParcelFileDescriptor.MODE_READ_ONLY);
        try {
            return g.item.size >= 0 ? whole(g) : pipe(g);
        } catch (IOException e) {
            throw (FileNotFoundException) new FileNotFoundException(Say.why(e)).initCause(e);
        }
    }

    private static synchronized Handler readers() {
        if (readers == null) {
            HandlerThread t = new HandlerThread("outside");
            t.start();
            readers = new Handler(t.getLooper());
        }
        return readers;
    }

    /** As good as a real file: the other app can jump in it. */
    private static ParcelFileDescriptor whole(Given g) throws IOException {
        Spot held = g.spot.hold();
        SeekableByteChannel c;
        try {
            c = held.source.open(held.path, Stop.NEVER);
        } catch (IOException | RuntimeException e) {
            held.release();
            throw e;
        }
        return Deck.context().getSystemService(StorageManager.class).openProxyFileDescriptor(ParcelFileDescriptor.MODE_READ_ONLY, new ProxyFileDescriptorCallback() {
            @Override
            public long onGetSize() {
                return g.item.size;
            }

            @Override
            public int onRead(long offset, int size, byte[] data) throws ErrnoException {
                try {
                    c.position(offset);
                    ByteBuffer b = ByteBuffer.wrap(data, 0, size);
                    while (b.hasRemaining() && c.read(b) >= 0) {
                        // Until all of it is there or the file ends.
                    }
                    return b.position();
                } catch (IOException e) {
                    throw new ErrnoException("read", OsConstants.EIO, e);
                }
            }

            @Override
            public void onRelease() {
                try {
                    c.close();
                } catch (IOException ignored) {
                    // It was only read.
                }
                held.release();
            }
        }, readers());
    }

    /** For a file whose size isn't known: from front to back. */
    private static ParcelFileDescriptor pipe(Given g) throws IOException {
        ParcelFileDescriptor[] ends = ParcelFileDescriptor.createReliablePipe();
        new Thread(() -> {
            try (OutputStream out = new ParcelFileDescriptor.AutoCloseOutputStream(ends[1])) {
                Spot held = g.spot.hold();
                try (SeekableByteChannel c = held.source.open(held.path, Stop.NEVER)) {
                    ByteBuffer b = ByteBuffer.allocate(64 * 1024);
                    while (c.read(b) >= 0) {
                        out.write(b.array(), 0, b.position());
                        b.clear();
                    }
                } finally {
                    held.release();
                }
            } catch (IOException e) {
                try {
                    ends[1].closeWithError(Say.why(e));
                } catch (IOException ignored) {
                    // The other app has stopped reading.
                }
            }
        }, "outside").start();
        return ends[0];
    }

    @Override
    public Uri insert(Uri u, ContentValues v) {
        throw new UnsupportedOperationException();
    }

    @Override
    public int delete(Uri u, String selection, String[] values) {
        throw new UnsupportedOperationException();
    }

    @Override
    public int update(Uri u, ContentValues v, String selection, String[] values) {
        throw new UnsupportedOperationException();
    }
}
