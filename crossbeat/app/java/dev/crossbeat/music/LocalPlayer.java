package dev.crossbeat.music;

import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.Log;

import java.io.IOException;

/** One song in Android's media player. It reports to its owner on the main thread, and never after close. */
final class LocalPlayer {
    interface Listener {
        void ready(long durationMs);

        void ended();

        /** @param at how far the song got before Android's player gave up on it, or -1 when it never opened */
        void failed(long at);
    }

    static final AudioAttributes MUSIC = new AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build();

    private final Listener listener;
    private MediaPlayer mp;
    private boolean ready, playing;
    private long startAt;
    /** The last place it went on from, and when: a player that failed can't tell where it was. */
    private long wentOnAt, wentOnSince;

    LocalPlayer(App app, Uri uri, long at, Listener listener) {
        this.listener = listener;
        startAt = at;
        MediaPlayer p = new MediaPlayer();
        mp = p;
        p.setAudioAttributes(MUSIC);
        p.setWakeMode(app, PowerManager.PARTIAL_WAKE_LOCK);
        p.setOnPreparedListener(x -> {
            if (mp != p) return;
            ready = true;
            if (startAt > 0) p.seekTo(startAt, MediaPlayer.SEEK_CLOSEST);
            goesOn(startAt);
            if (playing) p.start();
            listener.ready(Math.max(0, p.getDuration()));
        });
        p.setOnCompletionListener(x -> {
            if (mp != p) return;
            playing = false;
            listener.ended();
        });
        p.setOnErrorListener((x, what, extra) -> {
            Log.w(App.TAG, "media player error " + what + "/" + extra);
            if (mp == p) fail();
            return true;
        });
        // Another app gives the file, and that can take a while.
        app.load(() -> open(app, p, uri), (failure, e) -> {
            if (mp != p || failure == null) return;
            Log.w(App.TAG, "could not open a song: " + failure);
            fail();
        });
    }

    /** What went wrong, or null. The player may be closed by then, which it answers with an exception as well. */
    private static String open(App app, MediaPlayer p, Uri uri) {
        try {
            if (ExtensionFiles.has(uri)) {
                app.extensionFiles.open(uri, 20, file -> {
                    p.setDataSource(file);
                    return true;
                });
            } else {
                p.setDataSource(app, uri);
            }
            p.prepareAsync();
            return null;
        } catch (IOException | RuntimeException e) {
            Throwable why = e.getCause() != null ? e.getCause() : e;
            return why.getClass().getSimpleName();
        }
    }

    private void fail() {
        long at = !ready ? -1 : wentOnAt + (playing ? SystemClock.elapsedRealtime() - wentOnSince : 0);
        close();
        listener.failed(at);
    }

    private void goesOn(long at) {
        wentOnAt = at;
        wentOnSince = SystemClock.elapsedRealtime();
    }

    void play() {
        playing = true;
        if (!ready) return;
        goesOn(position());
        mp.start();
    }

    void pause() {
        playing = false;
        if (!ready) return;
        goesOn(position());
        if (mp.isPlaying()) mp.pause();
    }

    void seek(long ms) {
        if (ready) mp.seekTo(ms, MediaPlayer.SEEK_CLOSEST);
        else startAt = ms;
        goesOn(ms);
    }

    long position() {
        return ready ? mp.getCurrentPosition() : startAt;
    }

    void close() {
        MediaPlayer p = mp;
        mp = null;
        ready = playing = false;
        if (p != null) p.release();
    }
}
