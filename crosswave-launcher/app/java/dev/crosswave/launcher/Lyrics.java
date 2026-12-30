package dev.crosswave.launcher;

import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import dev.crossbeat.core.Language;
import dev.crossbeat.core.LanguageModel;
import dev.crossbeat.core.LineExtra;
import dev.crossbeat.core.LyricsFinder;
import dev.crossbeat.core.LyricsLine;
import dev.crossbeat.core.LyricsMatch;
import dev.crossbeat.core.LyricsTranslator;
import dev.crossbeat.core.MusicException;
import dev.crossbeat.core.SongLyrics;
import dev.crossbeat.core.Track;
import dev.crosswave.launcher.LocalServer.Req;
import dev.crosswave.launcher.LocalServer.Resp;

/**
 * The lyrics of the song that Crosswave plays, for the views on each screen (js/lyrics.js). The shared core finds,
 * keeps, and translates them. This follows the queue, waits for the core, and answers the views under /api/lyrics. An
 * answer that didn't work out is {"error": {code, message}}.
 */
final class Lyrics {
    private static final ExecutorService POOL = Executors.newCachedThreadPool();
    /** Whether translations are switched on. */
    private static final String TRANSLATE = "lyricsTranslate";
    private static final int LENGTH_TRIES = 20;
    private static final long LENGTH_MS = 250, DOWNLOAD_MS = 1000;
    private static Lyrics instance;
    /** Whether the user wants to see the lyrics, on whichever screen they fit. Until the music stops. */
    static volatile boolean shown;

    private final App app;
    private final LyricsFinder finder;
    private final LyricsTranslator translator;

    // All below is guarded by this object, a song's own fields too.
    private Song song;
    /** Goes up with each change, so that a view gets the lines only when it doesn't have them yet. */
    private int stamp = 1;
    /** The thread that runs the user's latest search for another match. */
    private Thread searcher;
    private boolean following;
    private int downloads;

    /** What plays, with its lyrics. The next song gets its own, so what comes late ends up nowhere. */
    private static final class Song {
        final Track track;
        /** Null until something is known. */
        SongLyrics lyrics;
        /** Whether a view asked for the lyrics, so that they were looked for. */
        boolean looked;
        boolean searching, useful, translating;
        List<LanguageModel> missing = Collections.emptyList();
        /** What goes under each line, or null. */
        List<LineExtra> extras;
        MusicException untranslated;
        /** A search or a translation has the number it started with. Once that isn't the latest, its answer is dropped. */
        int search, translation;
        Future<?> searchWork, translationWork;

        Song(Track track) {
            this.track = track;
        }

        int newSearch() {
            if (searchWork != null) searchWork.cancel(true);
            looked = searching = true;
            return ++search;
        }

        int newTranslation() {
            if (translationWork != null) translationWork.cancel(true);
            return ++translation;
        }
    }

    private Lyrics(App app) {
        this.app = app;
        finder = new LyricsFinder(app, Tunes.get().extensions);
        translator = new LyricsTranslator(app);
    }

    static synchronized Lyrics get() {
        if (instance == null) instance = new Lyrics(App.I);
        return instance;
    }

    // ---------- the screens ----------

    /** Whether the bottom screen shows the lyrics. Else they are beside the player, or beside YouTube's. */
    static boolean below() {
        BottomActivity bottom = App.I.bottom;
        return bottom != null && bottom.isShowing();
    }

    /** Tells every page where the lyrics are now. The one that has them asks what's new: a song, a jump, a pause, or lines. */
    static void tell() {
        if (instance == null) return;
        App.I.main.post(() -> {
            boolean below = below();
            String news = "window.Lyrics&&Lyrics.told(" + shown + "," + below + ")";
            MainActivity top = App.I.top;
            if (top != null) top.js(news);
            BottomActivity bottom = App.I.bottom;
            if (bottom != null) bottom.js(news);
            TubeActivity.lyrics(shown && !below, news);
        });
    }

    static void show(boolean on) {
        shown = on;
        tell();
    }

    /** A key for the lyrics from YouTube's player, which has the controller. "enter" and "leave" say when they get it. */
    static void key(String k, boolean repeat) {
        String press = "window.Lyrics&&Lyrics.key('" + k + "'," + repeat + ")";
        BottomActivity bottom = App.I.bottom;
        if (bottom != null && bottom.isShowing()) bottom.js(press);
        else TubeActivity.js(press);
    }

    // ---------- the song ----------

    /** What plays from now on, or null when the music stopped. */
    void playing(Track t) {
        synchronized (this) {
            if (isPlaying(t)) return;
            if (song != null) {
                song.newSearch();
                song.newTranslation();
            }
            song = t == null ? null : new Song(t);
            stamp++;
        }
        if (t == null) shown = false;
        tell();
        // From here the core counts the seconds before it asks a server, so lyrics opened later don't wait.
        if (t != null) POOL.submit(() -> finder.kept(t));
    }

    private synchronized boolean isPlaying(Track t) {
        return song != null && t != null && song.track.key().equals(t.key());
    }

    private synchronized void look(Song s, boolean again) {
        int turn = s.newSearch();
        stamp++;
        s.searchWork = POOL.submit(() -> {
            SongLyrics found = null;
            try {
                found = finder.find(measured(s.track), again, soFar -> show(s, turn, soFar, false));
            } catch (MusicException | InterruptedException stopped) {
                // Another song plays, or the user chose lyrics meanwhile.
            } finally {
                show(s, turn, found, true);
            }
        });
    }

    /** Two recordings of a song differ in length, and some tracks come without it. The player knows it soon after the start. */
    private static Track measured(Track t) throws InterruptedException {
        for (int i = 0; t.durationMs == 0 && i < LENGTH_TRIES; i++) {
            Thread.sleep(LENGTH_MS);
            Track now = MusicService.track();
            if (now != null && now.key().equals(t.key())) t = now;
        }
        return t;
    }

    /** The song has these lyrics now, or with null the ones it had. */
    private void show(Song s, int turn, SongLyrics l, boolean last) {
        synchronized (this) {
            if (s.search != turn) return;
            if (last) s.searching = false;
            stamp++;
            SongLyrics before = s.lyrics;
            if (l != null) s.lyrics = l;
            if (l != null && (before == null || !words(before).equals(words(l)))) {
                s.extras = null;
                translate(s);
            }
        }
        tell();
    }

    private static List<String> words(SongLyrics l) {
        List<String> out = new ArrayList<>();
        for (LyricsLine line : l.lines) out.add(line.text);
        return out;
    }

    // ---------- under the lines ----------

    /** Finds out whether the lines need a translation, and gets it when it's switched on. */
    private synchronized void translate(Song s) {
        if (s == null || !s.looked || s.lyrics == null) return;
        int turn = s.newTranslation();
        SongLyrics l = s.lyrics;
        boolean on = app.store.bool(TRANSLATE);
        s.translationWork = POOL.submit(() -> {
            boolean useful = translator.useful(l);
            List<LanguageModel> missing = useful ? translator.missing(l) : Collections.emptyList();
            boolean current = under(s, turn, () -> {
                s.useful = useful;
                s.missing = missing;
                s.translating = useful && on;
                s.untranslated = null;
            });
            if (current && loading(missing)) follow();
            if (!current || !useful || !on) return;
            List<LineExtra> extras = null;
            MusicException failed = null;
            try {
                extras = translator.translate(l);
            } catch (MusicException e) {
                failed = e;
            } catch (RuntimeException | OutOfMemoryError e) {
                Log.w(App.TAG, "translating lyrics failed: " + e.getClass().getSimpleName());
                failed = new MusicException(MusicException.INVALID, "These lyrics couldn't be translated.");
            }
            List<LineExtra> made = extras;
            MusicException why = failed;
            under(s, turn, () -> {
                s.extras = made;
                s.untranslated = why;
                s.translating = false;
            });
        });
    }

    /** Changes what's under the song's lines, unless another translation started since. */
    private boolean under(Song s, int turn, Runnable change) {
        synchronized (this) {
            if (s.translation != turn) return false;
            change.run();
            stamp++;
        }
        tell();
        return true;
    }

    /** The switch or the language changed. Answers with what has to be downloaded for these lyrics. */
    private JSONObject translateAgain() {
        SongLyrics l;
        synchronized (this) {
            l = song == null ? null : song.lyrics;
            if (song != null) song.extras = null;
            stamp++;
            translate(song);
        }
        tell();
        return Util.obj("missing", LanguageModel.toJson(l == null || !translator.useful(l) ? Collections.emptyList() : translator.missing(l)));
    }

    private static boolean loading(List<LanguageModel> models) {
        for (LanguageModel m : models) if (m.state == LanguageModel.State.DOWNLOADING) return true;
        return false;
    }

    /**
     * Shows how far the downloads are, until the last one is over. The song gets its translation once it has its
     * models. Also for a download that goes on from before Crosswave was closed.
     */
    private void follow() {
        synchronized (this) {
            downloads++;
            if (following) return;
            following = true;
        }
        POOL.execute(() -> {
            int before = -1;
            while (true) {
                int seen;
                Song s;
                synchronized (this) {
                    seen = downloads;
                    s = song;
                }
                List<LanguageModel> all = translator.models();
                boolean more = loading(all);
                int ready = 0;
                for (LanguageModel m : all) if (m.state == LanguageModel.State.READY) ready++;
                boolean arrived = before >= 0 && ready > before;
                before = ready;
                List<LanguageModel> missing = s == null || s.lyrics == null ? Collections.emptyList() : translator.missing(s.lyrics);
                synchronized (this) {
                    if (!more && seen == downloads) following = false;
                    more = following;
                    if (s != null) s.missing = missing;
                    stamp++;
                    if (arrived || !more) translate(s);
                }
                tell();
                if (!more) return;
                try {
                    Thread.sleep(DOWNLOAD_MS);
                } catch (InterruptedException e) {
                    return;
                }
            }
        });
    }

    private LanguageModel model(String code) throws MusicException {
        for (LanguageModel m : translator.models()) if (m.code.equals(code)) return m;
        throw new MusicException(MusicException.INVALID, "There's no such language model.");
    }

    // ---------- for the views ----------

    Resp handle(Req r) {
        String path = r.path.substring("/api/lyrics".length());
        try {
            Object answer = "POST".equals(r.method) ? change(path, new JSONObject(r.bodyText())) : read(path, r);
            if (answer instanceof Resp) return (Resp) answer;
            return answer == null ? Resp.text(404, "not found") : Resp.json(answer);
        } catch (MusicException e) {
            return Resp.json(e.toJson());
        } catch (JSONException | IOException e) {
            return Resp.text(400, "bad request");
        }
    }

    private Object read(String path, Req r) throws MusicException, IOException {
        switch (path) {
            case "": return state(r.q("have"));
            case "/where": return Util.obj("shown", shown, "below", below());
            case "/settings": return settings(new JSONObject());
            case "/languages": return Util.obj("languages", Language.toJson(translator.languages()));
            case "/models": {
                List<LanguageModel> all = translator.models();
                if (loading(all)) follow();
                return Util.obj("models", LanguageModel.toJson(all));
            }
            case "/notice": return Util.obj("notice", translator.notice());
            case "/badge":
                try (InputStream in = app.getAssets().open(LyricsTranslator.CREDIT_IMAGE)) {
                    return Resp.bytes(200, Util.mime(LyricsTranslator.CREDIT_IMAGE), Util.readAll(in)).header("Cache-Control", "max-age=604800");
                }
            default: return null;
        }
    }

    private JSONObject settings(JSONObject o) {
        String target = translator.target(), name = target;
        for (Language l : translator.languages()) if (l.code.equals(target)) name = l.name;
        Util.put(o, "online", finder.online());
        Util.put(o, "translate", app.store.bool(TRANSLATE));
        Util.put(o, "target", target);
        Util.put(o, "targetName", name);
        return o;
    }

    /** What a view shows. One that has the latest already only gets where the song is. */
    private JSONObject state(String have) {
        JSONObject settings = settings(new JSONObject());
        JSONObject o = new JSONObject();
        synchronized (this) {
            Song s = song;
            if (s != null && !s.looked) look(s, false);
            Util.put(o, "stamp", stamp);
            if (!have.equals(Integer.toString(stamp))) {
                o = settings;
                Util.put(o, "stamp", stamp);
                Util.put(o, "full", true);
                Util.put(o, "credit", translator.credit());
                if (s != null) {
                    Util.put(o, "track", s.track.toJson());
                    Util.put(o, "lyrics", s.lyrics == null ? null : s.lyrics.toJson());
                    Util.put(o, "searching", s.searching);
                    Util.put(o, "useful", s.useful);
                    Util.put(o, "translating", s.translating);
                    Util.put(o, "missing", LanguageModel.toJson(s.missing));
                    Util.put(o, "extras", s.extras == null ? null : LineExtra.toJson(s.extras));
                    Util.put(o, "untranslated", s.untranslated == null ? null : s.untranslated.getMessage());
                }
            }
        }
        JSONObject now = MusicService.state();
        Util.put(o, "playing", now.optBoolean("playing"));
        Util.put(o, "position", now.optLong("position"));
        return o;
    }

    private Object change(String path, JSONObject b) throws MusicException, JSONException {
        switch (path) {
            case "/show":
                show(b.getBoolean("on"));
                return ok();
            case "/left":
                app.main.post(() -> {
                    if (!TubeActivity.lyricsLeft()) app.toTop("{\"t\":\"lyrics\"}");
                });
                return ok();
            case "/music":
                MusicService.command(app, b.getString("cmd"), b.optString("arg"));
                return ok();
            case "/ask": return Util.obj("text", AskActivity.ask(b.getString("label"), b.optString("text")));
            case "/song": return finder.songOf(track(b)).toJson();
            case "/search": return Util.obj("matches", LyricsMatch.toJson(search(b.getString("title"), b.optString("artist"))));
            case "/pick": {
                LyricsMatch m = LyricsMatch.fromJson(b.optJSONObject("match"));
                if (m == null) throw new MusicException(MusicException.INVALID, "These lyrics can't be used.");
                return fix(track(b), t -> finder.pick(t, m));
            }
            case "/none": return fix(track(b), finder::none);
            case "/undo": return fix(track(b), finder::undo);
            case "/shift": {
                long ms = b.getLong("ms");
                return fix(track(b), t -> finder.shift(t, ms));
            }
            case "/again": {
                Track t = track(b);
                synchronized (this) {
                    if (isPlaying(t)) look(song, true);
                }
                tell();
                return ok();
            }
            case "/online": {
                boolean on = b.getBoolean("on");
                finder.setOnline(on);
                synchronized (this) {
                    stamp++;
                    if (on && song != null && song.looked && !song.searching && (song.lyrics == null || song.lyrics.state != SongLyrics.State.SYNCED && !song.lyrics.chosen)) look(song, true);
                }
                tell();
                return ok();
            }
            case "/translate":
                app.store.put(TRANSLATE, b.getBoolean("on"));
                return translateAgain();
            case "/target":
                translator.setTarget(b.getString("code"));
                return translateAgain();
            case "/download": {
                JSONArray codes = b.getJSONArray("codes");
                for (int i = 0; i < codes.length(); i++) translator.download(model(codes.getString(i)));
                follow();
                return ok();
            }
            case "/cancel":
                translator.cancel(model(b.getString("code")));
                follow();
                return ok();
            case "/delete":
                translator.delete(model(b.getString("code")));
                follow();
                return ok();
            default: return null;
        }
    }

    private static JSONObject ok() {
        return Util.obj("ok", true);
    }

    /** A view sends back the track whose lyrics it showed, so that a change can't end up in the song that plays by then. */
    private static Track track(JSONObject b) throws MusicException {
        Track t = Track.fromJson(b.optJSONObject("track"));
        if (t == null) throw new MusicException(MusicException.INVALID, "That song isn't there any more.");
        return t;
    }

    private interface Fix {
        SongLyrics to(Track t) throws MusicException;
    }

    /** The user picked, moved, or took away a song's lyrics. That's kept, whether the song still plays or not. */
    private JSONObject fix(Track t, Fix f) throws MusicException {
        Song s;
        int turn = 0;
        synchronized (this) {
            s = isPlaying(t) ? song : null;
            if (s != null) turn = s.newSearch();
            stamp++;
        }
        tell();
        SongLyrics l = null;
        try {
            l = f.to(t);
        } finally {
            if (s != null) show(s, turn, l, true);
        }
        return ok();
    }

    /** Only the latest search counts, so the one before stops waiting for its answer. */
    private List<LyricsMatch> search(String title, String artist) throws MusicException {
        Thread me = Thread.currentThread();
        synchronized (this) {
            if (searcher != null) searcher.interrupt();
            searcher = me;
        }
        try {
            return finder.search(title, artist);
        } finally {
            synchronized (this) {
                if (searcher == me) searcher = null;
                Thread.interrupted();
            }
        }
    }
}
