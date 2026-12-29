package dev.crosswave.launcher;

import android.content.res.AssetFileDescriptor;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.PowerManager;
import android.util.Log;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;

/**
 * The theme's background music, while the menu is on the top screen (as in Cocoon). It never asks
 * for audio focus, so it can't stop what another app plays; instead it pauses while another app's
 * media or Crosswave's own music player is playing, and when the menu is covered or the screen goes off.
 */
final class ThemeMusic {
    private final App app;
    private final Handler h;
    private MediaPlayer mp;
    private List<String> tracks = new ArrayList<>();
    private Themes.Theme theme;
    private String themeKey = "";
    private int index;
    private float volume = 0.32f, level;
    private boolean home, othersPlaying, preparing;
    private String mode = "IN ORDER";
    private int failed;
    private int retryAt;
    private final Random random = new Random();
    private final Runnable fade = this::fadeStep;
    private final Runnable retry = () -> start(retryAt);

    ThemeMusic(App app) {
        this.app = app;
        HandlerThread t = new HandlerThread("theme-music");
        t.start();
        h = new Handler(t.getLooper());
    }

    void homeVisible(boolean on) {
        h.post(() -> {
            home = on;
            update();
        });
    }

    /** Another app's media started or stopped (NotifListener). */
    void othersPlaying(boolean playing) {
        h.post(() -> {
            othersPlaying = playing;
            update();
        });
    }

    void settingsChanged() {
        h.post(this::update);
    }

    private boolean wanted() {
        PowerManager pm = app.getSystemService(PowerManager.class);
        return home && !othersPlaying && !MusicService.playing() && app.store.bool("themeMusic") && pm != null && pm.isInteractive();
    }

    private void update() {
        Themes.Theme t = app.themes.current();
        String key = t.id + "@" + t.stamp;
        if (!key.equals(themeKey)) {
            themeKey = key;
            theme = t;
            tracks = app.themes.musicFiles(t);
            mode = t.json.optString("music_playback_mode", "IN ORDER").toUpperCase();
            if (mode.contains("SHUFFLE")) Collections.shuffle(tracks, random);
            index = 0;
            failed = 0;
            release();
        }
        volume = (float) Math.max(0, Math.min(1, t.json.optDouble("music_volume", 0.32) * app.store.num("themeMusicVol", 1.0)));
        if (wanted() && !tracks.isEmpty()) {
            if (mp == null && !preparing) start(index);
            else if (mp != null && !preparing && !mp.isPlaying()) {
                mp.start();
            }
            if (!preparing) fadeTo();
        } else if (mp != null && !preparing) {
            fadeTo();
        }
    }

    private void start(int i) {
        release();
        if (tracks.isEmpty() || theme == null) return;
        index = (i % tracks.size() + tracks.size()) % tracks.size();
        String rel = tracks.get(index);
        MediaPlayer p = new MediaPlayer();
        try {
            p.setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build());
            if (theme.asset != null) {
                try (AssetFileDescriptor fd = app.getAssets().openFd(theme.asset + "/" + rel)) {
                    p.setDataSource(fd.getFileDescriptor(), fd.getStartOffset(), fd.getLength());
                }
            } else {
                File f = theme.file(rel);
                if (f == null) throw new IllegalStateException("missing " + rel);
                p.setDataSource(f.getPath());
            }
            p.setLooping("REPEAT ONE".equals(mode) || tracks.size() == 1);
            p.setVolume(0, 0);
            level = 0;
            p.setOnCompletionListener(x -> h.post(() -> {
                if (mp == x) start(index + 1);
            }));
            p.setOnErrorListener((x, what, extra) -> {
                Log.w(App.TAG, "theme music error " + what + "/" + extra + " in " + rel);
                h.post(() -> {
                    if (mp != x) return;
                    release();
                    // One pass through the playlist, then stop. Retrying every failure spins forever.
                    failed++;
                    if (tracks.size() <= 1 || failed >= tracks.size()) return;
                    retryAt = index + 1;
                    h.postDelayed(retry, 1000);
                });
                return true;
            });
            p.setOnPreparedListener(x -> h.post(() -> {
                if (mp != x) return;
                preparing = false;
                failed = 0;
                if (wanted()) {
                    x.start();
                    fadeTo();
                }
            }));
            mp = p;
            preparing = true;
            p.prepareAsync();
        } catch (Exception e) {
            Log.w(App.TAG, "theme music: " + e.getMessage());
            p.release();
            mp = null;
            preparing = false;
        }
    }

    private void fadeTo() {
        h.removeCallbacks(fade);
        fadeStep();
    }

    /** Fades in over about a second, and out over half a second before pausing. */
    private void fadeStep() {
        if (mp == null) return;
        float target = wanted() ? volume : 0;
        float stepSize = target > level ? volume / 16f : volume / 8f;
        if (Math.abs(target - level) <= stepSize || stepSize == 0) level = target;
        else level += target > level ? stepSize : -stepSize;
        try {
            mp.setVolume(level, level);
            if (level == 0 && target == 0) {
                if (mp.isPlaying()) mp.pause();
                return;
            }
        } catch (IllegalStateException e) {
            return;
        }
        if (level != target) h.postDelayed(fade, 60);
    }

    private void release() {
        h.removeCallbacks(fade);
        h.removeCallbacks(retry);
        preparing = false;
        if (mp != null) {
            try {
                mp.release();
            } catch (Exception ignored) {
            }
            mp = null;
        }
    }
}
