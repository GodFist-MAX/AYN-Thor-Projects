package dev.crosswave.launcher;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.util.Log;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.BiConsumer;
import java.util.function.Predicate;

import dev.crossbeat.core.Category;
import dev.crossbeat.core.Extension;
import dev.crossbeat.core.Extensions;
import dev.crossbeat.core.GoogleAccount;
import dev.crossbeat.core.MusicException;
import dev.crossbeat.core.Page;
import dev.crossbeat.core.PlayHistory;
import dev.crossbeat.core.Playlist;
import dev.crossbeat.core.Radio;
import dev.crossbeat.core.Song;
import dev.crossbeat.core.TikTokImport;
import dev.crossbeat.core.TikTokItem;
import dev.crossbeat.core.TikTokLink;
import dev.crossbeat.core.TikTokStore;
import dev.crossbeat.core.Track;
import dev.crossbeat.core.YouTube;
import dev.crossbeat.core.YouTubeVideo;
import dev.crosswave.launcher.LocalServer.Req;
import dev.crosswave.launcher.LocalServer.Resp;

/**
 * Everything in the Music section besides the songs on the device: videos liked on TikTok, the radio, YouTube, and
 * music extensions. The logic is the shared core's; this answers the pages under /api/tunes. An answer that didn't
 * work out is {"error": {code, message}}.
 */
final class Tunes {
    private static final ExecutorService POOL = Executors.newCachedThreadPool();
    private static final int RADIO_SONGS = 100, MAX_QUEUE = 5000, MAX_ITEMS = 200_000;
    /** A list grows by this many entries at a time, from at most so many pages. */
    private static final int ENOUGH = 150, MAX_PAGES = 4;
    private static final long SAME_NOTE_MS = 10 * 60_000;
    private static Tunes instance;
    private static String lastNote;
    private static long lastNoteAt;

    private final App app;
    private final TikTokStore store;
    private final PlayHistory history;
    private final YouTube youtube;
    private final Extensions extensions;
    final GoogleAccount account;
    /** The import or lookup that runs now, or the last one until the page has shown what came of it. */
    private volatile Job job;

    /** Work the pages follow while it runs, one at a time. */
    private static final class Job {
        final String kind;
        volatile long at, of;
        volatile int found;
        volatile boolean cancelled;
        /** Set once it's over: what came out, or an error. */
        volatile JSONObject result;

        Job(String kind) {
            this.kind = kind;
        }

        JSONObject json() {
            return Util.obj("kind", kind, "at", at, "of", of, "found", found, "running", result == null, "result", result);
        }
    }

    private Tunes(App app) {
        this.app = app;
        store = new TikTokStore(new File(app.getFilesDir(), "tiktok"));
        history = new PlayHistory(new File(app.getFilesDir(), "played.json"));
        account = new GoogleAccount(app);
        youtube = new YouTube(app, account);
        extensions = new Extensions(app);
    }

    static synchronized Tunes get() {
        if (instance == null) instance = new Tunes(App.I);
        return instance;
    }

    /** For work that may wait for the network or another app. */
    static void run(Runnable r) {
        POOL.execute(r);
    }

    /** A short note on the top screen. The same one doesn't come again and again. Main thread. */
    static void say(String text) {
        long now = System.currentTimeMillis();
        if (text.equals(lastNote) && now - lastNoteAt < SAME_NOTE_MS) return;
        lastNote = text;
        lastNoteAt = now;
        MainActivity top = App.I.top;
        if (top != null && App.I.topVisible) top.js("window.Tunes&&Tunes.say(" + JSONObject.quote(text) + ")");
        else Toast.makeText(App.I, text, Toast.LENGTH_LONG).show();
    }

    /** YouTube's player is about to cover the menu. Main thread. */
    static void watching() {
        MainActivity top = App.I.top;
        if (top != null) top.js("window.Tunes&&Tunes.watching()");
    }

    /** The rows on the top screen are out of date. */
    private void changed() {
        MainActivity top = app.top;
        if (top != null) top.js("window.Tunes&&Tunes.update()");
    }

    // ---------- for the player ----------

    void played(Track t) {
        run(() -> history.add(t));
    }

    /**
     * Looks up the official video of a song that isn't on the device.
     *
     * @param then gets it on the main thread, or null and what's wrong with every lookup, or two nulls when this song
     *             has no video
     */
    void findVideo(Track t, BiConsumer<Track, String> then) {
        run(() -> {
            Track found = null;
            String why = null;
            try {
                found = youtube.findTrack(t.title, t.artist);
            } catch (MusicException e) {
                why = e.getMessage();
            }
            Track video = found;
            String wrong = why;
            app.main.post(() -> then.accept(video, wrong));
        });
    }

    // ---------- for the activities ----------

    /** Reads a TikTok export that was picked, and closes it. Null when it couldn't be opened. */
    void importTikTok(InputStream in) {
        run(new Job("import"), j -> {
            try (InputStream file = in) {
                if (file == null) throw new MusicException(MusicException.STORAGE, "That file couldn't be opened.");
                return TikTokImport.read(file, store, (bytes, found) -> {
                    j.at = bytes;
                    j.found = found;
                    return !j.cancelled;
                }).toJson();
            }
        });
    }

    void readYouTubeSettings(InputStream in) {
        String note;
        try (InputStream file = in) {
            if (file == null) throw new MusicException(MusicException.STORAGE, "That file couldn't be opened.");
            youtube.configure(file);
            note = "YouTube settings saved";
        } catch (MusicException e) {
            note = e.getMessage();
        } catch (IOException e) {
            note = "That file couldn't be read.";
        }
        String text = note;
        app.main.post(() -> say(text));
    }

    /** A link from Android's share menu. Returns what to tell the user. */
    String share(String text, String subject) {
        try {
            TikTokItem i = store.addShared(text, subject);
            changed();
            return i.isIdentified() ? "Saved: " + i.title + (i.artist.isEmpty() ? "" : " by " + i.artist)
                    : "Saved. Name the song in Crosswave under Music › TikTok.";
        } catch (MusicException e) {
            return e.getMessage();
        }
    }

    private interface Work {
        JSONObject run(Job j) throws MusicException, IOException;
    }

    private synchronized void run(Job j, Work work) {
        if (job != null && job.result == null) job.cancelled = true;
        job = j;
        changed();
        run(() -> {
            JSONObject result;
            try {
                result = work.run(j);
            } catch (MusicException e) {
                result = e.toJson();
            } catch (IOException e) {
                result = new MusicException(MusicException.DAMAGED, "That file couldn't be read to the end.").toJson();
            } catch (RuntimeException | OutOfMemoryError e) {
                Log.w(App.TAG, "music " + j.kind + " failed: " + e.getClass().getSimpleName());
                result = new MusicException(MusicException.INVALID, "Something in it couldn't be handled.").toJson();
            }
            j.result = result;
        });
    }

    /** Stops the job, or forgets it when it's over. */
    private synchronized void endJob() {
        if (job == null) return;
        if (job.result == null) job.cancelled = true;
        else job = null;
    }

    private JSONObject job() {
        Job j = job;
        return j == null ? new JSONObject() : j.json();
    }

    // ---------- for the pages ----------

    Resp handle(Req r) {
        boolean post = "POST".equals(r.method);
        String path = r.path.substring("/api/tunes".length());
        try {
            Object answer = post ? change(path, new JSONObject(r.bodyText())) : read(path, r);
            return answer == null ? Resp.text(404, "not found") : Resp.json(answer);
        } catch (MusicException e) {
            return Resp.json(e.toJson());
        } catch (JSONException e) {
            return Resp.text(400, "bad request");
        }
    }

    private Object read(String path, Req r) throws MusicException {
        switch (path) {
            case "": return summary();
            case "/job": return job();
            case "/items": return items(r.q("list"), Math.min(MAX_ITEMS, number(r.q("limit"))));
            case "/radio": return radio();
            case "/yt/search": return Util.obj("videos", YouTubeVideo.toJson(youtube.search(text(r, "q"))));
            case "/yt/playlists": return pages(r.q("page"), youtube::playlists);
            case "/yt/liked": return pages(r.q("page"), youtube::liked);
            case "/yt/playlist": return pages(r.q("page"), token -> youtube.playlist(text(r, "id"), token));
            case "/ext/info": return extensions.info(text(r, "pkg")).toJson();
            case "/ext/library": {
                Extensions.Section section = section(text(r, "section"));
                return pages(r.q("page"), token -> extensions.library(text(r, "pkg"), section, token));
            }
            case "/ext/playlist": return pages(r.q("page"), token -> extensions.playlist(text(r, "pkg"), text(r, "id"), token));
            default: return null;
        }
    }

    private Object change(String path, JSONObject b) throws MusicException, JSONException {
        switch (path) {
            case "/play": {
                List<Track> tracks = Track.listFromJson(b.getJSONArray("tracks"), MAX_QUEUE);
                if (tracks.isEmpty()) throw new MusicException(MusicException.INVALID, "There's nothing to play here.");
                int index = Math.max(0, Math.min(b.optInt("index"), tracks.size() - 1));
                MusicService.play(app, tracks, index, b.optBoolean("shuffle"));
                return Util.obj("video", tracks.get(index).isYouTube());
            }
            case "/radio": {
                List<Track> queue = queue();
                if (queue.isEmpty()) throw new MusicException(MusicException.NOTHING_FOUND, "None of these songs can play yet.");
                MusicService.play(app, queue, 0, false);
                return Util.obj("video", queue.get(0).isYouTube());
            }
            case "/job":
                endJob();
                return ok();
            case "/item": return edit(b.getString("key"), b);
            case "/forget":
                store.clear();
                return ok();
            case "/import": return open(PickActivity.class, PickActivity.TIKTOK);
            case "/yt/file": return open(PickActivity.class, PickActivity.YOUTUBE);
            case "/yt/signin": return open(SignInActivity.class, null);
            case "/yt/signout":
                youtube.signOut();
                return ok();
            case "/yt":
                if (b.optBoolean("clear")) youtube.clearConfiguration();
                else youtube.configure(b.has("apiKey") ? b.getString("apiKey").trim() : null,
                        b.has("clientId") ? b.getString("clientId").trim() : youtube.status().clientId);
                return ok();
            case "/ext": return extension(b.getString("pkg"), b.getString("do"), b.optString("fingerprint"));
            case "/identify":
                identify(b.getString("pkg"), b.optString("key"));
                return ok();
            case "/copy":
                app.getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("Crosswave", b.getString("text")));
                return ok();
            default: return null;
        }
    }

    private static JSONObject ok() {
        return Util.obj("ok", true);
    }

    private static String text(Req r, String key) throws MusicException {
        String s = r.q(key);
        if (s == null || s.trim().isEmpty()) throw new MusicException(MusicException.INVALID, "Nothing was asked for.");
        return s.trim();
    }

    private static int number(String s) {
        try {
            return Math.max(0, Integer.parseInt(s));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static Extensions.Section section(String name) throws MusicException {
        try {
            return Extensions.Section.valueOf(name.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new MusicException(MusicException.INVALID, "There is no such list.");
        }
    }

    /** What the rows in the Music section say. */
    private JSONObject summary() {
        JSONObject counts = new JSONObject();
        for (String list : new String[] {"all", "waiting", "songs", "sounds", "dance", "ai_dance"}) Util.put(counts, list, store.count(filter(list)));
        JSONObject yt = youtube.status().toJson();
        Util.put(yt, "terms", YouTube.TERMS_URL);
        Util.put(yt, "privacy", YouTube.PRIVACY_URL);
        Util.put(yt, "permissions", YouTube.PERMISSIONS_URL);
        return Util.obj("counts", counts, "youtube", yt, "extensions", Extension.toJson(extensions.list()),
                "job", job());
    }

    // ---------- videos liked on TikTok ----------

    private static Predicate<TikTokItem> filter(String list) {
        switch (list == null ? "" : list) {
            case "waiting": return i -> !i.isIdentified();
            case "songs": return TikTokItem::isIdentified;
            case "sounds": return i -> i.link.kind == TikTokLink.Kind.SOUND;
            case "dance": return i -> i.category() == Category.DANCE;
            case "ai_dance": return i -> i.category() == Category.AI_DANCE;
            default: return i -> true;
        }
    }

    private JSONObject items(String list, int limit) {
        JSONArray a = new JSONArray();
        for (TikTokItem i : store.items(filter(list), 0, limit)) a.put(json(i));
        return Util.obj("total", store.count(filter(list)), "items", a);
    }

    private static JSONObject json(TikTokItem i) {
        JSONObject o = i.toJson();
        if (i.isIdentified()) Util.put(o, "musicUrl", YouTube.musicUrl(Track.wanted(i.title, i.artist)));
        return o;
    }

    private JSONObject edit(String key, JSONObject b) throws MusicException, JSONException {
        if (b.optBoolean("remove")) {
            store.remove(key);
            return ok();
        }
        TikTokItem i = null;
        if (b.has("title")) i = store.setSong(key, b.getString("title").trim(), b.optString("artist").trim());
        if (b.has("category")) i = store.setCategory(key, b.isNull("category") ? null : Category.of(b.getString("category")));
        if (i == null) throw new MusicException(MusicException.INVALID, "Nothing was changed.");
        return json(i);
    }

    // ---------- radio ----------

    /** The songs on the device, for the radio to play from there. */
    private List<Track> library() {
        List<Track> out = new ArrayList<>();
        JSONArray songs = app.media.songs();
        for (int i = 0; i < songs.length(); i++) {
            JSONObject s = songs.optJSONObject(i);
            out.add(Track.local(s.optLong("id"), s.optString("title"), s.optString("artist"), s.optString("album"), s.optLong("duration")));
        }
        return out;
    }

    private boolean youtubeWorks() {
        return youtube.status().state != YouTube.State.NOT_CONFIGURED;
    }

    private List<Song> songs() {
        return Radio.songs(store.items(TikTokItem::isIdentified, 0, Integer.MAX_VALUE), System.currentTimeMillis());
    }

    /** A new radio queue. Without YouTube only the songs that are on the device can play. */
    private List<Track> queue() {
        List<Track> library = library();
        List<Song> songs = songs();
        if (!youtubeWorks()) {
            List<Track> tracks = Radio.tracks(songs, library);
            List<Song> here = new ArrayList<>();
            for (int i = 0; i < songs.size(); i++) if (!tracks.get(i).isYouTube()) here.add(songs.get(i));
            songs = here;
        }
        return Radio.tracks(Radio.order(songs, history.songs(), RADIO_SONGS, new Random()), library);
    }

    /** What the radio is made from, heaviest song first. */
    private JSONObject radio() {
        List<Song> songs = songs();
        List<Track> tracks = Radio.tracks(songs, library());
        JSONArray a = new JSONArray();
        for (int i = 0; i < songs.size(); i++) {
            Song s = songs.get(i);
            Track t = tracks.get(i);
            JSONObject o = s.toJson();
            Util.put(o, "here", !t.isYouTube());
            Util.put(o, "track", t.toJson());
            Util.put(o, "musicUrl", YouTube.musicUrl(Track.wanted(s.title, s.artist)));
            a.put(o);
        }
        return Util.obj("songs", a, "youtube", youtubeWorks());
    }

    // ---------- YouTube and extensions ----------

    /** A few pages at once, so that a long list doesn't need a button press for every few rows. */
    private static JSONObject pages(String from, Page.Loader loader) throws MusicException {
        List<Playlist> playlists = new ArrayList<>();
        List<Track> tracks = new ArrayList<>();
        String token = from == null || from.isEmpty() ? null : from;
        for (int i = 0; i < MAX_PAGES; i++) {
            Page p;
            try {
                p = loader.load(token);
            } catch (MusicException e) {
                if (i == 0) throw e;
                break;
            }
            playlists.addAll(p.playlists);
            tracks.addAll(p.tracks);
            token = p.nextPageToken;
            if (token == null || playlists.size() + tracks.size() >= ENOUGH) break;
        }
        return new Page(playlists, tracks, token).toJson();
    }

    private JSONObject extension(String pkg, String what, String fingerprint) throws MusicException {
        switch (what) {
            case "pair": return extensions.pair(pkg, fingerprint).toJson();
            case "check": return extensions.check(pkg).toJson();
            case "revoke":
                extensions.revoke(pkg);
                return ok();
            case "open": {
                Intent i = extensions.openIntent(pkg);
                if (i == null) throw new MusicException(MusicException.NOT_INSTALLED, "This extension has no screen of its own.");
                start(i);
                return ok();
            }
            default: throw new MusicException(MusicException.INVALID, "Nothing was asked for.");
        }
    }

    /** Asks an extension about one video, or about all that wait for a title and artist when key is empty. */
    private void identify(String pkg, String key) {
        List<TikTokItem> ask = key.isEmpty() ? store.items(filter("waiting"), 0, Integer.MAX_VALUE) : new ArrayList<>();
        TikTokItem one = key.isEmpty() ? null : store.get(key);
        if (one != null) ask.add(one);
        Job j = new Job("identify");
        j.of = ask.size();
        run(j, x -> {
            for (TikTokItem i : ask) {
                if (x.cancelled) break;
                if (store.setIdentification(i.key, extensions.identify(pkg, i.link.url())).isIdentified()) x.found++;
                x.at++;
            }
            return Util.obj("asked", x.at, "found", x.found);
        });
    }

    private JSONObject open(Class<? extends Activity> screen, String what) throws MusicException {
        start(new Intent(app, screen).putExtra(PickActivity.EXTRA_WHAT, what));
        return ok();
    }

    /** Opens a screen over the menu, and comes back to it. */
    private void start(Intent i) throws MusicException {
        MainActivity top = app.top;
        if (top == null) throw new MusicException(MusicException.INVALID, "Open Crosswave on the top screen first.");
        app.main.post(() -> {
            app.opening(true, false);
            try {
                top.startActivity(i);
            } catch (RuntimeException e) {
                app.back(true);
                say("That couldn't be opened.");
            }
        });
    }
}
