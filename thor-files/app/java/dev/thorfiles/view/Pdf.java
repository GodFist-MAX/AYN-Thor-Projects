package dev.thorfiles.view;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.graphics.Bitmap;
import android.os.Binder;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Parcel;
import android.os.ParcelFileDescriptor;
import android.os.ProxyFileDescriptorCallback;
import android.os.RemoteException;
import android.os.storage.StorageManager;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;

import dev.thorfiles.app.Deck;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.fs.StoppedException;

import java.io.Closeable;
import java.io.File;
import java.io.FileDescriptor;
import java.io.IOException;
import java.util.Arrays;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/** An open PDF file. All calls block, and one thread after the other may make them. {@link PdfService} does the work. */
final class Pdf implements Closeable {
    private static final String DAMAGED = "This page is damaged.";
    /** The largest file that is read as a whole when Android can't hand it over piece by piece. */
    private static final long MOST_IN_MEMORY = 256 << 20;

    private static final AtomicInteger NUMBER = new AtomicInteger();
    private static Handler readers;

    private final Spot spot;
    private final long size;
    private final char[] password;
    private final Context context = Deck.context();
    private volatile Link link;
    private int count;
    private volatile boolean closed;

    /** The way to one process. */
    private final class Link implements ServiceConnection {
        private final CountDownLatch there = new CountDownLatch(1);
        private volatile IBinder binder;
        private boolean bound, over;

        /** False if Android doesn't start it, or if it was ended before. */
        synchronized boolean bind() {
            if (over) return false;
            bound = true;
            return context.bindIsolatedService(new Intent(context, PdfService.class), Context.BIND_AUTO_CREATE, "pdf" + NUMBER.incrementAndGet(), Runnable::run, this);
        }

        /** Ends the process, also in the middle of a page. */
        void end() {
            synchronized (this) {
                if (over) return;
                over = true;
                if (!bound) return;
            }
            IBinder b = binder;
            if (b != null) {
                Parcel in = Parcel.obtain();
                try {
                    b.transact(PdfService.END, in, null, Binder.FLAG_ONEWAY);
                } catch (RemoteException e) {
                    // It is gone already.
                } finally {
                    in.recycle();
                }
            }
            context.unbindService(this);
        }

        @Override
        public void onServiceConnected(ComponentName name, IBinder b) {
            binder = b;
            there.countDown();
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
        }

        @Override
        public void onBindingDied(ComponentName name) {
            there.countDown();
        }

        @Override
        public void onNullBinding(ComponentName name) {
            there.countDown();
        }
    }

    /** password: null for none; it is wiped when the file is closed. A {@link SourceException.Kind#LOCKED} says that it needs one or another one. */
    Pdf(Spot spot, long size, char[] password, Stop stop) throws IOException {
        this.spot = spot;
        this.size = size;
        this.password = password;
        Runnable end = this::close;
        stop.onStop(end);
        try {
            connect(stop);
        } catch (IOException | RuntimeException e) {
            close();
            throw e;
        } finally {
            stop.forget(end);
        }
    }

    private void connect(Stop stop) throws IOException {
        Link l = new Link();
        link = l;
        boolean fine = false;
        try {
            boolean comes = l.bind();
            while (comes && !l.there.await(200, TimeUnit.MILLISECONDS)) stop.check();
            if (closed) throw new StoppedException();
            if (l.binder == null) throw new SourceException(SourceException.Kind.UNSUPPORTED, "Android didn't start the process that draws PDF files.");
            try (ParcelFileDescriptor file = file(stop)) {
                call(PdfService.OPEN, in -> {
                    in.writeCharArray(password);
                    file.writeToParcel(in, 0);
                }, out -> {
                    count = out.readInt();
                    return null;
                });
            }
            fine = true;
        } catch (InterruptedException e) {
            throw new StoppedException();
        } finally {
            if (!fine) l.end();
        }
    }

    private interface Write {
        void to(Parcel in);
    }

    private interface Read<T> {
        T from(Parcel out) throws IOException;
    }

    private <T> T call(int what, Write write, Read<T> read) throws IOException {
        Parcel in = Parcel.obtain(), out = Parcel.obtain();
        try {
            write.to(in);
            if (closed) throw new StoppedException();
            link.binder.transact(what, in, out, 0);
            int state = out.readInt();
            if (state == PdfService.LOCKED) throw new SourceException(SourceException.Kind.LOCKED, password == null ? "This PDF file is protected by a password." : "That isn't its password.");
            if (state != PdfService.FINE) throw new SourceException(SourceException.Kind.DAMAGED, what == PdfService.OPEN ? "This isn't a PDF file, or it is damaged." : DAMAGED);
            return read.from(out);
        } catch (RemoteException | RuntimeException e) {
            if (closed) throw new StoppedException();
            throw new SourceException(SourceException.Kind.DAMAGED, what == PdfService.OPEN ? "This PDF file is damaged." : DAMAGED, e);
        } finally {
            in.recycle();
            out.recycle();
        }
    }

    /** The same again in a new process if a page took the old one with it. The page itself then stays empty. */
    private void revive() throws IOException {
        if (closed || link.binder != null && link.binder.isBinderAlive()) return;
        link.end();
        connect(Stop.NEVER);
    }

    private ParcelFileDescriptor file(Stop stop) throws IOException {
        File real = spot.source.file(spot.path);
        if (real != null) return ParcelFileDescriptor.open(real, ParcelFileDescriptor.MODE_READ_ONLY);
        Feed feed = new Feed(spot);
        try {
            return pieces(feed);
        } catch (IOException | RuntimeException e) {
            try (feed) {
                return whole(feed, stop);
            }
        }
    }

    /** For an Android that can't do {@link #pieces}. Only in memory, because the file can be a private one. */
    private ParcelFileDescriptor whole(Feed feed, Stop stop) throws IOException {
        long n = feed.size();
        if (n > MOST_IN_MEMORY) throw new SourceException(SourceException.Kind.UNSUPPORTED, "This PDF file is too large to open from here. A copy of it on the device opens.");
        try {
            FileDescriptor f = Os.memfd_create("pdf", 0);
            try {
                byte[] b = new byte[1 << 20];
                int r;
                for (long at = 0; (r = feed.read(at, b, 0, b.length)) > 0; at += r) {
                    stop.check();
                    if (closed) throw new StoppedException();
                    for (int done = 0; done < r; ) done += Os.write(f, b, done, r - done);
                }
                return ParcelFileDescriptor.dup(f);
            } finally {
                Os.close(f);
            }
        } catch (ErrnoException e) {
            throw e.rethrowAsIOException();
        }
    }

    /** What the process reads is asked for here, piece by piece. */
    private ParcelFileDescriptor pieces(Feed feed) throws IOException {
        return context.getSystemService(StorageManager.class).openProxyFileDescriptor(ParcelFileDescriptor.MODE_READ_ONLY, new ProxyFileDescriptorCallback() {
            @Override
            public long onGetSize() throws ErrnoException {
                try {
                    return size >= 0 ? size : feed.size();
                } catch (IOException e) {
                    throw new ErrnoException("size", OsConstants.EIO, e);
                }
            }

            @Override
            public int onRead(long offset, int n, byte[] data) throws ErrnoException {
                try {
                    int all = 0;
                    while (all < n) {
                        int r = feed.read(offset + all, data, all, n - all);
                        if (r < 0) break;
                        all += r;
                    }
                    return all;
                } catch (IOException e) {
                    throw new ErrnoException("read", OsConstants.EIO, e);
                }
            }

            @Override
            public void onRelease() {
                feed.close();
            }
        }, readers());
    }

    private static synchronized Handler readers() {
        if (readers == null) {
            HandlerThread t = new HandlerThread("pdf");
            t.start();
            readers = new Handler(t.getLooper());
        }
        return readers;
    }

    int count() {
        return count;
    }

    /** Width and height of the pages from one to before another, in points. 0 for a page that can't be opened. */
    synchronized float[] sizes(int from, int to) throws IOException {
        revive();
        return call(PdfService.SIZES, in -> {
            in.writeInt(from);
            in.writeInt(to);
        }, out -> {
            float[] all = new float[2 * (to - from)];
            for (int i = 0; i < all.length; i++) all[i] = out.readFloat();
            return all;
        });
    }

    /** A part of a page that is stretched to width × height. */
    synchronized Bitmap draw(int page, int width, int height, int left, int top, int w, int h) throws IOException {
        revive();
        return call(PdfService.DRAW, in -> {
            for (int i : new int[] {page, width, height, left, top, w, h}) in.writeInt(i);
        }, out -> Bitmap.CREATOR.createFromParcel(out));
    }

    /** From any thread, also while another one waits for a page. */
    @Override
    public void close() {
        if (closed) return;
        closed = true;
        if (password != null) Arrays.fill(password, '\0');
        Link l = link;
        if (l != null) l.end();
    }
}
