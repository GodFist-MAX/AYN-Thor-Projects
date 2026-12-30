package dev.thor.livewallpaper;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Movie;
import android.graphics.Paint;
import android.graphics.Rect;
import android.media.MediaMetadataRetriever;
import android.net.Uri;

import dev.thor.lkd.LkdClip;
import dev.thor.lkd.LkdDecoder;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Properties;
import java.util.UUID;

/** Wallpapers the picker imported. Files stay in app storage. Nothing here is shipped in the apk. */
public final class Library {
    public static final int MAX_BYTES = 48 * 1024 * 1024;
    private static final int MAX_EDGE = 1920;
    private static final int MAX_PIXELS = 12_000_000;

    public enum Kind {
        LKD,
        GIF,
        VIDEO,
        SEQUENCE,
        STILL
    }

    public static final class Item {
        public final String id;
        public final Kind kind;
        public final String title;
        /** The file name without its extension, with underscores as spaces. */
        public final String name;
        public final File root;
        public final int width;
        public final int height;
        public final int frames;
        public final int durationMs;

        Item(String id, Kind kind, String title, File root, int width, int height, int frames, int durationMs) {
            this.id = id;
            this.kind = kind;
            this.title = title;
            String plain = title.replaceFirst("(?i)\\.(lkd|gif|png|jpe?g|webp|mp4|m4v|webm|mkv)$", "")
                    .replace('_', ' ').trim();
            name = plain.isEmpty() ? title : plain;
            this.root = root;
            this.width = width;
            this.height = height;
            this.frames = frames;
            this.durationMs = durationMs;
        }

        public File media() {
            return switch (kind) {
                case LKD -> new File(root, "content.lkd");
                case GIF -> new File(root, "content.gif");
                case VIDEO -> new File(root, "content.vid");
                case STILL -> new File(root, "frame-000.png");
                case SEQUENCE -> root;
            };
        }

        public File frameFile(int index) {
            return new File(root, String.format(Locale.US, "frame-%03d.png", index));
        }

        public String label() {
            String size = width > 0 ? width + "×" + height : "";
            String count = frames > 1 ? frames + " frames" : "still";
            if (kind == Kind.VIDEO) count = "video";
            if (kind == Kind.GIF) count = "gif";
            return title + " · " + size + " · " + count;
        }

        /** Short text for the kind of file. */
        public String badge() {
            return switch (kind) {
                case LKD -> "LKD";
                case GIF -> "GIF";
                case VIDEO -> "VIDEO";
                case SEQUENCE -> frames + " PICTURES";
                case STILL -> "PICTURE";
            };
        }
    }

    private Library() {
    }

    public static List<Item> list(Context context) {
        File[] dirs = root(context).listFiles();
        List<Item> out = new ArrayList<>();
        if (dirs == null) return out;
        for (File dir : dirs) {
            Item item = read(dir);
            if (item != null) out.add(item);
        }
        Collections.sort(out, Comparator.comparing(a -> a.title.toLowerCase(Locale.ROOT)));
        return out;
    }

    public static Item find(Context context, String id) {
        if (id == null || id.isEmpty() || id.indexOf('/') >= 0 || id.indexOf('\\') >= 0 || id.contains("..")) {
            return null;
        }
        return read(new File(root(context), id));
    }

    public static void delete(Context context, String id) {
        Item item = find(context, id);
        if (item != null) deleteTree(item.root);
    }

    public static Item importUri(Context context, Uri uri, String displayName) throws IOException {
        File tmp = copyToTemp(context, context.getContentResolver().openInputStream(uri), safeTitle(displayName));
        try {
            return adopt(context, tmp, safeTitle(displayName));
        } finally {
            tmp.delete();
        }
    }

    public static Item importUrl(Context context, String raw) throws IOException {
        String current = raw == null ? "" : raw.trim();
        for (int hop = 0; hop < 4; hop++) {
            URI uri;
            try {
                uri = URI.create(current);
            } catch (IllegalArgumentException e) {
                throw new IOException("use an https link");
            }
            String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
            if (!"https".equals(scheme)) throw new IOException("use an https link");
            HttpURLConnection conn = (HttpURLConnection) uri.toURL().openConnection();
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(60000);
            conn.setInstanceFollowRedirects(false);
            conn.setRequestProperty("User-Agent", "ThorLiveWallpaper");
            try {
                int code = conn.getResponseCode();
                if (code >= 300 && code < 400) {
                    String next = conn.getHeaderField("Location");
                    if (next == null || next.isEmpty()) throw new IOException("the link redirected nowhere");
                    URI resolved = uri.resolve(next);
                    if (resolved.getScheme() == null || !"https".equalsIgnoreCase(resolved.getScheme())) {
                        throw new IOException("the link redirected off https");
                    }
                    current = resolved.toString();
                    continue;
                }
                if (code < 200 || code >= 300) throw new IOException("the link returned " + code);
                String name = uri.getPath() == null ? "" : uri.getPath();
                File tmp = copyToTemp(context, conn.getInputStream(), safeTitle(name));
                try {
                    return adopt(context, tmp, safeTitle(name));
                } finally {
                    tmp.delete();
                }
            } finally {
                conn.disconnect();
            }
        }
        throw new IOException("the link redirected too many times");
    }

    public static Item importImages(Context context, List<NamedStream> images) throws IOException {
        if (images == null || images.isEmpty()) throw new IOException("no pictures");
        File dir = newDir(context);
        try {
            int width = 0;
            int height = 0;
            int saved = 0;
            for (NamedStream image : images) {
                Bitmap bitmap;
                try (InputStream in = image.stream) {
                    bitmap = BitmapFactory.decodeStream(in);
                }
                if (bitmap == null) throw new IOException("could not read a picture");
                Bitmap fitted = fit(bitmap, width, height);
                if (fitted != bitmap) bitmap.recycle();
                if (saved == 0) {
                    width = fitted.getWidth();
                    height = fitted.getHeight();
                }
                long pixels = (long) width * height * (saved + 1);
                if (pixels > MAX_PIXELS) {
                    fitted.recycle();
                    throw new IOException("that sequence is too large");
                }
                File dest = new File(dir, String.format(Locale.US, "frame-%03d.png", saved));
                try (FileOutputStream out = new FileOutputStream(dest)) {
                    if (!fitted.compress(Bitmap.CompressFormat.PNG, 100, out)) {
                        throw new IOException("could not save a picture");
                    }
                }
                fitted.recycle();
                saved++;
            }
            Kind kind = saved == 1 ? Kind.STILL : Kind.SEQUENCE;
            String title = safeTitle(images.get(0).name);
            writeMeta(dir, kind, title, width, height, saved, 0);
            return read(dir);
        } catch (IOException e) {
            deleteTree(dir);
            throw e;
        }
    }

    public static final class NamedStream {
        public final String name;
        public final InputStream stream;

        public NamedStream(String name, InputStream stream) {
            this.name = name;
            this.stream = stream;
        }
    }

    private static Item adopt(Context context, File tmp, String title) throws IOException {
        byte[] head = head(tmp);
        if (isLkd(head)) return adoptLkd(context, tmp, title);
        if (isGif(head)) return adoptGif(context, tmp, title);
        if (isVideo(head)) return adoptVideo(context, tmp, title);
        if (isStillImage(head)) return adoptStill(context, tmp, title);
        throw new IOException("that file is not an .lkd, gif, picture, or video");
    }

    private static Item adoptLkd(Context context, File tmp, String title) throws IOException {
        byte[] data = readAll(tmp);
        LkdClip clip = LkdDecoder.decode(data);
        File dir = newDir(context);
        try {
            move(tmp, new File(dir, "content.lkd"));
            writeMeta(dir, Kind.LKD, title, clip.width, clip.height, clip.frameCount, 0);
            return read(dir);
        } catch (IOException e) {
            deleteTree(dir);
            throw e;
        }
    }

    private static Item adoptGif(Context context, File tmp, String title) throws IOException {
        byte[] data = readAll(tmp);
        Movie movie = Movie.decodeByteArray(data, 0, data.length);
        if (movie == null || movie.width() < 1 || movie.height() < 1) throw new IOException("could not read that gif");
        File dir = newDir(context);
        try {
            move(tmp, new File(dir, "content.gif"));
            writeMeta(dir, Kind.GIF, title, movie.width(), movie.height(), 0, Math.max(0, movie.duration()));
            return read(dir);
        } catch (IOException e) {
            deleteTree(dir);
            throw e;
        }
    }

    private static Item adoptVideo(Context context, File tmp, String title) throws IOException {
        int width = 0;
        int height = 0;
        try (MediaMetadataRetriever meta = new MediaMetadataRetriever()) {
            meta.setDataSource(tmp.getAbsolutePath());
            String w = meta.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH);
            String h = meta.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT);
            if (w == null || h == null) throw new IOException("that video has no picture track");
            width = Integer.parseInt(w);
            height = Integer.parseInt(h);
        } catch (IOException e) {
            throw e;
        } catch (Exception e) {
            throw new IOException("could not read that video");
        }
        File dir = newDir(context);
        try {
            move(tmp, new File(dir, "content.vid"));
            writeMeta(dir, Kind.VIDEO, title, width, height, 0, 0);
            return read(dir);
        } catch (IOException e) {
            deleteTree(dir);
            throw e;
        }
    }

    private static Item adoptStill(Context context, File tmp, String title) throws IOException {
        Bitmap bitmap = BitmapFactory.decodeFile(tmp.getAbsolutePath());
        if (bitmap == null) throw new IOException("could not read that picture");
        Bitmap fitted = fit(bitmap, 0, 0);
        if (fitted != bitmap) bitmap.recycle();
        File dir = newDir(context);
        try {
            try (FileOutputStream out = new FileOutputStream(new File(dir, "frame-000.png"))) {
                if (!fitted.compress(Bitmap.CompressFormat.PNG, 100, out)) throw new IOException("could not save that picture");
            }
            writeMeta(dir, Kind.STILL, title, fitted.getWidth(), fitted.getHeight(), 1, 0);
            fitted.recycle();
            return read(dir);
        } catch (IOException e) {
            fitted.recycle();
            deleteTree(dir);
            throw e;
        }
    }

    private static Bitmap fit(Bitmap bitmap, int forceW, int forceH) {
        int dw = bitmap.getWidth();
        int dh = bitmap.getHeight();
        if (forceW > 0 && forceH > 0) {
            dw = forceW;
            dh = forceH;
        } else if (dw > MAX_EDGE || dh > MAX_EDGE) {
            float scale = Math.min(MAX_EDGE / (float) dw, MAX_EDGE / (float) dh);
            dw = Math.max(1, Math.round(dw * scale));
            dh = Math.max(1, Math.round(dh * scale));
        }
        if (dw == bitmap.getWidth() && dh == bitmap.getHeight()) return bitmap;
        Bitmap out = Bitmap.createBitmap(dw, dh, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(out);
        Paint paint = new Paint();
        paint.setFilterBitmap(false);
        canvas.drawBitmap(bitmap, null, new Rect(0, 0, dw, dh), paint);
        return out;
    }

    private static Item read(File dir) {
        File meta = new File(dir, "meta.properties");
        if (!meta.isFile()) return null;
        Properties props = new Properties();
        try (FileInputStream in = new FileInputStream(meta)) {
            props.load(in);
            Kind kind = Kind.valueOf(props.getProperty("kind", ""));
            return new Item(
                    dir.getName(),
                    kind,
                    props.getProperty("title", dir.getName()),
                    dir,
                    parseInt(props.getProperty("width")),
                    parseInt(props.getProperty("height")),
                    parseInt(props.getProperty("frames")),
                    parseInt(props.getProperty("durationMs")));
        } catch (Exception e) {
            return null;
        }
    }

    private static void writeMeta(File dir, Kind kind, String title, int w, int h, int frames, int durationMs) throws IOException {
        Properties props = new Properties();
        props.setProperty("kind", kind.name());
        props.setProperty("title", title);
        props.setProperty("width", Integer.toString(w));
        props.setProperty("height", Integer.toString(h));
        props.setProperty("frames", Integer.toString(frames));
        props.setProperty("durationMs", Integer.toString(durationMs));
        try (FileOutputStream out = new FileOutputStream(new File(dir, "meta.properties"))) {
            props.store(out, "thor live wallpaper");
        }
    }

    private static File copyToTemp(Context context, InputStream in, String title) throws IOException {
        if (in == null) throw new IOException("empty file");
        File tmp = new File(root(context), "incoming-" + UUID.randomUUID());
        try (InputStream source = in; FileOutputStream out = new FileOutputStream(tmp)) {
            byte[] buf = new byte[16384];
            int n;
            int total = 0;
            while ((n = source.read(buf)) >= 0) {
                total += n;
                if (total > MAX_BYTES) throw new IOException("file is larger than 48 MB");
                out.write(buf, 0, n);
            }
        } catch (IOException e) {
            tmp.delete();
            throw e;
        }
        if (tmp.length() == 0) {
            tmp.delete();
            throw new IOException("empty file");
        }
        return tmp;
    }

    private static File newDir(Context context) throws IOException {
        File dir = new File(root(context), UUID.randomUUID().toString());
        if (!dir.mkdirs()) throw new IOException("could not save the wallpaper");
        return dir;
    }

    private static File root(Context context) {
        File dir = new File(context.getFilesDir(), "wallpapers");
        dir.mkdirs();
        return dir;
    }

    private static void move(File from, File to) throws IOException {
        if (from.renameTo(to)) return;
        try (FileInputStream in = new FileInputStream(from); FileOutputStream out = new FileOutputStream(to)) {
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) >= 0) out.write(buf, 0, n);
        }
        from.delete();
    }

    private static byte[] head(File file) throws IOException {
        byte[] buf = new byte[16];
        try (FileInputStream in = new FileInputStream(file)) {
            int n = in.read(buf);
            if (n < 16) {
                byte[] shortHead = new byte[Math.max(0, n)];
                if (n > 0) System.arraycopy(buf, 0, shortHead, 0, n);
                return shortHead;
            }
        }
        return buf;
    }

    static byte[] readAll(File file) throws IOException {
        if (file.length() > MAX_BYTES) throw new IOException("file is larger than 48 MB");
        byte[] data = new byte[(int) file.length()];
        try (FileInputStream in = new FileInputStream(file)) {
            int got = 0;
            while (got < data.length) {
                int n = in.read(data, got, data.length - got);
                if (n < 0) break;
                got += n;
            }
            if (got != data.length) throw new IOException("short read");
        }
        return data;
    }

    private static boolean isLkd(byte[] head) {
        return head.length >= 4 && head[0] == 'z' && head[1] == 'L' && head[2] == 'K' && head[3] == 'D';
    }

    private static boolean isGif(byte[] head) {
        return head.length >= 6 && head[0] == 'G' && head[1] == 'I' && head[2] == 'F' && head[3] == '8';
    }

    private static boolean isVideo(byte[] head) {
        if (head.length >= 4 && (head[0] & 0xFF) == 0x1A && (head[1] & 0xFF) == 0x45
                && (head[2] & 0xFF) == 0xDF && (head[3] & 0xFF) == 0xA3) {
            return true;
        }
        return head.length >= 8 && head[4] == 'f' && head[5] == 't' && head[6] == 'y' && head[7] == 'p';
    }

    private static boolean isStillImage(byte[] head) {
        if (head.length >= 8 && (head[0] & 0xFF) == 0x89 && head[1] == 'P' && head[2] == 'N' && head[3] == 'G') return true;
        if (head.length >= 3 && (head[0] & 0xFF) == 0xFF && (head[1] & 0xFF) == 0xD8) return true;
        return head.length >= 12 && head[0] == 'R' && head[1] == 'I' && head[2] == 'F' && head[3] == 'F'
                && head[8] == 'W' && head[9] == 'E' && head[10] == 'B' && head[11] == 'P';
    }

    private static String safeTitle(String name) {
        String base = name == null ? "" : name;
        int slash = Math.max(base.lastIndexOf('/'), base.lastIndexOf('\\'));
        if (slash >= 0) base = base.substring(slash + 1);
        base = base.replaceAll("[\\r\\n\\t]", " ").trim();
        if (base.isEmpty()) base = "wallpaper";
        if (base.length() > 80) base = base.substring(0, 80);
        return base;
    }

    private static int parseInt(String raw) {
        try {
            return Integer.parseInt(raw);
        } catch (Exception e) {
            return 0;
        }
    }

    private static void deleteTree(File file) {
        File[] kids = file.listFiles();
        if (kids != null) {
            for (File kid : kids) deleteTree(kid);
        }
        file.delete();
    }
}
