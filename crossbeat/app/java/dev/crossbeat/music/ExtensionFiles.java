package dev.crossbeat.music;

import android.content.ContentProviderClient;
import android.content.res.AssetFileDescriptor;
import android.net.Uri;
import android.provider.MediaStore;

import dev.crossbeat.core.Extension;

import java.io.IOException;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * The songs and pictures that extensions keep. An extension is another app: it can be slow, hang, or crash, and its
 * pairing can end while its songs are still in the queue.
 */
class ExtensionFiles {
    interface Use<T> {
        T with(AssetFileDescriptor file) throws IOException;
    }

    static final int THREADS = 8;

    private final App app;
    /** A file that never opens keeps its thread. Once all of them are gone, the next one fails at once and nothing else waits. */
    private final ExecutorService threads = new ThreadPoolExecutor(0, THREADS, 30, TimeUnit.SECONDS, new SynchronousQueue<>());

    ExtensionFiles(App app) {
        this.app = app;
    }

    /** Whether it's a file of an extension: neither Android's own media nor an address on the web. */
    static boolean has(Uri u) {
        return "content".equals(u.getScheme()) && !MediaStore.AUTHORITY.equals(u.getAuthority());
    }

    /** False for a file of an extension that isn't paired, as far as the app knows right now. */
    boolean offers(Uri u) {
        return !has(u) || paired(u, app.extensionList);
    }

    private static boolean paired(Uri u, List<Extension> all) {
        for (Extension e : all) if (e.state == Extension.State.PAIRED && e.authority.equals(u.getAuthority())) return true;
        return false;
    }

    /** The extensions as they are at this moment. */
    List<Extension> now() {
        return app.extensions.list();
    }

    /** A song didn't open. What the extension answers to anything else tells the app whether it's still paired. */
    void check(Uri song) {
        for (Extension e : app.paired()) {
            if (e.authority.equals(song.getAuthority())) app.load(() -> app.extensions.info(e.packageName), (info, x) -> {});
        }
    }

    /** Opens a file of a paired extension, and gives up on it after that many seconds. Not for the main thread. */
    <T> T open(Uri u, int seconds, Use<T> use) throws IOException {
        Future<T> work = null;
        try {
            work = threads.submit(() -> {
                // The one that was paired could have been replaced by another app since the last look.
                if (!paired(u, now())) throw new IOException("not paired");
                // The unstable kind: with the other one, Android closes this app when the extension crashes.
                try (ContentProviderClient c = app.getContentResolver().acquireUnstableContentProviderClient(u.getAuthority())) {
                    if (c == null) throw new IOException("not there");
                    try (AssetFileDescriptor file = c.openAssetFile(u, "r")) {
                        if (file == null) throw new IOException("no file");
                        return use.with(file);
                    }
                }
            });
            return work.get(seconds, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException(e);
        } catch (ExecutionException | TimeoutException | RejectedExecutionException e) {
            if (work != null) work.cancel(true);
            throw new IOException(e);
        }
    }
}
