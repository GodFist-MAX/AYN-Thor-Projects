package android.media;

import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.net.Uri;

import java.io.FileNotFoundException;
import java.io.IOException;
import java.util.HashSet;
import java.util.Set;

/** A player that a test runs by hand. Like Android's, it can't be used any more once it's released. */
public class MediaPlayer {
    public static final int SEEK_CLOSEST = 3;

    public interface OnPreparedListener {
        void onPrepared(MediaPlayer p);
    }

    public interface OnCompletionListener {
        void onCompletion(MediaPlayer p);
    }

    public interface OnErrorListener {
        boolean onError(MediaPlayer p, int what, int extra);
    }

    /** The latest one. */
    public static MediaPlayer last;
    /** The files that aren't there any more. */
    public static final Set<String> GONE = new HashSet<>();

    /** Set on the thread that opens the file. */
    public volatile String source;
    public volatile boolean released;
    public boolean playing;
    public int position;
    private OnPreparedListener prepared;
    private OnCompletionListener completed;
    private OnErrorListener failed;

    public MediaPlayer() {
        last = this;
    }

    public void setAudioAttributes(AudioAttributes a) {}

    public void setWakeMode(Context ctx, int mode) {}

    public void setOnPreparedListener(OnPreparedListener l) {
        prepared = l;
    }

    public void setOnCompletionListener(OnCompletionListener l) {
        completed = l;
    }

    public void setOnErrorListener(OnErrorListener l) {
        failed = l;
    }

    public void setDataSource(Context ctx, Uri uri) throws IOException {
        check();
        source = uri.toString();
        if (GONE.contains(source)) throw new FileNotFoundException(source);
    }

    public void setDataSource(AssetFileDescriptor file) throws IOException {
        check();
        if (file.closed) throw new IOException("closed");
        source = file.name;
    }

    public void prepareAsync() {
        check();
    }

    public void start() {
        check();
        playing = true;
    }

    public void pause() {
        check();
        playing = false;
    }

    public boolean isPlaying() {
        check();
        return playing;
    }

    public void seekTo(long ms, int mode) {
        check();
        position = (int) ms;
    }

    public int getCurrentPosition() {
        check();
        return position;
    }

    public int getDuration() {
        check();
        return 180_000;
    }

    public void release() {
        released = true;
        playing = false;
    }

    private void check() {
        if (released) throw new IllegalStateException("released");
    }

    // ---- what a test does

    /** The file is open. */
    public void ready() {
        prepared.onPrepared(this);
    }

    /** The song is over. */
    public void finish() {
        playing = false;
        completed.onCompletion(this);
    }

    /** Android's media service died, or the file is broken. */
    public void fail() {
        failed.onError(this, 1, Integer.MIN_VALUE);
    }
}
