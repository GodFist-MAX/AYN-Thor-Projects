package dev.anideck.app;

import dev.anideck.app.cast.MediaServer;
import dev.anideck.app.ext.Host;

import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import okhttp3.HttpUrl;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;
import okio.BufferedSource;

/**
 * A source's stream passed through to a TV that casts it. Requests go out with the headers the player uses, and
 * playlists are rewritten so their segments, keys and renditions come through here too. With separate audio
 * playlists (Re:ANIME), a master playlist written here joins them to the video.
 */
final class StreamProxy implements MediaServer.Handler {
    private static final Pattern URI = Pattern.compile("URI=\"([^\"]+)\"");
    private static final Set<String> MEDIA = Set.of("ts", "m4s", "mp4", "m4v", "m4a", "aac", "mp3", "vtt", "webvtt", "key", "m3u8", "cmfv", "cmfa", "mkv", "webm");
    private static final String HLS = "application/vnd.apple.mpegurl";

    private final Map<String, String> headers = new LinkedHashMap<>();
    private final Map<String, String> urls = new ConcurrentHashMap<>();
    private final AtomicInteger next = new AtomicInteger();
    private volatile byte[] master;

    StreamProxy(JSONObject hs) {
        if (hs != null) for (Iterator<String> it = hs.keys(); it.hasNext(); ) {
            String k = it.next();
            headers.put(k, hs.optString(k));
        }
    }

    /** Where url is served, relative to the proxy's own address. */
    String path(String url, String ext) {
        String id = "p" + next.getAndIncrement();
        urls.put(id, url);
        return id + "." + ext;
    }

    String path(String url) {
        return path(url, ext(url, "bin"));
    }

    void setMaster(String text) {
        master = text.getBytes(StandardCharsets.UTF_8);
    }

    /** A playlist's text, through the same headers (for the master and the segment format). */
    String fetchText(String url) throws IOException {
        try (Response r = Host.getClient().newCall(request(url, null, false)).execute()) {
            if (!r.isSuccessful() || r.body() == null) throw new IOException("The video server answered " + r.code());
            return r.body().string();
        }
    }

    @Override public void serve(MediaServer.Exchange x, String rest) throws IOException {
        if (rest.equals("master.m3u8") && master != null) {
            x.send(200, HLS, master.length, null, new ByteArrayInputStream(master));
            return;
        }
        int dot = rest.indexOf('.');
        String id = dot < 0 ? rest : rest.substring(0, dot), asked = dot < 0 ? "" : rest.substring(dot + 1);
        String url = urls.get(id);
        if (url == null) {
            x.send(404, "text/plain", 0, null, null);
            return;
        }
        try (Response r = Host.getClient().newCall(request(url, x.header("range"), x.isHead())).execute()) {
            ResponseBody body = r.body();
            String type = r.header("Content-Type", "");
            type = type == null ? "" : type.toLowerCase(Locale.ROOT);
            boolean playlist = type.contains("mpegurl") || asked.equals("m3u8");
            if (!playlist && body != null && !x.isHead()) {
                BufferedSource src = body.source();
                if (src.request(7)) playlist = src.getBuffer().snapshot(7).utf8().equals("#EXTM3U");
            }
            if (playlist && body != null && r.isSuccessful()) {
                byte[] b = rewrite(body.string(), r.request().url().toString()).getBytes(StandardCharsets.UTF_8);
                x.send(200, HLS, b.length, null, new ByteArrayInputStream(b));
                return;
            }
            Map<String, String> h = new LinkedHashMap<>();
            for (String k : new String[] {"Content-Range", "Accept-Ranges"}) {
                String v = r.header(k);
                if (v != null) h.put(k, v);
            }
            // Some CDNs label TS segments as images; the TV's player goes by the type.
            if (type.isEmpty() || type.startsWith("image/") || type.startsWith("text/html") || type.contains("octet-stream")) {
                type = typeFor(asked);
            }
            long len = body == null ? 0 : body.contentLength();
            x.send(r.code(), type, len, h, body == null ? null : body.byteStream());
        }
    }

    private Request request(String url, String range, boolean head) {
        Request.Builder rb = new Request.Builder().url(url);
        for (Map.Entry<String, String> e : headers.entrySet()) {
            try {
                rb.header(e.getKey(), e.getValue());
            } catch (IllegalArgumentException ignored) {
            }
        }
        if (range != null) rb.header("Range", range);
        // Byte counts must match what the TV asked for, so no transparent gzip.
        rb.header("Accept-Encoding", "identity");
        if (head) rb.head();
        return rb.build();
    }

    /** Every address in the playlist pointed back here. Segments get a media extension, variants .m3u8. */
    private String rewrite(String text, String base) {
        boolean variants = text.contains("#EXT-X-STREAM-INF");
        StringBuilder o = new StringBuilder();
        for (String line : text.split("\r?\n")) {
            String l = line.trim();
            if (l.isEmpty()) {
                o.append('\n');
                continue;
            }
            if (l.startsWith("#")) {
                Matcher m = URI.matcher(line);
                StringBuffer sb = new StringBuffer();
                while (m.find()) {
                    String abs = resolve(base, m.group(1));
                    String ext = l.startsWith("#EXT-X-KEY") || l.startsWith("#EXT-X-SESSION-KEY") ? "key"
                            : l.startsWith("#EXT-X-MAP") ? ext(abs, "mp4") : "m3u8";
                    m.appendReplacement(sb, Matcher.quoteReplacement("URI=\"" + path(abs, ext) + "\""));
                }
                m.appendTail(sb);
                o.append(sb).append('\n');
            } else {
                String abs = resolve(base, l);
                o.append(path(abs, variants ? "m3u8" : ext(abs, "ts"))).append('\n');
            }
        }
        return o.toString();
    }

    static String resolve(String base, String ref) {
        HttpUrl b = HttpUrl.parse(base);
        HttpUrl r = b == null ? null : b.resolve(ref);
        return r == null ? ref : r.toString();
    }

    /** The address's extension when it's a media one, else fallback. */
    static String ext(String url, String fallback) {
        HttpUrl u = HttpUrl.parse(url);
        String p = u == null ? url : u.encodedPath();
        int slash = p.lastIndexOf('/'), dot = p.lastIndexOf('.');
        String e = dot > slash ? p.substring(dot + 1).toLowerCase(Locale.ROOT) : "";
        return MEDIA.contains(e) ? e : fallback;
    }

    private static String typeFor(String ext) {
        switch (ext) {
            case "ts": return "video/mp2t";
            case "m4s":
            case "mp4":
            case "m4v": return "video/mp4";
            case "m4a": return "audio/mp4";
            case "aac": return "audio/aac";
            case "mp3": return "audio/mpeg";
            case "vtt":
            case "webvtt": return "text/vtt";
            case "mkv":
            case "webm": return "video/webm";
            default: return "application/octet-stream";
        }
    }
}
