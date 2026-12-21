package dev.anideck.app;

import android.content.Context;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.util.Log;

import dev.anideck.app.cast.CastDevice;
import dev.anideck.app.cast.CastSession;
import dev.anideck.app.cast.Discovery;
import dev.anideck.app.cast.MediaServer;
import dev.anideck.app.cast.MkvSubs;
import dev.anideck.app.cast.Vtt;
import dev.anideck.app.ext.Host;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;

import okhttp3.Request;
import okhttp3.Response;

/**
 * Casting from the player to a TV on the same Wi-Fi: the TVs found, the session, and what the TV reads from the
 * Thor while it plays. A download is served as its file; a stream goes through {@link StreamProxy}. Subtitles go as
 * WebVTT, from the files kept beside a download, the text tracks inside its MKV, or the source's own files.
 */
final class Casting implements CastSession.Listener {
    interface Owner {
        /** The TVs found or the session's state changed (main thread). */
        void castChanged();

        /** The session is over at at of length seconds; why is null when it was stopped here (main thread). */
        void castEnded(String why, double at, double length);
    }

    /** What the TV gets for one episode, and the addresses serving it until the next one replaces them. */
    static final class Built {
        final CastSession.Media media = new CastSession.Media();
        final List<String> urls = new ArrayList<>();
        final List<String> trackNames = new ArrayList<>();
    }

    /** The one casting now, for the notification's Stop button. */
    private static volatile Casting active;

    private final Context app;
    private final Owner owner;
    private final Discovery discovery;
    private List<CastDevice> devices = new ArrayList<>();
    private CastSession session;
    private List<String> served = new ArrayList<>(), names = new ArrayList<>();

    Casting(Context c, Owner owner) {
        app = c.getApplicationContext();
        this.owner = owner;
        discovery = new Discovery(app);
    }

    void scan() {
        discovery.start(list -> {
            devices = list;
            owner.castChanged();
        });
    }

    void stopScan() {
        discovery.stop();
    }

    CastDevice device(String id) {
        return discovery.find(id);
    }

    /** A TV at host:port, for tests through an adb tunnel. */
    void addDevice(String name, String host, int port) {
        discovery.add(new CastDevice("manual:" + host + ":" + port, name, "", host, port));
    }

    boolean on() {
        return session != null && !session.isOver();
    }

    CastSession session() {
        return session;
    }

    List<String> trackNames() {
        return names;
    }

    /** For the bottom screen: the TVs, and the session's TV, state and subtitle tracks. */
    JSONObject json() {
        JSONArray ds = new JSONArray();
        for (CastDevice d : devices) ds.put(App.obj("id", d.id, "name", d.name, "model", d.model));
        JSONObject o = App.obj("on", on(), "searching", discovery.searching(), "devices", ds);
        if (session != null) {
            App.put(o, "device", session.device.name);
            App.put(o, "deviceId", session.device.id);
            App.put(o, "state", session.state());
            App.put(o, "error", session.error());
        }
        return o;
    }

    /** Plays b on d, or on the TV already casting. */
    void start(CastDevice d, Built b) {
        if (on() && session.device.id.equals(d.id)) {
            load(b);
            return;
        }
        if (on()) session.end();
        release(served);
        served = b.urls;
        names = b.trackNames;
        session = CastSession.start(d, b.media, this);
        active = this;
        CastService.show(app, d.name, line(b));
    }

    /** The next episode on the same TV. */
    void load(Built b) {
        List<String> old = served;
        served = b.urls;
        names = b.trackNames;
        session.load(b.media);
        release(old);
        CastService.show(app, session.device.name, line(b));
    }

    void stop() {
        if (session != null) session.end();
    }

    /** Nothing ended up on a TV: the server and its locks go. */
    void idle() {
        if (!on()) MediaServer.get().clear();
    }

    static void stopActive() {
        Casting c = active;
        if (c != null) c.stop();
    }

    static boolean isActive() {
        Casting c = active;
        return c != null && c.on();
    }

    private static String line(Built b) {
        return b.media.subtitle.isEmpty() ? b.media.title : b.media.title + " · " + b.media.subtitle;
    }

    @Override public void changed(CastSession s) {
        if (s == session) owner.castChanged();
    }

    @Override public void ended(CastSession s, String why) {
        if (s != session) return;
        double at = s.position(), length = s.duration();
        session = null;
        release(served);
        served = new ArrayList<>();
        names = new ArrayList<>();
        MediaServer.get().clear();
        if (active == this) active = null;
        CastService.hide(app);
        owner.castEnded(why, at, length);
    }

    private static void release(List<String> urls) {
        for (String u : urls) MediaServer.get().remove(u);
    }

    // ---- what the TV reads (worker thread) ----

    private MediaServer server() throws IOException {
        MediaServer s = MediaServer.get();
        if (!s.start(app)) throw new IOException("Connect " + App.device() + " to Wi-Fi to cast");
        return s;
    }

    /** A downloaded episode: its file, its subtitles and its cover. wantSub: the track playing here, "" for the usual one, null for off. */
    Built download(JSONObject r, double at, String wantSub, File cover) throws IOException {
        MediaServer server = server();
        Built b = new Built();
        Uri uri = Downloads.get(app).uri(r);
        String file = App.str(r, "file").toLowerCase(Locale.ROOT);
        if (file.endsWith(".ts")) throw new IOException("TVs can't play this download's file type (.ts)");
        String ext = file.endsWith(".mp4") || file.endsWith(".m4v") ? "mp4" : file.endsWith(".webm") ? "webm" : "mkv";
        String type = "mp4".equals(ext) ? "video/mp4" : "video/webm";
        long size;
        try (ParcelFileDescriptor p = open(uri)) {
            size = p.getStatSize();
        }
        b.media.url = keep(b, server.addFile("episode." + ext, new MediaServer.Source() {
            @Override public long length() {
                return size;
            }

            @Override public String type() {
                return type;
            }

            @Override public InputStream open(long offset) throws IOException {
                ParcelFileDescriptor p = Casting.this.open(uri);
                FileInputStream in = new ParcelFileDescriptor.AutoCloseInputStream(p);
                in.getChannel().position(offset);
                return in;
            }
        }));
        b.media.type = type;
        if ("mkv".equals(ext)) b.media.altType = "video/mp4";
        List<String[]> tracks = new ArrayList<>(); // name, language, vtt
        JSONArray subs = r.optJSONArray("subs");
        for (int i = 0; subs != null && i < subs.length(); i++) {
            JSONObject o = subs.optJSONObject(i);
            String path = App.str(o, "path");
            if (path.isEmpty() || !new File(path).isFile()) continue;
            Mkv.TextTrack t = SubText.read(Files.readAllBytes(new File(path).toPath()));
            Vtt v = t == null ? null : vtt(t);
            if (v != null && !v.isEmpty()) tracks.add(new String[] {App.str(o, "name"), App.str(o, "lang"), v.toString()});
        }
        if (("mkv".equals(ext) || "webm".equals(ext)) && tracks.isEmpty()) {
            try (ParcelFileDescriptor p = open(uri); FileInputStream in = new FileInputStream(p.getFileDescriptor())) {
                for (MkvSubs.Track t : MkvSubs.read(in.getChannel())) {
                    if (t.vtt.isEmpty()) continue;
                    String name = t.name.isEmpty() ? languageName(t.language) : t.name;
                    tracks.add(new String[] {t.forced && !name.toLowerCase(Locale.ROOT).contains("forced") ? name + " - Forced" : name, t.language, t.vtt.toString()});
                }
            } catch (IOException | RuntimeException e) {
                Log.w(App.TAG, "cast: subtitles in the file: " + e);
            }
        }
        addTracks(server, b, tracks, wantSub);
        b.media.title = App.str(r, "show");
        b.media.subtitle = episodeLine(r.optDouble("ep"), App.str(r, "epTitle"));
        if (cover != null && cover.isFile()) b.media.image = keep(b, server.addFile("cover.jpg", fileSource(cover, "image/jpeg")));
        b.media.startAt = Math.max(0, at);
        return b;
    }

    /**
     * A stream: through the proxy with the player's headers. HLS stays HLS (separate audio joined in a master playlist);
     * anything else passes through as a file. DASH isn't cast.
     */
    Built stream(JSONObject s, boolean hls, boolean dash, String show, String episodeLine, File cover, String coverUrl,
                 double at, String wantSub) throws IOException {
        if (dash) throw new IOException("This server's videos can't be cast. Pick another server and try again");
        MediaServer server = server();
        Built b = new Built();
        StreamProxy p = new StreamProxy(s.optJSONObject("headers"));
        String base = keep(b, server.add("", p));
        String url = App.str(s, "url");
        JSONArray au = s.optJSONArray("audios");
        if (hls) {
            String text = p.fetchText(url);
            String video = url;
            if (au != null && au.length() > 0) {
                if (text.contains("#EXT-X-STREAM-INF")) {
                    video = bestVariant(text, url);
                    text = p.fetchText(video);
                }
                String want = App.I.prefs.getString("audioLang", "ja");
                int pick = 0;
                for (int i = 0; i < au.length(); i++) if (Hls.speaks(App.str(au.optJSONObject(i), "lang"), want)) {
                    pick = i;
                    break;
                }
                StringBuilder m = new StringBuilder("#EXTM3U\n#EXT-X-VERSION:4\n");
                for (int i = 0; i < au.length(); i++) {
                    JSONObject t = au.optJSONObject(i);
                    String aurl = App.str(t, "url");
                    if (aurl.isEmpty()) continue;
                    String atext = p.fetchText(aurl);
                    if (atext.contains("#EXT-X-STREAM-INF")) aurl = bestVariant(atext, aurl);
                    String label = App.str(t, "lang").isEmpty() ? "Audio " + (i + 1) : App.str(t, "lang");
                    String code = SubText.code(label);
                    if (code == null && Hls.speaks(label, "ja")) code = "ja";
                    m.append("#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID=\"aud\",NAME=\"").append(label.replace("\"", "'")).append('"');
                    if (code != null) m.append(",LANGUAGE=\"").append(bcp47(code)).append('"');
                    m.append(",DEFAULT=").append(i == pick ? "YES" : "NO").append(",AUTOSELECT=YES,URI=\"").append(p.path(aurl, "m3u8")).append("\"\n");
                }
                m.append("#EXT-X-STREAM-INF:BANDWIDTH=6000000,AUDIO=\"aud\"\n").append(p.path(video, "m3u8")).append('\n');
                p.setMaster(m.toString());
                b.media.url = base + "master.m3u8";
            } else {
                b.media.url = base + p.path(url, "m3u8");
                if (text.contains("#EXT-X-STREAM-INF")) text = p.fetchText(bestVariant(text, url));
            }
            b.media.type = "application/x-mpegURL";
            // The Default Media Receiver assumes TS segments; fMP4 ones have to be named.
            if (text.contains("#EXT-X-MAP")) b.media.extra = App.obj("hlsSegmentFormat", "fmp4", "hlsVideoSegmentFormat", "fmp4");
        } else {
            String ext = StreamProxy.ext(url, "mp4");
            b.media.url = base + p.path(url, ext);
            b.media.type = "mkv".equals(ext) || "webm".equals(ext) ? "video/webm" : "video/mp4";
            if ("mkv".equals(ext)) b.media.altType = "video/mp4";
        }
        List<String[]> tracks = new ArrayList<>();
        JSONArray st = s.optJSONArray("subtitles");
        for (int i = 0; st != null && i < st.length(); i++) {
            JSONObject o = st.optJSONObject(i);
            String surl = App.str(o, "url");
            if (surl.isEmpty()) continue;
            try {
                Mkv.TextTrack t = SubText.read(fetch(surl, s.optJSONObject("headers")));
                Vtt v = t == null ? null : vtt(t);
                if (v != null && !v.isEmpty()) tracks.add(new String[] {App.str(o, "lang"), App.str(o, "lang"), v.toString()});
            } catch (IOException e) {
                Log.w(App.TAG, "cast: subtitle " + surl + ": " + e.getMessage());
            }
        }
        addTracks(server, b, tracks, wantSub);
        b.media.title = show;
        b.media.subtitle = episodeLine;
        if (cover != null && cover.isFile()) b.media.image = keep(b, server.addFile("cover.jpg", fileSource(cover, "image/jpeg")));
        else if (coverUrl != null && coverUrl.startsWith("http")) b.media.image = coverUrl;
        b.media.startAt = Math.max(0, at);
        return b;
    }

    /** Serves each track as WebVTT and picks the one to show: the one playing here, else the usual pick by language. */
    private static void addTracks(MediaServer server, Built b, List<String[]> tracks, String wantSub) {
        List<String> labels = new ArrayList<>();
        for (int i = 0; i < tracks.size(); i++) {
            String[] t = tracks.get(i);
            String name = t[0].isEmpty() ? languageName(t[1]) : t[0];
            String url = keep(b, server.addText("subs" + (i + 1) + ".vtt", "text/vtt; charset=utf-8", t[2]));
            String code = SubText.code(t[1].isEmpty() ? name : t[1]);
            b.media.tracks.add(new CastSession.Track(i + 1, url, name, code == null ? "" : bcp47(code)));
            b.trackNames.add(name);
            labels.add(name.isEmpty() ? t[1] : name);
        }
        if (wantSub == null || tracks.isEmpty()) return;
        int pick = -1;
        if (!wantSub.isEmpty()) for (int i = 0; i < labels.size() && pick < 0; i++) if (labels.get(i).equalsIgnoreCase(wantSub)) pick = i;
        if (pick < 0) pick = SubText.pick(labels, App.I.prefs.getString("subLang", "en"));
        b.media.activeTrack = pick + 1;
    }

    private static String keep(Built b, String url) {
        b.urls.add(url);
        return url;
    }

    private ParcelFileDescriptor open(Uri uri) throws IOException {
        if ("file".equals(uri.getScheme())) return ParcelFileDescriptor.open(new File(uri.getPath()), ParcelFileDescriptor.MODE_READ_ONLY);
        ParcelFileDescriptor p = app.getContentResolver().openFileDescriptor(uri, "r");
        if (p == null) throw new IOException("The downloaded file is missing");
        return p;
    }

    private static MediaServer.Source fileSource(File f, String type) {
        return new MediaServer.Source() {
            @Override public long length() {
                return f.length();
            }

            @Override public String type() {
                return type;
            }

            @Override public InputStream open(long offset) throws IOException {
                FileInputStream in = new FileInputStream(f);
                in.getChannel().position(offset);
                return in;
            }
        };
    }

    private static byte[] fetch(String url, JSONObject hs) throws IOException {
        Request.Builder rb = new Request.Builder().url(url);
        if (hs != null) for (Iterator<String> it = hs.keys(); it.hasNext(); ) {
            String k = it.next();
            try {
                rb.header(k, hs.optString(k));
            } catch (IllegalArgumentException ignored) {
            }
        }
        try (Response r = Host.getClient().newCall(rb.build()).execute()) {
            if (!r.isSuccessful() || r.body() == null) throw new IOException("HTTP " + r.code());
            return r.body().bytes();
        }
    }

    /** The highest-bandwidth variant of a master playlist. */
    private static String bestVariant(String master, String base) {
        String[] lines = master.split("\r?\n");
        long best = -1;
        String pick = null;
        for (int i = 0; i < lines.length; i++) {
            String l = lines[i].trim();
            if (!l.startsWith("#EXT-X-STREAM-INF")) continue;
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("BANDWIDTH=(\\d+)").matcher(l);
            long bw = m.find() ? Long.parseLong(m.group(1)) : 0;
            for (int k = i + 1; k < lines.length; k++) {
                String u = lines[k].trim();
                if (u.isEmpty() || u.startsWith("#")) continue;
                if (bw > best) {
                    best = bw;
                    pick = u;
                }
                break;
            }
        }
        return pick == null ? base : StreamProxy.resolve(base, pick);
    }

    /** A Matroska-style text track (from SubText) as WebVTT. */
    static Vtt vtt(Mkv.TextTrack t) {
        Vtt v = new Vtt();
        boolean ass = t.codec != null && (t.codec.startsWith("S_TEXT/ASS") || t.codec.startsWith("S_TEXT/SSA"));
        Vtt.AssInfo info = ass ? Vtt.AssInfo.parse(t.header == null ? null : new String(t.header, StandardCharsets.UTF_8)) : null;
        for (Mkv.Cue c : t.cues) {
            String text = new String(c.data, StandardCharsets.UTF_8);
            long start = c.startUs / 1000, end = (c.startUs + c.durationUs) / 1000;
            if (ass) v.addAss(start, end, text, info);
            else v.add(start, end, Vtt.plain(text));
        }
        return v;
    }

    static String episodeLine(double ep, String title) {
        String name = VideoPlayer.cleanTitle(title);
        String n = "Episode " + VideoPlayer.numLabel(ep);
        return name.isEmpty() || name.equalsIgnoreCase(n) ? n : n + " · " + name;
    }

    /** "eng" → "en": the receiver wants BCP 47 tags. */
    static String bcp47(String code) {
        String c = code.toLowerCase(Locale.ROOT);
        if (c.length() != 3) return c;
        for (String two : Locale.getISOLanguages()) {
            try {
                if (new Locale(two).getISO3Language().equals(c)) return two;
            } catch (RuntimeException ignored) {
            }
        }
        return c;
    }

    private static String languageName(String code) {
        if (code == null || code.isEmpty() || "und".equals(code)) return "Subtitles";
        String name = Locale.forLanguageTag(bcp47(code)).getDisplayLanguage(Locale.ENGLISH);
        return name.isEmpty() ? code : name;
    }
}
