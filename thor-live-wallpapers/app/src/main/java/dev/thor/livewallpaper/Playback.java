package dev.thor.livewallpaper;

import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.Surface;

import dev.thor.lkd.Fit;
import dev.thor.lkd.FrameSource;
import dev.thor.lkd.LkdRenderer;
import dev.thor.lkd.RgbFrames;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/** One screen's player. Frames go through {@link LkdRenderer}. Video goes through {@link VideoRenderer}. */
final class Playback {
    private static final String TAG = "ThorWallpaper";

    private final LkdRenderer frames = new LkdRenderer();
    private final VideoRenderer video = new VideoRenderer();
    private final ExecutorService io = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "thor-wallpaper-io");
        thread.setDaemon(true);
        return thread;
    });
    private final Handler main = new Handler(Looper.getMainLooper());
    private final AtomicInteger generation = new AtomicInteger();

    private Surface surface;
    private int width = 1;
    private int height = 1;
    private boolean resumed;
    private boolean showingVideo;

    void attach(Surface surface, int width, int height) {
        this.surface = surface;
        this.width = Math.max(1, width);
        this.height = Math.max(1, height);
        if (showingVideo) video.attach(surface, this.width, this.height);
        else frames.attach(surface, this.width, this.height);
        if (resumed) resume();
    }

    void detach() {
        frames.detach();
        video.detach();
        surface = null;
    }

    void pause() {
        resumed = false;
        frames.pause();
        video.pause();
    }

    void resume() {
        resumed = true;
        if (showingVideo) video.resume();
        else frames.resume();
    }

    void clear() {
        generation.incrementAndGet();
        showFrames(RgbFrames.black(), Fit.Crop.FIT, 1);
    }

    void play(Library.Item item, Fit.Crop crop, int fps) {
        int gen = generation.incrementAndGet();
        io.execute(() -> {
            try {
                if (item.kind == Library.Kind.VIDEO) {
                    main.post(() -> {
                        if (gen != generation.get()) return;
                        showVideo(item, crop, fps);
                    });
                } else {
                    FrameSource source = Sources.open(item, fps);
                    main.post(() -> {
                        if (gen != generation.get()) return;
                        showFrames(source, crop, fps);
                    });
                }
            } catch (Exception e) {
                Log.e(TAG, "could not open " + item.title + ": " + e.getMessage());
            }
        });
    }

    void release() {
        generation.incrementAndGet();
        io.shutdownNow();
        frames.release();
        video.release();
        surface = null;
    }

    private void showFrames(FrameSource source, Fit.Crop crop, int fps) {
        video.detach();
        showingVideo = false;
        frames.setCrop(crop);
        frames.setSource(source, fps);
        if (surface != null) frames.attach(surface, width, height);
        if (resumed) frames.resume();
        else frames.pause();
    }

    private void showVideo(Library.Item item, Fit.Crop crop, int fps) {
        frames.detach();
        showingVideo = true;
        video.setCrop(crop);
        video.setFile(item.media(), fps);
        if (surface != null) video.attach(surface, width, height);
        if (resumed) video.resume();
        else video.pause();
    }
}
