package dev.crossbeat.core;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.regex.Pattern;

/**
 * Asks LRCLIB (lrclib.net) for lyrics the way its documentation wants it: the app says who it is, sends one request at a
 * time with a pause between two, and waits for as long as it's told to.
 */
final class Lrclib {
    static final String NAME = "LRCLIB";
    static final long PAUSE_MS = 300;
    private static final String API = "https://lrclib.net/api/";
    private static final int MAX_MATCHES = 20, MAX_SECONDS = 3600;
    /** How long a request may wait for its turn before it's better to say so. */
    private static final long PATIENCE_MS = 5000;
    /** A recording is the same up to here. LRCLIB itself allows two seconds, and lengths are rounded. */
    private static final long SAME_MS = 2500;
    /** Another recording's words are the same up to here, as in a video with an intro. */
    private static final long ABOUT_MS = 90_000;
    private static final Pattern VERSION = Pattern.compile("\\s*[(\\[\uff08]|\\s+[\\-\u2013~]\\s+");

    private final Http http;
    private final Map<String, String> headers = new HashMap<>();
    private final long pauseMs;
    /** One thread, so there's never more than one request on its way. */
    private final ThreadPoolExecutor line = new ThreadPoolExecutor(1, 1, 10, TimeUnit.SECONDS, new LinkedBlockingQueue<>(), work -> {
        Thread t = new Thread(work, "lyrics");
        t.setDaemon(true);
        return t;
    });
    /** When the next request may be sent, by {@link #now}. */
    private volatile long nextAt = now();

    /** @param agent the app's name and version, and where to find out more about it */
    Lrclib(Http http, String agent, long pauseMs) {
        this.http = http;
        this.pauseMs = pauseMs;
        headers.put("User-Agent", agent);
        headers.put("Accept", "application/json");
        line.allowCoreThreadTimeOut(true);
    }

    /**
     * Lyrics for a song with this title and artist. They are synced only when they belong to a recording of the same
     * length. Null when LRCLIB has none.
     *
     * @param soFar gets plain lyrics while it looks for synced ones
     */
    LyricsMatch find(Track song, Consumer<LyricsMatch> soFar) throws MusicException {
        LyricsMatch plain = null;
        long seconds = Math.round(song.durationMs / 1000.0);
        if (seconds > 0 && seconds <= MAX_SECONDS) {
            // The album stays out of it: with another name for the same album, LRCLIB finds nothing.
            String body = get("get", "track_name", song.title, "artist_name", song.artist, "duration", Long.toString(seconds));
            JSONObject exact = body == null ? null : Json.parse(body);
            if (body != null && exact == null) throw broken();
            plain = best(matches(Collections.singletonList(exact)), song);
            if (plain != null && (plain.synced || plain.instrumental)) return plain;
            if (plain != null) soFar.accept(plain);
        }
        // A search needs every word in it, so this asks for less and looks at more.
        String title = VERSION.split(Song.bareTitle(song.title), 2)[0];
        LyricsMatch other = best(search(title.isEmpty() ? song.title : title, SongMatch.firstArtist(song.artist)), song);
        return other != null && (plain == null || other.synced) ? other : plain;
    }

    /** What LRCLIB has for these words in a title and an artist's name, or null for any artist. In its own order. */
    List<LyricsMatch> search(String title, String artist) throws MusicException {
        return matches(artist == null || artist.isEmpty() ? get("search", "track_name", title) : get("search", "track_name", title, "artist_name", artist));
    }

    /** What it has for these words, wherever they are. */
    List<LyricsMatch> searchAll(String words) throws MusicException {
        return matches(get("search", "q", words));
    }

    /**
     * The one that belongs to this song for sure, or null. Best are synced lyrics of the same recording, then plain ones,
     * then the mark for a song without any, and then the words of another recording, without its times.
     */
    static LyricsMatch best(List<LyricsMatch> found, Track song) {
        boolean one = song.durationMs == 0 && isOneRecording(found, song);
        LyricsMatch best = null;
        long off = 0;
        int most = 0;
        for (LyricsMatch m : found) {
            long by = song.durationMs == 0 ? 0 : Math.abs(m.durationMs - song.durationMs);
            boolean same = song.durationMs == 0 ? one : by <= SAME_MS;
            if (!isSong(m, song, same && !m.instrumental && song.durationMs > 0) || by > ABOUT_MS || m.instrumental && !same) continue;
            int score = !same ? 1 : m.instrumental ? 2 : m.synced ? 4 : 3;
            if (score < most || score == most && by >= off) continue;
            best = m;
            most = score;
            off = by;
        }
        return most == 1 ? best.withoutTimes() : best;
    }

    /** Whether all synced lyrics for this song are for the same length. Then they fit when nobody knows how long it is. */
    private static boolean isOneRecording(List<LyricsMatch> found, Track song) {
        long shortest = Long.MAX_VALUE, longest = 0;
        for (LyricsMatch m : found) {
            if (!m.synced || !isSong(m, song, false)) continue;
            shortest = Math.min(shortest, m.durationMs);
            longest = Math.max(longest, m.durationMs);
        }
        return longest - shortest <= 2 * SAME_MS;
    }

    /**
     * Artist and title, never the title alone.
     *
     * @param loosely one of the titles may say more, such as its name in another language or which album it's from. Only
     *                for the same length, because a remix and a live version say more too.
     */
    private static boolean isSong(LyricsMatch m, Track song, boolean loosely) {
        if (!SongMatch.sameArtist(m.artist, song.artist)) return false;
        return Song.plainTitle(m.title).equals(Song.plainTitle(song.title)) || loosely && start(m.title).equals(start(song.title));
    }

    private static String start(String title) {
        String start = Words.plain(VERSION.split(title, 2)[0]);
        return start.isEmpty() ? Song.plainTitle(title) : start;
    }

    private static List<LyricsMatch> matches(String body) throws MusicException {
        JSONArray a = body == null ? new JSONArray() : Json.parseArray(body);
        if (a == null) throw broken();
        List<JSONObject> records = new ArrayList<>();
        for (int i = 0; i < a.length() && i < MAX_MATCHES; i++) records.add(a.optJSONObject(i));
        return matches(records);
    }

    private static List<LyricsMatch> matches(List<JSONObject> records) {
        List<LyricsMatch> out = new ArrayList<>();
        for (JSONObject o : records) {
            LyricsMatch m = match(o);
            if (m != null) out.add(m);
        }
        return out;
    }

    /** One of its records, or null when it has no lyrics. */
    private static LyricsMatch match(JSONObject o) {
        if (o == null) return null;
        long id = Json.number(o, "id", 0, Long.MAX_VALUE, -1);
        double ms = o.opt("duration") instanceof Number ? ((Number) o.opt("duration")).doubleValue() * 1000 : 0;
        boolean instrumental = Boolean.TRUE.equals(Json.flag(o, "instrumental"));
        Lyrics lyrics = instrumental ? new Lyrics(null, null) : Lyrics.fromJson(o);
        if (id < 0 || lyrics.isEmpty() && !instrumental) return null;
        return new LyricsMatch("lrclib:" + id, Json.text(o, "trackName", Track.MAX_TEXT), Json.text(o, "artistName", Track.MAX_TEXT),
                Json.text(o, "albumName", Track.MAX_TEXT), ms > 0 && ms < AnswerCache.DAY ? Math.round(ms) : 0, instrumental, NAME, lyrics);
    }

    /** The answer's text, or null when LRCLIB has nothing for this. */
    private String get(String what, String... query) throws MusicException {
        StringBuilder url = new StringBuilder(API).append(what);
        for (int i = 0; i < query.length; i += 2) url.append(i == 0 ? '?' : '&').append(query[i]).append('=').append(encoded(query[i + 1]));
        Http.Reply r = send(url.toString());
        // Once more after a short break. If the break is a long one, this says so instead.
        if (r.status == 429 || r.status == 503) r = send(url.toString());
        // With 400, it can't do anything with this title. Asking again wouldn't help.
        if (r.status == 404 || r.status == 400) return null;
        if (r.status != 200) throw r.status == 429 ? limited(nextAt - now()) : broken();
        return r.body;
    }

    private Http.Reply send(String url) throws MusicException {
        Future<Http.Reply> reply = line.submit(() -> {
            long wait = nextAt - now();
            if (wait > PATIENCE_MS) throw limited(wait);
            if (wait > 0) Thread.sleep(wait);
            long rest = pauseMs;
            try {
                Http.Reply r = http.send(url, headers, null);
                if (r.status == 429 || r.status == 503) rest = Math.max(rest, rest(r));
                return r;
            } finally {
                nextAt = now() + rest;
            }
        });
        try {
            return reply.get();
        } catch (InterruptedException e) {
            // One that waits for its turn is never sent. One that's on its way ends by itself.
            reply.cancel(true);
            Thread.currentThread().interrupt();
            throw stopped();
        } catch (ExecutionException e) {
            if (e.getCause() instanceof MusicException) throw (MusicException) e.getCause();
            throw broken();
        }
    }

    /** How long LRCLIB wants to be left alone, and a bit more, so that not all apps come back at once. */
    private static long rest(Http.Reply r) {
        long seconds = r.status == 429 ? 60 : 1;
        try {
            if (r.retryAfter != null) seconds = Long.parseLong(r.retryAfter.trim());
        } catch (NumberFormatException e) {
            // A date, which its documentation doesn't mention.
        }
        long ms = Math.max(1, Math.min(seconds, 3600)) * 1000;
        return ms + (long) (ms * 0.3 * Math.random());
    }

    static MusicException stopped() {
        return new MusicException(MusicException.CANCELLED, "The search for lyrics was stopped.");
    }

    private static MusicException limited(long ms) {
        long minutes = Math.max(1, (ms + 59_999) / 60_000);
        return new MusicException(MusicException.RATE_LIMITED, "LRCLIB is busy. Try again in " + (minutes == 1 ? "a minute." : minutes + " minutes."));
    }

    private static MusicException broken() {
        return new MusicException(MusicException.BAD_RESPONSE, "LRCLIB doesn't answer as it should. Try again later.");
    }

    private static String encoded(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }

    private static long now() {
        return System.nanoTime() / 1_000_000;
    }
}
