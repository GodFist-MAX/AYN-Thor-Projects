package dev.thorfiles.view;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.MediaDataSource;
import android.media.MediaPlayer;
import android.media.PlaybackParams;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.PowerManager;
import android.os.Process;
import android.os.SystemClock;
import android.view.Surface;

import dev.thorfiles.fs.Spot;
import dev.thorfiles.fs.StoppedException;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Plays one file of sound or film through Android's own player. Its methods belong to the main thread and never wait,
 * because everything that can take long runs on a thread of its own.
 */
final class Player {
    /** Called on the main thread. */
    interface Watcher {
        /** It opened, plays, waits, stands, failed, or its picture got a size. */
        void changed(Player p);

        void ended(Player p);
    }

    /** One of several soundtracks. */
    static final class Sound {
        final int track;
        /** A language such as "de"; null if the file doesn't say. */
        final String language;

        Sound(int track, String language) {
            this.track = track;
            this.language = language;
        }
    }

    /** Where it stands, and since when. */
    private static final class Clock {
        final long at, since;
        final float speed;

        Clock(long at, long since, float speed) {
            this.at = at;
            this.since = since;
            this.speed = speed;
        }

        long now() {
            return at + (speed == 0 ? 0 : (long) ((SystemClock.elapsedRealtime() - since) * speed));
        }
    }

    final Spot spot;
    private final Context context;
    private final Watcher watcher;
    private final boolean film;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final HandlerThread thread = new HandlerThread("player", Process.THREAD_PRIORITY_AUDIO);
    private final Handler work;
    private boolean told;
    private volatile boolean closed;

    // What the main thread sees.
    private volatile boolean ready, playing, waiting, over;
    private volatile String problem;
    private volatile Clock clock = new Clock(0, 0, 0);
    private volatile long length, target = -1;
    private volatile int width, height, sound = -1;
    private volatile List<Sound> sounds = Collections.emptyList();
    private volatile boolean silent;
    private volatile Feed feed;
    private float speed = 1;

    // What belongs to the player's thread.
    private Spot held;
    private MediaPlayer mp;
    private boolean go, seeking;
    private long wish = -1;
    private boolean exact;
    private float rate = 1;
    private Surface surface;

    /** start: milliseconds from the beginning. */
    Player(Context c, Spot spot, boolean film, long start, boolean play, float speed, Watcher watcher) {
        context = c.getApplicationContext();
        this.spot = spot;
        this.film = film;
        this.watcher = watcher;
        this.speed = rate = speed;
        playing = go = play;
        clock = new Clock(start, 0, 0);
        wish = start;
        exact = true;
        thread.start();
        work = new Handler(thread.getLooper());
        work.post(this::open);
    }

    // ---------- on the player's thread ----------

    private void open() {
        try {
            held = spot.hold();
            Feed f = feed = new Feed(held);
            if (closed) f.close();
            // Waiting for it here gives the real reason if the file can't be read.
            if (f.size() == 0) {
                fail("This file is empty.");
                return;
            }
            mp = new MediaPlayer();
            mp.setAudioAttributes(attributes(film));
            mp.setWakeMode(context, PowerManager.PARTIAL_WAKE_LOCK);
            mp.setOnPreparedListener(m -> safely(this::prepared));
            mp.setOnSeekCompleteListener(m -> safely(this::sought));
            mp.setOnCompletionListener(m -> ended());
            mp.setOnVideoSizeChangedListener((m, w, h) -> {
                width = w;
                height = h;
                tell();
            });
            mp.setOnInfoListener((m, what, extra) -> info(what));
            mp.setOnErrorListener((m, what, extra) -> {
                IOException e = f.problem();
                fail(e != null && !(e instanceof StoppedException) ? e.getMessage()
                        : what == MediaPlayer.MEDIA_ERROR_SERVER_DIED ? "Android's player stopped. Open the file again."
                        : ready ? "The rest of this file can't be played. It may be damaged."
                        : "Android can't play this kind of file, or it is damaged.");
                return true;
            });
            mp.setDataSource(new MediaDataSource() {
                @Override
                public int readAt(long position, byte[] buffer, int offset, int size) throws IOException {
                    return size == 0 ? 0 : f.read(position, buffer, offset, size);
                }

                @Override
                public long getSize() throws IOException {
                    return f.size();
                }

                @Override
                public void close() {
                }
            });
            if (surface != null) mp.setSurface(surface);
            mp.prepareAsync();
        } catch (StoppedException ignored) {
            // It was closed while it opened.
        } catch (IOException | RuntimeException e) {
            fail(e instanceof IOException && e.getMessage() != null ? e.getMessage() : "This file can't be played.");
        }
    }

    /** Android's player throws when it has failed a moment ago and its listener wasn't called yet. */
    private void safely(Runnable r) {
        try {
            r.run();
        } catch (RuntimeException e) {
            if (problem == null) fail("This file can't be played any further.");
        }
    }

    private void later(Runnable r) {
        work.post(() -> safely(r));
    }

    static AudioAttributes attributes(boolean film) {
        return new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(film ? AudioAttributes.CONTENT_TYPE_MOVIE : AudioAttributes.CONTENT_TYPE_MUSIC).build();
    }

    private void prepared() {
        length = Math.max(0, mp.getDuration());
        List<Sound> found = new ArrayList<>();
        try {
            MediaPlayer.TrackInfo[] all = mp.getTrackInfo();
            for (int i = 0; i < all.length; i++) {
                if (all[i].getTrackType() != MediaPlayer.TrackInfo.MEDIA_TRACK_TYPE_AUDIO) continue;
                String l = all[i].getLanguage();
                found.add(new Sound(i, l == null || l.isEmpty() || l.equals("und") ? null : l));
            }
            if (found.size() > 1) sound = mp.getSelectedTrack(MediaPlayer.TrackInfo.MEDIA_TRACK_TYPE_AUDIO);
        } catch (RuntimeException e) {
            // Then there is no choice of sounds.
        }
        sounds = found;
        ready = true;
        // A film that doesn't start by itself shows its picture only after a seek, also after one to its beginning.
        if (!go || wish > 0) {
            wish = Math.max(0, wish);
            seekNow();
        } else {
            wish = -1;
        }
        if (go) startNow();
        else tell();
    }

    private void startNow() {
        if (mp == null || !ready) return;
        over = false;
        mp.start();
        if (rate != 1) setRate();
        look();
        tell();
    }

    private void setRate() {
        try {
            mp.setPlaybackParams(new PlaybackParams().setSpeed(rate).setPitch(1));
        } catch (RuntimeException e) {
            rate = 1;
        }
    }

    private void seekNow() {
        seeking = true;
        long to = wish;
        wish = -1;
        mp.seekTo(to, exact ? MediaPlayer.SEEK_CLOSEST : MediaPlayer.SEEK_CLOSEST_SYNC);
    }

    private void sought() {
        seeking = false;
        if (wish >= 0) {
            seekNow();
            return;
        }
        target = -1;
        look();
        tell();
    }

    private void ended() {
        // A wish to go back came just before the end.
        if (seeking || wish >= 0) return;
        go = false;
        playing = false;
        over = true;
        clock = new Clock(length, 0, 0);
        main.post(() -> {
            if (!closed) watcher.ended(this);
        });
        tell();
    }

    private boolean info(int what) {
        switch (what) {
            case MediaPlayer.MEDIA_INFO_BUFFERING_START:
                waiting = true;
                look();
                break;
            case MediaPlayer.MEDIA_INFO_BUFFERING_END:
                waiting = false;
                look();
                break;
            case MediaPlayer.MEDIA_INFO_AUDIO_NOT_PLAYING:
                silent = true;
                break;
            default:
                return false;
        }
        tell();
        return true;
    }

    private final Runnable looks = this::look;

    /** Sets the clock by the player. */
    private void look() {
        work.removeCallbacks(looks);
        if (mp == null || !ready || problem != null || over) return;
        try {
            boolean runs = mp.isPlaying() && !waiting;
            if (!seeking && wish < 0) clock = new Clock(mp.getCurrentPosition(), SystemClock.elapsedRealtime(), runs ? rate : 0);
            if (runs || go) work.postDelayed(looks, 250);
        } catch (IllegalStateException e) {
            // It failed in this moment, and its listener says so.
        }
    }

    private void fail(String why) {
        problem = why;
        playing = false;
        go = false;
        clock = new Clock(clock.now(), 0, 0);
        letGo();
        tell();
    }

    private void letGo() {
        if (mp != null) {
            mp.release();
            mp = null;
        }
        if (feed != null) feed.close();
        if (held != null) {
            held.release();
            held = null;
        }
    }

    private void tell() {
        main.post(() -> {
            if (told || closed) return;
            told = true;
            main.post(() -> {
                told = false;
                if (!closed) watcher.changed(this);
            });
        });
    }

    // ---------- on the main thread ----------

    boolean ready() {
        return ready && problem == null;
    }

    /** What to tell the user if it can't play; null if all is well. */
    String problem() {
        return problem;
    }

    /** Whether it plays, or will as soon as it can. */
    boolean playing() {
        return playing;
    }

    /** Whether it has to wait for the file. */
    boolean waiting() {
        return problem == null && (!ready || waiting);
    }

    boolean over() {
        return over;
    }

    /** The file has a sound that Android can't play. */
    boolean silent() {
        return silent;
    }

    /** 0 if it isn't known. */
    long length() {
        return length;
    }

    /** Milliseconds from the beginning. During a seek, where it goes. */
    long at() {
        long t = target;
        long at = t >= 0 ? t : clock.now();
        return length > 0 ? Math.min(at, length) : at;
    }

    int width() {
        return width;
    }

    int height() {
        return height;
    }

    float speed() {
        return speed;
    }

    List<Sound> sounds() {
        return sounds;
    }

    /** The {@link Sound#track} that plays; -1 if there is no choice. */
    int sound() {
        return sound;
    }

    void play() {
        if (closed || problem != null) return;
        playing = true;
        later(() -> {
            go = true;
            startNow();
        });
        watcher.changed(this);
    }

    void pause() {
        if (closed || problem != null) return;
        playing = false;
        clock = new Clock(clock.now(), 0, 0);
        later(() -> {
            go = false;
            if (mp == null || !ready || over) return;
            if (mp.isPlaying()) mp.pause();
            look();
            tell();
        });
        watcher.changed(this);
    }

    /** exact: to the very picture, and not to one nearby that is found faster. */
    void seek(long to, boolean exact) {
        if (closed || problem != null) return;
        long at = Math.max(0, length > 0 ? Math.min(to, length) : to);
        target = at;
        boolean again = over;
        over = false;
        later(() -> {
            if (mp == null) return;
            wish = at;
            this.exact = exact;
            if (!ready || seeking) return;
            seekNow();
            if (again && go) startNow();
        });
        watcher.changed(this);
    }

    void setSpeed(float s) {
        speed = s;
        later(() -> {
            rate = s;
            if (mp != null && ready && mp.isPlaying()) {
                setRate();
                look();
            }
        });
        watcher.changed(this);
    }

    void setSound(int track) {
        sound = track;
        work.post(() -> {
            if (mp == null || !ready) return;
            try {
                mp.selectTrack(track);
            } catch (RuntimeException e) {
                sound = mp.getSelectedTrack(MediaPlayer.TrackInfo.MEDIA_TRACK_TYPE_AUDIO);
            }
            tell();
        });
        watcher.changed(this);
    }

    /** Where its picture goes; null before that place is gone. Returns once the player has let go of the old one. */
    void setSurface(Surface s) {
        CountDownLatch done = new CountDownLatch(1);
        work.post(() -> {
            surface = s;
            try {
                if (mp != null) mp.setSurface(s);
                // Without this, a film that stands still stays black in its new place.
                if (s != null && ready && !go && !seeking) {
                    wish = clock.at;
                    exact = true;
                    seekNow();
                }
            } catch (RuntimeException e) {
                // The next one comes soon.
            }
            done.countDown();
        });
        if (s != null) return;
        try {
            done.await(1, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    void close() {
        if (closed) return;
        closed = true;
        clock = new Clock(clock.now(), 0, 0);
        playing = false;
        Feed f = feed;
        // A read that hangs would hold up everything behind it. Ending it can mean to talk to a server.
        if (f != null) new Thread(f::close, "close").start();
        work.post(() -> {
            work.removeCallbacksAndMessages(null);
            letGo();
            thread.quit();
        });
    }
}
