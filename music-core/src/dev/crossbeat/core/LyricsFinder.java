package dev.crossbeat.core;

import android.content.Context;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.provider.MediaStore;

import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

/**
 * Finds the lyrics of a song, and keeps what it found and what the user changed.
 *
 * <p>It looks in this order: what the user picked by hand, an .lrc file next to the song, the song file's own tags,
 * LRCLIB (lrclib.net), and then the paired extensions. The first one with synced lyrics wins. Plain lyrics are the
 * result only when none has synced ones.
 *
 * <p>A screen with lyrics does this:
 * <pre>{@code
 * SongLyrics now = finder.kept(track);           // when a song starts: quick, and nothing leaves the device
 * SongLyrics now = finder.find(track, false,     // when its lyrics are on screen
 *         soFar -> show(soFar));                 // plain lyrics, while it looks for synced ones
 * }</pre>
 *
 * <p>Make one for the whole app. Every method is safe to call from any thread, and may wait for the disk, a server, or
 * another app: call them off the main thread. {@link #find}, {@link #search}, and {@link #undo} stop soon after their
 * thread is interrupted and throw {@link MusicException#CANCELLED}. Interrupt them when the song changes.
 *
 * <p>LRCLIB gets the title, artist, and length of a song that has no synced lyrics on the device, what the user types
 * into the search, and nothing else. The app needs the permissions INTERNET and, to read the lyrics of the device's
 * songs, READ_MEDIA_AUDIO.
 */
public final class LyricsFinder {
    /** How far {@link #shift} goes in both directions. */
    public static final long MAX_SHIFT_MS = 10 * 60_000;

    private static final String PROJECT = "https://github.com/GodFist-MAX/AYN-Thor-Projects";
    private static final String[] COLUMNS = {MediaStore.MediaColumns.DATA, MediaStore.MediaColumns.TITLE, MediaStore.MediaColumns.ARTIST,
            MediaStore.MediaColumns.ALBUM, MediaStore.MediaColumns.DURATION};
    private static final long SKIP_MS = 3000;
    private static final int MAX_ANSWERS = 2000, MAX_FILE = 1 << 20;
    /** For how long an answer is good. Songs without lyrics, or without times, may get some any day. */
    private static final long SYNCED_MS = 60 * AnswerCache.DAY, PLAIN_MS = 7 * AnswerCache.DAY, NONE_MS = 3 * AnswerCache.DAY;
    /** The extension can't help, and another try wouldn't change that. */
    private static final List<String> NOT_A_PROBLEM = Arrays.asList(MusicException.NOT_PAIRED, MusicException.NOT_INSTALLED,
            MusicException.CHANGED, MusicException.UNSUPPORTED);
    /** The extension has nothing for this song. */
    private static final List<String> NO_LYRICS = Arrays.asList("not_found", "invalid_request");

    /** Who is asked besides the device's own files. */
    private enum Ask {
        NOBODY,
        /** Those that haven't answered yet. */
        OTHERS,
        EVERYONE
    }

    private interface Place {
        /** What it has for the song, or null. */
        LyricsMatch ask() throws MusicException;
    }

    private final Context context;
    private final Extensions extensions;
    private final LyricsChoices choices;
    private final AnswerCache answers;
    private final Lrclib lrclib;
    private final long skipMs;
    /** Extensions that don't offer lyrics. They aren't asked again until the app starts anew. */
    private final Set<String> without = ConcurrentHashMap.newKeySet();
    /** The song that was asked for last, and when that began. */
    private String current = "";
    private long since;

    /** @param extensions the app's own, or null to ask none */
    public LyricsFinder(Context context, Extensions extensions) {
        this(context, extensions, new Http.Network(Lrclib.NAME), System::currentTimeMillis, SKIP_MS, Lrclib.PAUSE_MS);
    }

    LyricsFinder(Context context, Extensions extensions, Http http, LongSupplier clock, long skipMs, long pauseMs) {
        this.context = context.getApplicationContext();
        this.extensions = extensions;
        this.choices = new LyricsChoices(new File(context.getFilesDir(), "lyrics"));
        this.answers = new AnswerCache(new File(context.getCacheDir(), "lyrics"), MAX_ANSWERS, SYNCED_MS, clock);
        this.lrclib = new Lrclib(http, agent(context), pauseMs);
        this.skipMs = skipMs;
    }

    /** What LRCLIB wants to know about an app: its name, its version, and where its makers are found. */
    private static String agent(Context context) {
        String name = context.getPackageName(), version = "1";
        try {
            PackageManager packages = context.getPackageManager();
            name = String.valueOf(context.getApplicationInfo().loadLabel(packages));
            String installed = packages.getPackageInfo(context.getPackageName(), PackageManager.PackageInfoFlags.of(0)).versionName;
            if (installed != null) version = installed;
        } catch (PackageManager.NameNotFoundException e) {
            // Android always finds the app itself.
        }
        return (name + " v" + version + " (" + PROJECT + ")").replaceAll("[^ -~]", "").trim();
    }

    /**
     * What is known about this song without asking a server or another app: the user's choice, the song's own file and
     * the one next to it, or an earlier answer. Null when nothing is known: then {@link #find} may find something.
     */
    public SongLyrics kept(Track track) {
        try {
            return new Search(track, Ask.NOBODY, false, null).run();
        } catch (MusicException e) {
            return null;
        }
    }

    /**
     * Looks everywhere, and stops at the first synced lyrics. What was found before comes back without asking again,
     * also when that was nothing. So call it each time the lyrics of a song are shown.
     *
     * <p>Nobody is asked in the first three seconds after the first call for a song, {@link #kept} included. So a song
     * that's skipped is never looked up.
     *
     * <p>When a source doesn't answer, that isn't thrown: it's the {@link SongLyrics#problem} of the result.
     *
     * @param again true when the user asks for another try: asks everyone again, right away
     * @param soFar gets plain lyrics that were found while the search for synced ones goes on, on the calling thread.
     *              Null when the app doesn't show them.
     * @return never null. {@link SongLyrics.State#NONE} when there are no lyrics.
     * @throws MusicException {@link MusicException#CANCELLED} and nothing else
     */
    public SongLyrics find(Track track, boolean again, Consumer<SongLyrics> soFar) throws MusicException {
        return new Search(track, again ? Ask.EVERYONE : Ask.OTHERS, !again, soFar).run();
    }

    /**
     * The song that this track is, as {@link #find} looks for it: a video called "Artist - Title (Official Video)" is
     * taken apart, and a song from the device that comes without its title and artist gets those of the media library.
     * They are what the two fields of a search screen start with.
     */
    public Track songOf(Track track) {
        return new Wanted(track).song;
    }

    /**
     * Songs with lyrics at LRCLIB, for the user to pick one from. The best ones come first, at most 20.
     *
     * @param artist may be empty
     * @throws MusicException {@link MusicException#INVALID} for an empty title, {@link MusicException#SWITCHED_OFF}
     *         when the online search is off, {@link MusicException#OFFLINE}, {@link MusicException#TIMEOUT},
     *         {@link MusicException#RATE_LIMITED}, or {@link MusicException#BAD_RESPONSE} when LRCLIB doesn't answer
     *         as it should, and {@link MusicException#CANCELLED}
     */
    public List<LyricsMatch> search(String title, String artist) throws MusicException {
        String name = title == null ? "" : Json.line(title, Track.MAX_TEXT), by = artist == null ? "" : Json.line(artist, Track.MAX_TEXT);
        if (name.isEmpty()) throw new MusicException(MusicException.INVALID, "Enter the title of the song to search for its lyrics.");
        if (!online()) throw new MusicException(MusicException.SWITCHED_OFF, "The online search for lyrics is off. Switch it on to look for this song.");
        List<LyricsMatch> found = lrclib.search(name, by);
        // Perhaps something is in the wrong field, or says more than LRCLIB does.
        return found.isEmpty() ? lrclib.searchAll((Song.bareTitle(name) + " " + by).trim()) : found;
    }

    /** The user picked these lyrics for the song. They stay until {@link #undo}, also offline. The shift is 0 again. */
    public SongLyrics pick(Track track, LyricsMatch match) throws MusicException {
        if (match == null) throw new MusicException(MusicException.INVALID, "These lyrics can't be read. Pick others.");
        return choose(track, new LyricsChoices.Choice(match, false, 0, ""));
    }

    /** The user says that this song has no lyrics. It stays so until {@link #undo} or {@link #pick}. */
    public SongLyrics none(Track track) throws MusicException {
        return choose(track, new LyricsChoices.Choice(null, true, 0, ""));
    }

    private SongLyrics choose(Track track, LyricsChoices.Choice choice) throws MusicException {
        Search search = new Search(track, Ask.NOBODY, false, null);
        choices.write(search.wanted.key, choice);
        search.choice = choice;
        return search.run();
    }

    /**
     * Forgets what the user picked and shifted for this song, and gives what the search finds by itself. That is
     * usually kept from before. If it isn't, this looks for it as {@link #find} does.
     */
    public SongLyrics undo(Track track) throws MusicException {
        Search search = new Search(track, Ask.OTHERS, false, null);
        choices.write(search.wanted.key, LyricsChoices.Choice.NOTHING);
        search.choice = LyricsChoices.Choice.NOTHING;
        return search.run();
    }

    /**
     * Moves the lines of this song's lyrics, and keeps that. It belongs to these lyrics: others start at 0 again.
     *
     * @param shiftMs the whole shift and not a step. Above 0, the lines come later. 0 undoes it. Anything beyond
     *                {@link #MAX_SHIFT_MS} counts as that.
     * @throws MusicException {@link MusicException#INVALID} when the song has no synced lyrics, and
     *         {@link MusicException#STORAGE}
     */
    public SongLyrics shift(Track track, long shiftMs) throws MusicException {
        Search search = new Search(track, Ask.NOBODY, false, null);
        SongLyrics now = search.run();
        if (now == null || now.state != SongLyrics.State.SYNCED)
            throw new MusicException(MusicException.INVALID, "Only synced lyrics can be moved, and this song has none.");
        long shift = Math.max(-MAX_SHIFT_MS, Math.min(shiftMs, MAX_SHIFT_MS));
        choices.write(search.wanted.key, search.choice.withShift(shift, Lrc.times(now.lines)));
        return kept(track);
    }

    /** Whether songs are looked up at LRCLIB. True until the user switches it off. Paired extensions have their own switch. */
    public boolean online() {
        return choices.online();
    }

    /** What was found before stays when it's switched off. */
    public void setOnline(boolean on) throws MusicException {
        choices.setOnline(on);
    }

    /** When this song was first asked for, unless another one was since then. */
    private synchronized long since(String song) {
        if (!song.equals(current)) {
            current = song;
            since = System.nanoTime();
        }
        return since;
    }

    /** A track as the search sees it. */
    private final class Wanted {
        final Track song;
        /** The song's own file, or null when it isn't in the device's library. */
        final File file;
        /** What the choices and answers for it are kept under. */
        final String key;

        Wanted(Track t) {
            String path = null, title = t.title, artist = t.artist, album = t.album;
            long id = t.mediaStoreId(), ms = t.durationMs;
            if (id >= 0) {
                try (Cursor c = context.getContentResolver().query(Uri.parse("content://media/external/audio/media/" + id), COLUMNS, null, null, null)) {
                    if (c != null && c.moveToFirst()) {
                        path = c.getString(0);
                        title = known(title, c.getString(1));
                        artist = known(artist, c.getString(2));
                        album = known(album, c.getString(3));
                        if (c.getLong(4) > 0) ms = c.getLong(4);
                    }
                } catch (RuntimeException e) {
                    // Without the permission, or while a card is being taken out. Then the track is all there is.
                }
            }
            song = SongMatch.song(new Track(t.id, title, known(artist, ""), album, ms, t.isrc, t.artworkUrl, t.source, t.uri, t.youtubeVideoId));
            file = path == null ? null : new File(path);
            key = song.youtubeVideoId != null || song.artist.isEmpty() ? song.key() : Song.key(song.title, song.artist) + "|" + song.durationMs / 1000;
        }

        private String known(String text, String other) {
            for (String s : new String[]{text, other}) if (s != null && !s.isEmpty() && !s.equals(MediaStore.UNKNOWN_STRING)) return s;
            return "";
        }
    }

    /** One look at everything that may have the song's lyrics. */
    private final class Search {
        final Wanted wanted;
        LyricsChoices.Choice choice;
        private final Ask ask;
        private final Consumer<SongLyrics> soFar;
        /** When a server or another app may be asked. */
        private final long askAt;
        /** The first lyrics without times, for when nobody has better ones. */
        private SongLyrics plain;
        private MusicException problem;
        /** Someone who hasn't been asked yet may have lyrics. */
        private boolean open;

        Search(Track track, Ask ask, boolean mayBeSkipped, Consumer<SongLyrics> soFar) {
            this.wanted = new Wanted(track);
            this.choice = choices.read(wanted.key);
            this.ask = ask;
            this.soFar = soFar;
            this.askAt = since(wanted.key) + (mayBeSkipped ? skipMs * 1_000_000 : 0);
        }

        /** Never null, except when nobody is asked and it isn't sure that there are none. */
        SongLyrics run() throws MusicException {
            if (choice.none) return nothing(true);
            if (choice.match != null) return lyrics(SongLyrics.Source.LRCLIB, choice.match);
            SongLyrics best = best();
            if (best != null) return best;
            if (plain != null) return plain.with(problem);
            return open ? null : nothing(false).with(problem);
        }

        /** The first synced lyrics, or null. What else there was is in the fields. */
        private SongLyrics best() throws MusicException {
            SongLyrics best = take(SongLyrics.Source.FILE, besideFile());
            if (best == null) best = take(SongLyrics.Source.TAGS, tags());
            Track song = wanted.song;
            if (best == null && !song.title.isEmpty() && !song.artist.isEmpty())
                best = take(SongLyrics.Source.LRCLIB, answer("lrclib", choices::online, () -> lrclib.find(song, m -> take(SongLyrics.Source.LRCLIB, m))));
            if (best != null || extensions == null) return best;
            for (Extension e : extensions.list()) {
                if (e.state != Extension.State.PAIRED) continue;
                best = take(SongLyrics.Source.EXTENSION, answer(e.packageName + " " + e.fingerprint, () -> !without.contains(e.packageName), () -> ask(e)));
                if (best != null) return best;
            }
            return null;
        }

        /** Returns the lyrics when there can't be better ones. */
        private SongLyrics take(SongLyrics.Source source, LyricsMatch found) {
            SongLyrics lyrics = found == null ? null : lyrics(source, found);
            if (lyrics == null || lyrics.state == SongLyrics.State.NONE || plain != null && lyrics.state != SongLyrics.State.SYNCED) return null;
            if (lyrics.state != SongLyrics.State.PLAIN) return lyrics;
            plain = lyrics;
            if (soFar != null && !Thread.currentThread().isInterrupted()) soFar.accept(lyrics);
            return null;
        }

        private SongLyrics lyrics(SongLyrics.Source source, LyricsMatch m) {
            List<LyricsLine> lines = m.instrumental ? Collections.emptyList() : Lrc.lines(m.lyrics);
            SongLyrics.State state = m.instrumental ? SongLyrics.State.INSTRUMENTAL : SongLyrics.stateOf(lines);
            long shift = state == SongLyrics.State.SYNCED && choice.times.equals(Lrc.times(lines)) ? choice.shiftMs : 0;
            return new SongLyrics(state, lines, source, m.sourceName, source == SongLyrics.Source.LRCLIB ? m : null, Lrc.language(lines), shift, choice.match != null, null);
        }

        private SongLyrics nothing(boolean chosen) {
            return new SongLyrics(SongLyrics.State.NONE, Collections.emptyList(), null, null, null, null, 0, chosen, null);
        }

        private LyricsMatch besideFile() {
            if (wanted.file == null) return null;
            String name = wanted.file.getName();
            int dot = name.lastIndexOf('.');
            for (String ending : new String[]{".lrc", ".LRC"}) {
                File f = new File(wanted.file.getParentFile(), (dot > 0 ? name.substring(0, dot) : name) + ending);
                try {
                    byte[] data = f.isFile() ? Disk.read(f, MAX_FILE) : null;
                    if (data != null) return of(f.getName(), new Lyrics(Encoding.decode(data), null));
                } catch (IOException e) {
                    // As if there were none.
                }
            }
            return null;
        }

        private LyricsMatch tags() {
            Lyrics lyrics = wanted.file == null ? null : Tags.read(wanted.file);
            return lyrics == null ? null : of("The file's tags", lyrics);
        }

        private LyricsMatch ask(Extension e) throws MusicException {
            try {
                Lyrics lyrics = extensions.lyrics(e.packageName, wanted.song);
                return lyrics.isEmpty() ? null : of(e.label, lyrics);
            } catch (MusicException x) {
                if (x.code.equals(MusicException.UNSUPPORTED)) without.add(e.packageName);
                if (NO_LYRICS.contains(x.code)) return null;
                throw x;
            }
        }

        private LyricsMatch of(String sourceName, Lyrics lyrics) {
            Track t = wanted.song;
            return new LyricsMatch("song", t.title, t.artist, t.album, t.durationMs, false, sourceName, lyrics);
        }

        /** What a place answered before, or what it answers now. */
        private LyricsMatch answer(String place, BooleanSupplier allowed, Place asked) throws MusicException {
            String key = place + " " + wanted.key;
            JSONObject before = answers.read(key);
            LyricsMatch old = before == null ? null : LyricsMatch.fromJson(before.optJSONObject("match"));
            if (before != null && ask != Ask.EVERYONE || !allowed.getAsBoolean()) return old;
            if (ask == Ask.NOBODY) {
                open = true;
                return null;
            }
            try {
                waitUntilHeard();
                // The user may have switched it off meanwhile.
                if (!allowed.getAsBoolean()) return old;
                LyricsMatch found = asked.ask();
                long keep = found == null ? NONE_MS : lyrics(null, found).state == SongLyrics.State.PLAIN ? PLAIN_MS : SYNCED_MS;
                answers.write(key, Json.put(new JSONObject(), "match", found == null ? null : found.toJson()), keep);
                return found;
            } catch (MusicException e) {
                if (e.code.equals(MusicException.CANCELLED)) throw e;
                if (problem == null && !NOT_A_PROBLEM.contains(e.code)) problem = e;
                return old;
            }
        }

        /** A song that's skipped right away isn't worth a request. */
        private void waitUntilHeard() throws MusicException {
            try {
                long ms = (askAt - System.nanoTime() + 999_999) / 1_000_000;
                // Throws for an interrupt that came before, too.
                Thread.sleep(Math.max(0, ms));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw Lrclib.stopped();
            }
        }
    }
}
