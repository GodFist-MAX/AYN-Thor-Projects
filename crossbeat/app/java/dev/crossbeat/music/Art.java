package dev.crossbeat.music;

import android.graphics.Bitmap;
import android.graphics.ImageDecoder;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.util.LruCache;
import android.util.Size;

import dev.crossbeat.core.Track;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Loads covers off the main thread and keeps the recent ones. A song without one gets a drawn cover. */
class Art {
    interface Ready {
        void ready(Bitmap b);
    }

    /** Everything Now Playing shows for one cover. */
    static final class Large {
        final Bitmap art, backdrop;
        final Tone tone;
        /** It's a small or a drawn one, in place of a picture that hasn't loaded. */
        final boolean standIn;

        Large(Bitmap art, Bitmap backdrop, Tone tone, boolean standIn) {
            this.art = art;
            this.backdrop = backdrop;
            this.tone = tone;
            this.standIn = standIn;
        }
    }

    interface LargeReady {
        void ready(Large l);
    }

    /** A cover for a list. */
    private static final class Small {
        final Bitmap art;
        final boolean standIn;
        /** It's time to ask for the real one again. */
        boolean due;

        Small(Bitmap art, boolean standIn) {
            this.art = art;
            this.standIn = standIn;
        }
    }

    /** How long a picture that didn't load is left alone. */
    static final long AGAIN = 60_000;
    /** How long the next full cover may take before a stand-in comes first, so the one before doesn't stay for long. */
    static final long SOON = 600;
    private static final int SMALL = 176, TILE = 360, FULL = 1200;
    private static final int MAX_BYTES = 8 * 1024 * 1024;

    private final App app;
    private final LruCache<String, Small> memory = new LruCache<String, Small>(64 * 1024 * 1024) {
        @Override
        protected int sizeOf(String key, Small s) {
            return s.art.getAllocationByteCount();
        }
    };
    private final Map<String, List<Ready>> waiting = new HashMap<>();
    private Large large;
    /** The song of the latest call for a large one. */
    private volatile String largeKey = "";
    private boolean largeLoading;
    private final Runnable again;

    Art(App app) {
        this.app = app;
        again = () -> {
            // While no screen is open, the next one that opens asks.
            if (app.front() != null) app.playback.showCovers();
        };
    }

    /**
     * The cover for a list, right away when it's in memory; else null, and ready hears about it later. A drawn one can
     * be followed by the real one.
     */
    Bitmap small(Track t, Ready ready) {
        return get(t, SMALL, ready);
    }

    Bitmap tile(Track t, Ready ready) {
        return get(t, TILE, ready);
    }

    private Bitmap get(Track t, int size, Ready ready) {
        return get(t.key() + "@" + size, t.mediaStoreId() >= 0 ? Library.uri(t) : null, t.artworkUrl, seed(t), size, ready);
    }

    /** A picture from an address, such as a playlist's, with a drawn one until then and when it fails. */
    Bitmap picture(String url, String seed, Ready ready) {
        return get("url:" + (url == null ? seed : url), null, url, seed, SMALL, ready);
    }

    /** Songs from the same album share a drawn cover. */
    private static String seed(Track t) {
        return t.album.isEmpty() || t.album.equals(Library.UNKNOWN_ALBUM) ? t.artist + t.title : t.artist + t.album;
    }

    private Bitmap get(String key, Uri song, String url, String seed, int size, Ready ready) {
        Small known = memory.get(key);
        Bitmap now = known == null ? null : known.art;
        if (known != null && !known.due) return now;
        List<Ready> others = waiting.get(key);
        if (others != null) {
            others.add(ready);
            return now;
        }
        others = new ArrayList<>();
        others.add(ready);
        waiting.put(key, others);
        (url == null ? app.pictures : app.downloads).execute(() -> {
            Bitmap found = song != null ? thumbnail(song, size) : null;
            if (found == null && url != null) found = remote(url, size);
            boolean failed = found == null && url != null;
            Bitmap done = found != null ? found : now != null ? now : draw(seed, size);
            app.main.post(() -> {
                memory.put(key, new Small(done, failed));
                if (failed) missed();
                List<Ready> all = waiting.remove(key);
                if (all != null && done != now) for (Ready r : all) r.ready(done);
            });
        });
        return now;
    }

    /** What didn't load is asked for again by the next that wants to show it. */
    void retry() {
        for (Small s : memory.snapshot().values()) s.due = s.standIn;
    }

    private void missed() {
        app.main.removeCallbacks(again);
        app.main.postDelayed(again, AGAIN);
    }

    Bitmap draw(String seed, int size) {
        return Cover.draw(seed, size);
    }

    private Bitmap thumbnail(Uri song, int size) {
        try {
            return app.getContentResolver().loadThumbnail(song, new Size(size, size), null);
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    /**
     * The full cover with its backdrop and colors. The latest call wins. A stand-in comes first when it takes long.
     * When the picture didn't load and it stays with that, the next call asks for it again.
     */
    void large(Track t, LargeReady ready) {
        String key = t.key() + "|" + t.artworkUrl;
        boolean same = key.equals(largeKey);
        Large now = same ? large : null;
        if (now != null) ready.ready(now);
        if (same && (largeLoading || !now.standIn)) return;
        largeKey = key;
        large = now;
        largeLoading = true;
        app.covers.execute(() -> {
            if (!key.equals(largeKey)) return;
            Bitmap art = null;
            if (t.mediaStoreId() >= 0) {
                art = embedded(Library.uri(t));
                if (art == null) art = thumbnail(Library.uri(t), FULL);
            }
            if (art == null && t.artworkUrl != null) art = remote(t.artworkUrl, FULL);
            boolean failed = art == null && t.artworkUrl != null;
            Large l = !failed ? of(art != null ? art : draw(seed(t), 900), false) : now != null ? now : standIn(t);
            app.main.post(() -> {
                if (!key.equals(largeKey)) return;
                large = l;
                largeLoading = false;
                if (failed) missed();
                if (l != now) ready.ready(l);
            });
        });
        if (now == null) app.main.postDelayed(() -> {
            if (!key.equals(largeKey) || !largeLoading) return;
            app.pictures.execute(() -> {
                Large l = standIn(t);
                app.main.post(() -> {
                    if (key.equals(largeKey) && largeLoading) ready.ready(l);
                });
            });
        }, SOON);
    }

    /** The cover from the lists, or a drawn one when they have none either. */
    private Large standIn(Track t) {
        Small s = memory.get(t.key() + "@" + SMALL);
        return of(s != null && !s.standIn ? s.art : draw(seed(t), 900), true);
    }

    /** The backdrop in the brand's colors, for when nothing plays. */
    static Bitmap plain() {
        int w = 480, h = 270, n = 64;
        int[] glow = new int[n * n];
        for (int i = 0; i < glow.length; i++) {
            float x = i % n / (float) n, y = i / n / (float) n;
            glow[i] = Contrast.mix(Contrast.mix(0xFF0B0D16, 0xFFFF7A52, Math.max(0, 0.5f - (float) Math.hypot(x - 0.2, y - 0.15))),
                    0xFF5A4BE0, Math.max(0, 0.55f - (float) Math.hypot(x - 0.85, y - 0.8)));
        }
        return Bitmap.createBitmap(Backdrop.render(glow, n, n, w, h), w, h, Bitmap.Config.ARGB_8888);
    }

    Large of(Bitmap art, boolean standIn) {
        Bitmap b = art.getConfig() == Bitmap.Config.HARDWARE ? art.copy(Bitmap.Config.ARGB_8888, false) : art;
        Bitmap tiny = Bitmap.createScaledBitmap(b, 48, 48, true);
        int[] few = new int[48 * 48];
        tiny.getPixels(few, 0, 48, 0, 0, 48, 48);
        int w = 480, h = 270, side = 240;
        Bitmap mid = Bitmap.createScaledBitmap(b, side, side, true);
        int[] many = new int[side * side];
        mid.getPixels(many, 0, side, 0, 0, side, side);
        Bitmap backdrop = Bitmap.createBitmap(Backdrop.render(many, side, side, w, h), w, h, Bitmap.Config.ARGB_8888);
        return new Large(art, backdrop, Tone.of(few), standIn);
    }

    /** The picture inside the file: larger than Android's thumbnails. */
    private Bitmap embedded(Uri song) {
        try (MediaMetadataRetriever r = new MediaMetadataRetriever()) {
            r.setDataSource(app, song);
            byte[] data = r.getEmbeddedPicture();
            return data == null || data.length > MAX_BYTES * 2 ? null : decode(data, FULL);
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    /** A picture from an https or content address that YouTube or an extension gave. */
    Bitmap remote(String address, int size) {
        Uri u = Uri.parse(address);
        try {
            if ("content".equals(u.getScheme())) {
                return decode(app.extensionFiles.open(u, 6, file -> {
                    try (InputStream in = file.createInputStream()) {
                        return read(in);
                    }
                }), size);
            }
            if (!"https".equals(u.getScheme())) return null;
            HttpURLConnection c = (HttpURLConnection) new URL(address).openConnection();
            c.setConnectTimeout(8000);
            c.setReadTimeout(8000);
            try (InputStream in = c.getInputStream()) {
                String type = c.getContentType();
                return c.getResponseCode() == 200 && type != null && type.startsWith("image/") ? decode(read(in), size) : null;
            } finally {
                c.disconnect();
            }
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    private static byte[] read(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[16 * 1024];
        for (int n; (n = in.read(buffer)) > 0; ) {
            out.write(buffer, 0, n);
            if (out.size() > MAX_BYTES) throw new IOException("picture too large");
        }
        return out.toByteArray();
    }

    /** Never larger than size on its short side, whatever the file claims to be. */
    private static Bitmap decode(byte[] data, int size) throws IOException {
        return ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(data)), (decoder, info, source) -> {
            int w = info.getSize().getWidth(), h = info.getSize().getHeight();
            float scale = Math.min(1, Math.max((float) size / Math.min(w, h), 0));
            if (Math.max(w, h) * scale > size * 3f) scale = size * 3f / Math.max(w, h);
            if (scale < 1) decoder.setTargetSize(Math.max(1, Math.round(w * scale)), Math.max(1, Math.round(h * scale)));
            decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
        });
    }
}
