package dev.crossbeat.music;

import android.net.Uri;

import dev.crossbeat.core.MusicException;
import dev.crossbeat.core.TikTokImport;

import java.io.IOException;
import java.io.InputStream;

/** Runs one TikTok import at a time. It goes on while the user leaves the page or the app. */
final class Importer {
    private final App app;
    private volatile boolean stop;
    private boolean running;
    private volatile long bytes;
    private volatile int found;
    private TikTokImport.Result result;
    private MusicException error;

    Importer(App app) {
        this.app = app;
    }

    boolean running() {
        return running;
    }

    long bytes() {
        return bytes;
    }

    int found() {
        return found;
    }

    /** What the last import brought, until {@link #seen}. */
    TikTokImport.Result result() {
        return result;
    }

    MusicException error() {
        return error;
    }

    void seen() {
        result = null;
        error = null;
    }

    void start(Uri file) {
        if (running) return;
        running = true;
        stop = false;
        bytes = 0;
        found = 0;
        seen();
        app.load(() -> read(file), (r, e) -> {
            running = false;
            result = r;
            error = e != null && MusicException.CANCELLED.equals(e.code) ? null : e;
            app.tiktokChanged();
        });
        app.tiktokChanged();
    }

    void stop() {
        stop = true;
    }

    private TikTokImport.Result read(Uri file) throws MusicException {
        try (InputStream in = app.getContentResolver().openInputStream(file)) {
            if (in == null) throw new IOException("no stream");
            return TikTokImport.read(in, app.tiktok, (b, n) -> {
                bytes = b;
                found = n;
                return !stop;
            });
        } catch (IOException | SecurityException e) {
            throw new MusicException(MusicException.STORAGE, "Couldn't open that file. Copy it to this device and choose it again.");
        }
    }
}
