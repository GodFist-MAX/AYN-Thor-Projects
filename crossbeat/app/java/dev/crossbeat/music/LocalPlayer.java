package dev.crossbeat.music;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.PowerManager;
import android.util.Log;

import java.io.IOException;

/** One song in Android's media player. It reports to its owner on the main thread, and never after close. */
final class LocalPlayer {
    interface Listener {
        void ready(long durationMs);

        void ended();

        void failed();
    }

    static final AudioAttributes MUSIC = new AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build();

    private final Listener listener;
    private MediaPlayer mp;
    private boolean ready, playing;
    private long startAt;

    LocalPlayer(Context ctx, Uri uri, long at, Listener listener) {
        this.listener = listener;
        startAt = at;
        MediaPlayer p = new MediaPlayer();
        mp = p;
        p.setAudioAttributes(MUSIC);
        p.setWakeMode(ctx, PowerManager.PARTIAL_WAKE_LOCK);
        p.setOnPreparedListener(x -> {
            if (mp != p) return;
            ready = true;
            if (startAt > 0) p.seekTo(startAt, MediaPlayer.SEEK_CLOSEST);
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
        try {
            p.setDataSource(ctx, uri);
            p.prepareAsync();
        } catch (IOException | RuntimeException e) {
            Log.w(App.TAG, "could not open a song: " + e.getClass().getSimpleName());
            // Not from inside the constructor: the owner doesn't have this player yet.
            App.get.main.post(() -> {
                if (mp == p) fail();
            });
        }
    }

    private void fail() {
        close();
        listener.failed();
    }

    void play() {
        playing = true;
        if (ready) mp.start();
    }

    void pause() {
        playing = false;
        if (ready && mp.isPlaying()) mp.pause();
    }

    void seek(long ms) {
        if (ready) mp.seekTo(ms, MediaPlayer.SEEK_CLOSEST);
        else startAt = ms;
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
