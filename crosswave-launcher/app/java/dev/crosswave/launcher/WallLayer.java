package dev.crosswave.launcher;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.ImageDecoder;
import android.graphics.drawable.AnimatedImageDrawable;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.media.AudioAttributes;
import android.media.MediaMetadataRetriever;
import android.media.MediaPlayer;
import android.util.Log;
import android.view.Gravity;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;

import java.io.File;
import java.io.IOException;
import java.util.Locale;

/**
 * A theme's moving wallpaper drawn natively behind a screen's page: a muted, looping video on a SurfaceView
 * (composited by the system, as a video player's is), or an animated GIF. The page's WebView then only draws
 * the menu over it, transparent where the wallpaper shows. Decoded inside the two WebViews, these kept both
 * pages drawing nonstop through the graphics threads the screens share, and a frame that stalled there left
 * the bottom screen unable to take a key for 5 seconds (bug bfca4c050, GitHub #4).
 */
final class WallLayer {
    private static final int MATCH = FrameLayout.LayoutParams.MATCH_PARENT;

    private final Activity act;
    private final FrameLayout root;
    private SurfaceView surface;
    /** The image, or a video's first picture: that lies over the video until it draws, or every new surface would be black. */
    private ImageView image;
    private MediaPlayer player;
    private File file;
    private boolean video, paused, prepared;
    private int vw, vh;
    /** The page drops its transparent background when this layer can no longer draw (a video that failed). */
    private Runnable onInactive;
    private final View.OnLayoutChangeListener fitWait = this::onFitLayout;

    private void onFitLayout(View v, int left, int top, int right, int bottom, int ol, int ot, int oright, int ob) {
        if (right - left > 0 && bottom - top > 0) {
            root.removeOnLayoutChangeListener(fitWait);
            fit();
        }
    }

    WallLayer(Activity act, FrameLayout root) {
        this.act = act;
        this.root = root;
    }

    void whenInactive(Runnable r) {
        onInactive = r;
    }

    /** A theme's video or GIF wallpaper this layer can draw, or null (a still, a missing file, or a theme inside the app). */
    static File file(String themeId, String rel) {
        if (rel == null || !(isVideo(rel) || rel.toLowerCase(Locale.ROOT).endsWith(".gif"))) return null;
        return App.I.themes.wallFile(themeId, rel);
    }

    static boolean isVideo(String rel) {
        String r = rel == null ? "" : rel.toLowerCase(Locale.ROOT);
        return r.endsWith(".mp4") || r.endsWith(".webm") || r.endsWith(".mov") || r.endsWith(".mkv");
    }

    boolean active() {
        return file != null;
    }

    /** Shows f behind the page (a video, or else an animated image); null takes it away. Main thread. */
    void show(File f, boolean isVideo) {
        if (f != null && f.equals(file) && isVideo == video) return;
        clear();
        if (f == null) return;
        file = f;
        video = isVideo;
        if (isVideo) startVideo();
        startImage();
    }

    /**
     * Leaves only a video's first picture, while the page isn't drawn yet in a new window, and before its window goes: the
     * video is gone from that one at once.
     */
    void hold(boolean on) {
        if (surface != null) surface.setVisibility(on ? View.INVISIBLE : View.VISIBLE);
    }

    void pause() {
        paused = true;
        if (player != null && prepared) {
            try {
                player.pause();
            } catch (IllegalStateException ignored) {
            }
        }
        Drawable d = image != null ? image.getDrawable() : null;
        if (d instanceof AnimatedImageDrawable) ((AnimatedImageDrawable) d).stop();
    }

    void resume() {
        paused = false;
        if (player != null && prepared) {
            try {
                player.start();
            } catch (IllegalStateException ignored) {
            }
        }
        Drawable d = image != null ? image.getDrawable() : null;
        if (d instanceof AnimatedImageDrawable) ((AnimatedImageDrawable) d).start();
    }

    void clear() {
        root.removeOnLayoutChangeListener(fitWait);
        releasePlayer();
        if (surface != null) {
            root.removeView(surface);
            surface = null;
        }
        if (image != null) {
            Drawable d = image.getDrawable();
            if (d instanceof AnimatedImageDrawable) ((AnimatedImageDrawable) d).stop();
            root.removeView(image);
            image = null;
        }
        file = null;
        vw = vh = 0;
    }

    private void startVideo() {
        SurfaceView sv = new SurfaceView(act);
        surface = sv;
        sv.getHolder().addCallback(new SurfaceHolder.Callback() {
            @Override
            public void surfaceCreated(SurfaceHolder h) {
                if (surface == sv) play(h);
            }

            @Override
            public void surfaceChanged(SurfaceHolder h, int format, int w, int ht) {
            }

            @Override
            public void surfaceDestroyed(SurfaceHolder h) {
                if (surface != sv) return;
                releasePlayer();
                if (image != null) image.setVisibility(View.VISIBLE);
            }
        });
        root.addView(sv, 0, new FrameLayout.LayoutParams(MATCH, MATCH, Gravity.CENTER));
    }

    private void play(SurfaceHolder h) {
        releasePlayer();
        MediaPlayer p = new MediaPlayer();
        player = p;
        try {
            p.setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_UNKNOWN)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE).build());
            p.setDataSource(file.getPath());
            p.setSurface(h.getSurface());
            p.setLooping(true);
            p.setVolume(0f, 0f);
            p.setOnVideoSizeChangedListener((mp, w, ht) -> {
                vw = w;
                vh = ht;
                fit();
            });
            p.setOnPreparedListener(mp -> {
                if (player != mp) return;
                prepared = true;
                if (!paused) mp.start();
            });
            p.setOnInfoListener((mp, what, extra) -> {
                // The video's picture is only on its way to the screen by now, so the one over it goes a few frames later.
                if (what == MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START) root.postDelayed(() -> {
                    if (player == mp) image.setVisibility(View.INVISIBLE);
                }, 100);
                return true;
            });
            p.setOnErrorListener((mp, what, extra) -> {
                if (player == mp) {
                    String msg = "wallpaper video failed (" + what + "/" + extra + "): " + file;
                    root.post(() -> failed(msg));
                }
                return true;
            });
            p.prepareAsync();
        } catch (Exception e) {
            failed("wallpaper video: " + e);
        }
    }

    /** Drops the layer so the page is opaque again instead of a transparent WebView over black. */
    private void failed(String why) {
        Log.w(App.TAG, why);
        clear();
        if (onInactive != null) onInactive.run();
    }

    /** Covers the screen like CSS object-fit: cover, centered; the SurfaceView's overflow is cropped to the window. */
    private void fit() {
        SurfaceView sv = surface;
        if (sv == null || vw <= 0 || vh <= 0) return;
        int w = root.getWidth(), h = root.getHeight();
        if (w <= 0 || h <= 0) {
            root.removeOnLayoutChangeListener(fitWait);
            if (root.isAttachedToWindow()) root.addOnLayoutChangeListener(fitWait);
            return;
        }
        root.removeOnLayoutChangeListener(fitWait);
        float s = Math.max((float) w / vw, (float) h / vh);
        sv.setLayoutParams(new FrameLayout.LayoutParams(Math.round(vw * s), Math.round(vh * s), Gravity.CENTER));
    }

    private void releasePlayer() {
        MediaPlayer p = player;
        player = null;
        prepared = false;
        if (p == null) return;
        try {
            p.release();
        } catch (Exception ignored) {
        }
    }

    private void startImage() {
        ImageView iv = new ImageView(act);
        iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        image = iv;
        boolean first = video;
        root.addView(iv, first ? 1 : 0, new FrameLayout.LayoutParams(MATCH, MATCH));
        File f = file;
        App.I.io.execute(() -> {
            Drawable d;
            try {
                d = first ? firstPicture(f) : ImageDecoder.decodeDrawable(ImageDecoder.createSource(f));
            } catch (Exception e) {
                Log.w(App.TAG, "wallpaper image: " + e);
                return;
            }
            act.runOnUiThread(() -> {
                if (image != iv || !f.equals(file)) return;
                iv.setImageDrawable(d);
                if (d instanceof AnimatedImageDrawable) {
                    ((AnimatedImageDrawable) d).setRepeatCount(AnimatedImageDrawable.REPEAT_INFINITE);
                    if (!paused) ((AnimatedImageDrawable) d).start();
                }
            });
        });
    }

    private Drawable firstPicture(File f) throws IOException {
        try (MediaMetadataRetriever r = new MediaMetadataRetriever()) {
            r.setDataSource(f.getPath());
            Bitmap b = r.getScaledFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 960, 960);
            return b == null ? null : new BitmapDrawable(act.getResources(), b.copy(Bitmap.Config.HARDWARE, false));
        }
    }
}
