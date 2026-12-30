package dev.crosswave.launcher;

import android.content.ContentProviderClient;
import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.CancellationSignal;
import android.os.RemoteException;
import android.os.SystemClock;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

/**
 * A track's picture from the web or another app. It loads in the background and may be anything, so there is a limit
 * to its size and to how long it takes.
 */
final class Artwork {
    private static final int MAX_BYTES = 6 * 1024 * 1024, SIDE = 512, MAX_SIDE = 12_000;
    private static final long LOAD_MS = 15_000, WAIT_MS = 4_000;

    private final CountDownLatch done = new CountDownLatch(1);
    private volatile Bitmap bitmap;

    /** Null without an address. The callback runs on the main thread, also when there turns out to be no picture. */
    static Artwork load(Context c, String address, Consumer<Artwork> then) {
        if (address == null) return null;
        Artwork a = new Artwork();
        Tunes.run(() -> {
            try {
                a.bitmap = decode(read(c, address));
            } catch (IOException | RuntimeException | OutOfMemoryError ignored) {
                // no picture
            }
            a.done.countDown();
            App.I.main.post(() -> then.accept(a));
        });
        return a;
    }

    /** The picture, or null when there is none or it still loads after a few seconds. */
    Bitmap await() {
        try {
            done.await(WAIT_MS, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return bitmap;
    }

    /** The address is https or content; Track lets nothing else through. */
    private static byte[] read(Context c, String address) throws IOException {
        long until = SystemClock.elapsedRealtime() + LOAD_MS;
        if (!address.startsWith("content://")) {
            HttpURLConnection h = Util.open(address, 8000);
            try (InputStream in = h.getInputStream()) {
                return read(in, until);
            } finally {
                h.disconnect();
            }
        }
        CancellationSignal stop = new CancellationSignal();
        AtomicReference<AssetFileDescriptor> file = new AtomicReference<>();
        Runnable late = () -> {
            stop.cancel();
            // The other app may hand over a pipe and never write to it; closing it ends the read.
            try (AssetFileDescriptor f = file.get()) {
                Log.i(App.TAG, "gave up on a picture");
            } catch (IOException ignored) {
                // closed is what it should be
            }
        };
        App.I.main.postDelayed(late, LOAD_MS);
        Uri u = Uri.parse(address);
        // The unstable kind: with the other one, Android closes this app when the extension crashes.
        try (ContentProviderClient p = c.getContentResolver().acquireUnstableContentProviderClient(u);
             AssetFileDescriptor f = p == null ? null : p.openAssetFile(u, "r", stop)) {
            if (f == null) throw new IOException("no file");
            file.set(f);
            try (InputStream in = f.createInputStream()) {
                return read(in, until);
            }
        } catch (RemoteException e) {
            throw new IOException(e);
        } finally {
            App.I.main.removeCallbacks(late);
        }
    }

    private static byte[] read(InputStream in, long until) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[16384];
        int n;
        while ((n = in.read(buf)) > 0) {
            out.write(buf, 0, n);
            if (out.size() > MAX_BYTES || SystemClock.elapsedRealtime() > until) throw new IOException("too large or slow");
        }
        return out.toByteArray();
    }

    private static Bitmap decode(byte[] b) {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(b, 0, b.length, o);
        int side = Math.max(o.outWidth, o.outHeight);
        if (side <= 0 || side > MAX_SIDE) return null;
        o.inJustDecodeBounds = false;
        o.inSampleSize = Math.max(1, Integer.highestOneBit(side / SIDE));
        return BitmapFactory.decodeByteArray(b, 0, b.length, o);
    }
}
