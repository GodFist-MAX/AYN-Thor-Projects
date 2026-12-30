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
final class Art {
    interface Ready {
        void ready(Bitmap b);
    }

    /** Everything Now Playing shows for one cover. */
    static final class Large {
        final Bitmap art, backdrop;
        final Tone tone;

        Large(Bitmap art, Bitmap backdrop, Tone tone) {
            this.art = art;
            this.backdrop = backdrop;
            this.tone = tone;
        }
    }

    interface LargeReady {
        void ready(Large l);
    }

    private static final int SMALL = 176, TILE = 360, FULL = 1200;
    private static final int MAX_BYTES = 8 * 1024 * 1024;

    private final App app;
    private final LruCache<String, Bitmap> memory = new LruCache<String, Bitmap>(64 * 1024 * 1024) {
        @Override
        protected int sizeOf(String key, Bitmap b) {
            return b.getAllocationByteCount();
        }
    };
    private final Map<String, List<Ready>> waiting = new HashMap<>();
    private Large large;
    private volatile String largeKey = "";

    Art(App app) {
        this.app = app;
    }

    /** The cover for a list, right away when it's in memory; else null, and ready hears about it later. */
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
        Bitmap b = memory.get(key);
        if (b != null) return b;
        List<Ready> others = waiting.get(key);
        if (others != null) {
            others.add(ready);
            return null;
        }
        others = new ArrayList<>();
        others.add(ready);
        waiting.put(key, others);
        app.pictures.execute(() -> {
            Bitmap found = song != null ? thumbnail(song, size) : null;
            if (found == null && url != null) found = remote(url, size);
            Bitmap done = found != null ? found : Cover.draw(seed, size);
            app.main.post(() -> {
                memory.put(key, done);
                List<Ready> all = waiting.remove(key);
                if (all != null) for (Ready r : all) r.ready(done);
            });
        });
        return null;
    }

    private Bitmap thumbnail(Uri song, int size) {
        try {
            return app.getContentResolver().loadThumbnail(song, new Size(size, size), null);
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    /** The full cover with its backdrop and colors. The latest call wins. */
    void large(Track t, LargeReady ready) {
        String key = t.key() + "|" + t.artworkUrl;
        if (key.equals(largeKey) && large != null) {
            ready.ready(large);
            return;
        }
        largeKey = key;
        app.covers.execute(() -> {
            if (!key.equals(largeKey)) return;
            Bitmap art = null;
            if (t.mediaStoreId() >= 0) {
                art = embedded(Library.uri(t));
                if (art == null) art = thumbnail(Library.uri(t), FULL);
            }
            if (art == null && t.artworkUrl != null) art = remote(t.artworkUrl, FULL);
            Large l = of(art != null ? art : Cover.draw(seed(t), 900));
            app.main.post(() -> {
                if (!key.equals(largeKey)) return;
                large = l;
                ready.ready(l);
            });
        });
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

    static Large of(Bitmap art) {
        Bitmap b = art.getConfig() == Bitmap.Config.HARDWARE ? art.copy(Bitmap.Config.ARGB_8888, false) : art;
        Bitmap tiny = Bitmap.createScaledBitmap(b, 48, 48, true);
        int[] few = new int[48 * 48];
        tiny.getPixels(few, 0, 48, 0, 0, 48, 48);
        int w = 480, h = 270, side = 240;
        Bitmap mid = Bitmap.createScaledBitmap(b, side, side, true);
        int[] many = new int[side * side];
        mid.getPixels(many, 0, side, 0, 0, side, side);
        Bitmap backdrop = Bitmap.createBitmap(Backdrop.render(many, side, side, w, h), w, h, Bitmap.Config.ARGB_8888);
        return new Large(art, backdrop, Tone.of(few));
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
    private Bitmap remote(String address, int size) {
        Uri u = Uri.parse(address);
        try {
            if ("content".equals(u.getScheme())) {
                try (InputStream in = app.getContentResolver().openInputStream(u)) {
                    return in == null ? null : decode(read(in), size);
                }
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
