package dev.crossbeat.core;

import android.os.Bundle;

import com.example.extension.SampleProvider;

import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

/** Where a song's lyrics come from, what's kept of them, and what the user can change. */
final class LyricsFinderTest extends Test {
    private static final String TITLE = "First Light", ARTIST = "The Samples", EXT = "com.example.extension";
    private static final String PLAIN = "Paper boats\nGo by", SYNCED = "[00:01.00]Paper boats\n[00:04.00]Go by";
    private static final long DAY = 24L * 60 * 60 * 1000;

    /** An extension that is approved everywhere, with an answer that a test can set. */
    private static final class Extra extends SampleProvider {
        String answer = "{}";
        final List<Track> asked = new ArrayList<>();

        @Override
        public Bundle call(String method, String arg, Bundle extras) {
            boolean pairing = method.equals("requestPairing");
            if (!pairing) {
                eq("lyrics", method);
                asked.add(Track.fromJson(Json.parse(extras.getString("json")).optJSONObject("track")));
            }
            Bundle b = new Bundle();
            b.putString("json", pairing ? "{\"status\":\"approved\"}" : answer);
            return b;
        }
    }

    private final LyricsServer server = new LyricsServer();
    private final AtomicLong clock = new AtomicLong(1_800_000_000_000L);
    private final List<SongLyrics> soFar = new ArrayList<>();
    private final Extra extra = new Extra();
    private Device device;
    private Device.App app;
    private Extensions extensions;
    private LyricsFinder finder;
    /** A song in the device's library, and its file. */
    private Track song;
    private File file;

    private void start() {
        device = new Device(dir);
        app = device.install("dev.example.player", "Player", "certificate");
        extensions = new Extensions(app);
        file = new File(dir, "music/First Light.mp3");
        device.song(7, file, TITLE, ARTIST, "Dawn", 181_000);
        song = Track.local(7, TITLE, ARTIST, "Dawn", 181_000);
        restart(0);
    }

    /** As when the app starts anew. */
    private void restart(long skipMs) {
        finder = new LyricsFinder(app, extensions, server, clock::get, skipMs, 0);
    }

    private void withExtension() throws Exception {
        device.install(EXT, "Extra lyrics", "another certificate").extension(EXT + ".music", extra);
        extensions.pair(EXT, extensions.list().get(0).fingerprint);
    }

    private void beside(String name, String text) throws Exception {
        Disk.write(new File(file.getParentFile(), name), utf8(text));
    }

    private void tagged(String text) throws Exception {
        byte[] words = utf8("\3eng\0" + text);
        byte[] frame = utf8("USLT\0\0\0\0\0\0"), all = Arrays.copyOf(utf8("ID3\4\0\0\0\0\0\0"), 20 + words.length);
        frame[6] = (byte) (words.length >> 7);
        frame[7] = (byte) (words.length & 127);
        all[8] = (byte) (words.length + 10 >> 7);
        all[9] = (byte) (words.length + 10 & 127);
        System.arraycopy(frame, 0, all, 10, 10);
        System.arraycopy(words, 0, all, 20, words.length);
        Disk.write(file, all);
    }

    private SongLyrics find(Track t) throws MusicException {
        soFar.clear();
        return finder.find(t, false, soFar::add);
    }

    private static void is(SongLyrics.State state, SongLyrics.Source source, String sourceName, SongLyrics l) {
        eq(state + " " + source + " " + sourceName, l.state + " " + l.source + " " + l.sourceName);
        eq(state == SongLyrics.State.SYNCED || state == SongLyrics.State.PLAIN, !l.lines.isEmpty());
    }

    private static void none(SongLyrics l) {
        is(SongLyrics.State.NONE, null, null, l);
    }

    // The order

    void theDeviceComesFirst() throws Exception {
        start();
        withExtension();
        beside("First Light.lrc", SYNCED);
        tagged("[00:02.00]From the tags");
        server.song(TITLE, ARTIST, 181, null, "[00:03.00]From LRCLIB");
        extra.answer = "{\"syncedLyrics\":\"[00:05.00]From the extension\"}";
        SongLyrics l = find(song);
        is(SongLyrics.State.SYNCED, SongLyrics.Source.FILE, "First Light.lrc", l);
        eq("1000 Paper boats|4000 Go by", LrcTest.lines(l.lines));
        eq(null, l.match);
        eq(null, l.problem);
        no(l.chosen);
        yes(new File(file.getParentFile(), "First Light.lrc").delete());
        beside("First Light.LRC", "[00:01.00]Loud");
        is(SongLyrics.State.SYNCED, SongLyrics.Source.FILE, "First Light.LRC", find(song));
        yes(new File(file.getParentFile(), "First Light.LRC").delete());
        is(SongLyrics.State.SYNCED, SongLyrics.Source.TAGS, "The file's tags", finder.kept(song));
        is(SongLyrics.State.SYNCED, SongLyrics.Source.TAGS, "The file's tags", find(song));
        eq(0, server.requests.size() + extra.asked.size() + soFar.size());

        tagged(" ");
        eq(null, finder.kept(song));
        l = find(song);
        is(SongLyrics.State.SYNCED, SongLyrics.Source.LRCLIB, "LRCLIB", l);
        eq("lrclib:1", l.match.id);
        eq(0, extra.asked.size());

        server.forget();
        Track other = Track.wanted("Second Wind", ARTIST);
        l = find(other);
        is(SongLyrics.State.SYNCED, SongLyrics.Source.EXTENSION, "Extra lyrics", l);
        eq(null, l.match);
        eq(Collections.singletonList(other), extra.asked);
    }

    void plainLyricsShowUntilThereAreSyncedOnes() throws Exception {
        start();
        withExtension();
        beside("First Light.lrc", PLAIN);
        tagged("Plain tags");
        server.song(TITLE, ARTIST, 181, "Plain LRCLIB", null);
        extra.answer = "{\"plainLyrics\":\"[00:05.00]From the extension\"}";
        is(SongLyrics.State.PLAIN, SongLyrics.Source.FILE, "First Light.lrc", finder.kept(song));
        is(SongLyrics.State.SYNCED, SongLyrics.Source.EXTENSION, "Extra lyrics", find(song));
        eq(1, soFar.size());
        is(SongLyrics.State.PLAIN, SongLyrics.Source.FILE, "First Light.lrc", soFar.get(0));

        extra.answer = "{\"plainLyrics\":\"More plain ones\"}";
        SongLyrics l = finder.find(song, true, null);
        is(SongLyrics.State.PLAIN, SongLyrics.Source.FILE, "First Light.lrc", l);
        eq(null, l.problem);

        // LRCLIB reports its own while it looks for better ones.
        Track video = Track.youtube("aaaaaaaaaaa", "The Samples - First Light (Official Video)", "Some Label", 181_000, null);
        is(SongLyrics.State.PLAIN, SongLyrics.Source.LRCLIB, "LRCLIB", find(video));
        eq(1, soFar.size());
        eq("-1 Plain LRCLIB", LrcTest.lines(soFar.get(0).lines));
    }

    void anInstrumentalEndsTheSearch() throws Exception {
        start();
        withExtension();
        server.song(TITLE, ARTIST, 181, null, null);
        extra.answer = "{\"plainLyrics\":\"Words\"}";
        is(SongLyrics.State.INSTRUMENTAL, SongLyrics.Source.LRCLIB, "LRCLIB", find(song));
        is(SongLyrics.State.INSTRUMENTAL, SongLyrics.Source.LRCLIB, "LRCLIB", finder.kept(song));
        eq(0, extra.asked.size() + soFar.size());
        // Someone who wrote the words into the file knows better.
        tagged(PLAIN);
        is(SongLyrics.State.PLAIN, SongLyrics.Source.TAGS, "The file's tags", find(song));
    }

    // What's kept

    void answersAreKept() throws Exception {
        start();
        withExtension();
        server.song(TITLE, ARTIST, 181, PLAIN, SYNCED);
        eq(null, finder.kept(song));
        find(song);
        Track missing = Track.wanted("Second Wind", ARTIST);
        none(find(missing));
        int asked = server.requests.size();
        eq(1, extra.asked.size());
        for (int i = 0; i < 2; i++) {
            is(SongLyrics.State.SYNCED, SongLyrics.Source.LRCLIB, "LRCLIB", finder.kept(song));
            is(SongLyrics.State.SYNCED, SongLyrics.Source.LRCLIB, "LRCLIB", find(song));
            none(finder.kept(missing));
            none(find(missing));
            restart(0);
        }
        eq(asked, server.requests.size());
        eq(1, extra.asked.size());

        // Someone may have added them meanwhile.
        clock.addAndGet(3 * DAY);
        eq(null, finder.kept(missing));
        server.song("Second Wind", ARTIST, 200, PLAIN, null);
        is(SongLyrics.State.PLAIN, SongLyrics.Source.LRCLIB, "LRCLIB", find(missing));
        clock.addAndGet(7 * DAY);
        eq(null, finder.kept(missing));
        is(SongLyrics.State.SYNCED, SongLyrics.Source.LRCLIB, "LRCLIB", finder.kept(song));
        clock.addAndGet(50 * DAY);
        eq(null, finder.kept(song));
    }

    void anotherTryAsksEveryoneAgain() throws Exception {
        start();
        withExtension();
        none(find(song));
        server.song(TITLE, ARTIST, 181, PLAIN, SYNCED);
        extra.answer = "{\"syncedLyrics\":\"" + SYNCED.replace("\n", "\\n") + "\"}";
        none(find(song));
        is(SongLyrics.State.SYNCED, SongLyrics.Source.LRCLIB, "LRCLIB", finder.find(song, true, null));

        // When nobody answers, what was found before is still there.
        server.instead.add(new MusicException(MusicException.OFFLINE, "LRCLIB can't be reached."));
        SongLyrics l = finder.find(song, true, null);
        is(SongLyrics.State.SYNCED, SongLyrics.Source.LRCLIB, "LRCLIB", l);
        eq(null, l.problem);
    }

    void aSourceThatDoesntAnswerIsAProblem() throws Exception {
        start();
        withExtension();
        server.instead.add(new MusicException(MusicException.OFFLINE, "LRCLIB can't be reached."));
        SongLyrics l = find(song);
        none(l);
        eq(MusicException.OFFLINE, l.problem.code);
        eq(null, finder.kept(song));

        tagged(PLAIN);
        server.instead.add(new Http.Reply(429, "", "60"));
        l = find(song);
        is(SongLyrics.State.PLAIN, SongLyrics.Source.TAGS, "The file's tags", l);
        eq(MusicException.RATE_LIMITED, l.problem.code);
        eq(null, soFar.get(0).problem);

        // It's none any more once someone else has synced ones.
        extra.answer = "{\"syncedLyrics\":\"[00:01.00]Extra\"}";
        l = finder.find(song, true, null);
        is(SongLyrics.State.SYNCED, SongLyrics.Source.EXTENSION, "Extra lyrics", l);
        eq(null, l.problem);
        eq(1, server.requests.size() - 1);
    }

    void anExtensionCanHaveNoLyrics() throws Exception {
        start();
        withExtension();
        Track[] songs = new Track[7];
        for (int i = 0; i < songs.length; i++) songs[i] = Track.wanted("Song " + i, ARTIST);
        for (String code : new String[]{"not_found", "invalid_request"}) {
            extra.answer = "{\"error\":{\"code\":\"" + code + "\"}}";
            Track t = songs[code.length() % 2];
            eq(null, find(t).problem);
            none(finder.kept(t));
        }
        for (String code : new String[]{"internal", "rate_limited"}) {
            extra.answer = "{\"error\":{\"code\":\"" + code + "\",\"message\":\"Told by the extension.\"}}";
            Track t = songs[2 + code.length() % 2];
            eq("Told by the extension.", find(t).problem.getMessage());
            eq(null, finder.kept(t));
        }
        extra.answer = "{\"error\":{\"code\":\"unsupported\"}}";
        int asked = extra.asked.size();
        eq(null, find(songs[4]).problem);
        none(find(songs[5]));
        none(finder.kept(songs[5]));
        eq(asked + 1, extra.asked.size());
        extra.answer = "{\"syncedLyrics\":\"[00:01.00]Extra\"}";
        restart(0);
        is(SongLyrics.State.SYNCED, SongLyrics.Source.EXTENSION, "Extra lyrics", find(songs[5]));

        // What it said counts only while the user wants it there.
        extensions.revoke(EXT);
        none(finder.kept(songs[5]));
        none(find(songs[6]));
        eq(asked + 2, extra.asked.size());
        none(new LyricsFinder(app, null, server, clock::get, 0, 0).find(songs[6], false, null));
    }

    // Skipping

    void aSkippedSongIsNeverLookedUp() throws Exception {
        start();
        restart(300);
        eq(null, finder.kept(song));
        Thread me = Thread.currentThread();
        Thread skip = new Thread(() -> {
            try {
                Thread.sleep(100);
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
            me.interrupt();
        });
        skip.start();
        long start = System.nanoTime();
        fails(MusicException.CANCELLED, () -> find(song));
        yes(Thread.interrupted());
        between(0.05, 0.29, (System.nanoTime() - start) / 1e9);
        eq(0, server.requests.size());

        // The wait begins with the first call for a song, and there's none for one who asks for another try.
        Track next = Track.wanted("Second Wind", ARTIST);
        eq(null, finder.kept(next));
        Thread.sleep(200);
        start = System.nanoTime();
        none(find(next));
        between(0.05, 0.25, (System.nanoTime() - start) / 1e9);
        start = System.nanoTime();
        finder.find(song, true, null);
        finder.undo(Track.wanted("Third Rail", ARTIST));
        between(0, 0.2, (System.nanoTime() - start) / 1e9);
        // What's on the device doesn't wait for anything.
        beside("First Light.lrc", SYNCED);
        start = System.nanoTime();
        find(next);
        find(song);
        between(0, 0.2, (System.nanoTime() - start) / 1e9);
    }

    void aStoppedSearchTellsNothing() throws Exception {
        start();
        server.song(TITLE, ARTIST, 181, PLAIN, null);
        Thread me = Thread.currentThread();
        server.meanwhile = me::interrupt;
        fails(MusicException.CANCELLED, () -> find(song));
        yes(Thread.interrupted());
        eq(0, soFar.size());
        server.meanwhile = null;
        eq(null, finder.kept(song));
        is(SongLyrics.State.PLAIN, SongLyrics.Source.LRCLIB, "LRCLIB", find(song));
    }

    // What the user changes

    void aWrongMatchCanBeFixed() throws Exception {
        start();
        beside("First Light.lrc", "[00:09.00]Something else");
        server.song(TITLE, ARTIST, 181, PLAIN, SYNCED).song("First Light (Live)", ARTIST, 240, PLAIN, "[00:20.00]Paper boats").song(TITLE, "Someone Else", 200, PLAIN, null);
        finder.shift(song, 500);
        List<LyricsMatch> found = finder.search("first light", "");
        eq(3, found.size());
        eq(Arrays.asList("lrclib:1", "lrclib:2", "lrclib:3"), Arrays.asList(found.get(0).id, found.get(1).id, found.get(2).id));
        eq(1, finder.search(TITLE, "else").size());

        // As a page sends it back.
        SongLyrics l = finder.pick(song, LyricsMatch.fromJson(Json.parse(found.get(1).toJson().toString())));
        int asked = server.requests.size();
        for (int i = 0; i < 2; i++) {
            is(SongLyrics.State.SYNCED, SongLyrics.Source.LRCLIB, "LRCLIB", l);
            eq("20000 Paper boats", LrcTest.lines(l.lines));
            eq("First Light (Live)", l.match.title);
            eq(0L, l.shiftMs);
            yes(l.chosen);
            // Also for another try, after a restart, without a connection, and a year later.
            clock.addAndGet(365 * DAY);
            restart(0);
            l = i == 0 ? finder.find(song, true, null) : finder.kept(song);
        }
        l = finder.none(song);
        none(l);
        yes(l.chosen);
        restart(0);
        l = find(song);
        none(l);
        yes(l.chosen);
        eq(asked, server.requests.size());
        // Another recording of the song is another song.
        no(find(Track.wanted(TITLE, ARTIST)).chosen);

        l = finder.undo(song);
        is(SongLyrics.State.SYNCED, SongLyrics.Source.FILE, "First Light.lrc", l);
        no(l.chosen);
        eq(0L, l.shiftMs);
        eq(0, new File(app.getFilesDir(), "lyrics").list().length);
        fails(MusicException.INVALID, () -> finder.pick(song, null));
        LyricsMatch silent = new LyricsMatch("lrclib:9", TITLE, ARTIST, "", 0, true, "LRCLIB", new Lyrics(null, null));
        is(SongLyrics.State.INSTRUMENTAL, SongLyrics.Source.LRCLIB, "LRCLIB", finder.pick(song, silent));
        is(SongLyrics.State.INSTRUMENTAL, SongLyrics.Source.LRCLIB, "LRCLIB", finder.kept(song));
    }

    void undoLooksForThemWhenNothingIsKept() throws Exception {
        start();
        finder.none(song);
        server.song(TITLE, ARTIST, 181, PLAIN, SYNCED);
        is(SongLyrics.State.SYNCED, SongLyrics.Source.LRCLIB, "LRCLIB", finder.undo(song));
        eq(1, server.requests.size());
    }

    void aShiftBelongsToItsLyrics() throws Exception {
        start();
        server.song(TITLE, ARTIST, 181, PLAIN, SYNCED);
        fails(MusicException.INVALID, () -> finder.shift(song, 500));
        find(song);
        SongLyrics l = finder.shift(song, 500);
        eq(500L, l.shiftMs);
        eq(1500L, l.startOf(0));
        is(SongLyrics.State.SYNCED, SongLyrics.Source.LRCLIB, "LRCLIB", l);
        no(l.chosen);
        restart(0);
        eq(500L, find(song).shiftMs);
        eq(LyricsFinder.MAX_SHIFT_MS, finder.shift(song, Long.MAX_VALUE).shiftMs);
        eq(-LyricsFinder.MAX_SHIFT_MS, finder.shift(song, Long.MIN_VALUE).shiftMs);
        eq(-250L, finder.shift(song, -250).shiftMs);

        // The same words at the same times count as the same lyrics, wherever they come from.
        beside("First Light.lrc", SYNCED);
        eq(-250L, finder.kept(song).shiftMs);
        beside("First Light.lrc", "[00:02.00]Paper boats\n[00:04.00]Go by");
        eq(0L, finder.kept(song).shiftMs);
        yes(new File(file.getParentFile(), "First Light.lrc").delete());
        eq(-250L, finder.kept(song).shiftMs);
        Track plain = Track.wanted("Second Wind", ARTIST);
        server.song("Second Wind", ARTIST, 200, PLAIN, null);
        find(plain);
        fails(MusicException.INVALID, () -> finder.shift(plain, 500));

        l = finder.pick(song, finder.search(TITLE, ARTIST).get(0));
        eq(0L, l.shiftMs);
        l = finder.shift(song, 750);
        eq(750L, l.shiftMs);
        yes(l.chosen);
        l = finder.undo(song);
        eq(0L, l.shiftMs);
        finder.shift(song, 100);
        eq(0L, finder.shift(song, 0).shiftMs);
        eq(0, new File(app.getFilesDir(), "lyrics").list().length);
    }

    void aFullDiskOnlyLosesTheChange() throws Exception {
        start();
        server.song(TITLE, ARTIST, 181, PLAIN, SYNCED);
        yes(app.getFilesDir().createNewFile());
        yes(app.getCacheDir().createNewFile());
        is(SongLyrics.State.SYNCED, SongLyrics.Source.LRCLIB, "LRCLIB", find(song));
        fails(MusicException.STORAGE, () -> finder.none(song));
        fails(MusicException.STORAGE, () -> finder.setOnline(false));
        yes(finder.online());
        yes(app.getFilesDir().delete());
        finder.none(song);
        yes(find(song).chosen);
        for (File f : new File(app.getFilesDir(), "lyrics").listFiles()) Disk.write(f, utf8("{\"none\":tr"));
        no(find(song).chosen);
    }

    // The online search

    void theUserCanSwitchTheSearchOff() throws Exception {
        start();
        withExtension();
        server.song(TITLE, ARTIST, 181, PLAIN, SYNCED);
        yes(finder.online());
        find(song);
        finder.setOnline(false);
        int asked = server.requests.size();
        restart(0);
        no(finder.online());
        fails(MusicException.SWITCHED_OFF, () -> finder.search(TITLE, ARTIST));
        Track other = Track.wanted("Second Wind", ARTIST);
        SongLyrics l = finder.find(other, true, null);
        none(l);
        eq(null, l.problem);
        none(finder.kept(other));
        // What was found stays, and extensions have a switch of their own.
        is(SongLyrics.State.SYNCED, SongLyrics.Source.LRCLIB, "LRCLIB", finder.kept(song));
        is(SongLyrics.State.SYNCED, SongLyrics.Source.LRCLIB, "LRCLIB", finder.find(song, true, null));
        eq(asked, server.requests.size());
        eq(1, extra.asked.size());
        finder.setOnline(true);
        eq(null, finder.kept(other));
        eq(1, finder.search(TITLE, ARTIST).size());
    }

    void theSearchTakesWhatTheUserTyped() throws Exception {
        start();
        server.song(TITLE, ARTIST, 181, PLAIN, SYNCED);
        for (String empty : new String[]{"", " \n", null}) fails(MusicException.INVALID, () -> finder.search(empty, ARTIST));
        eq(1, finder.search(" First\tLight ", null).size());
        eq("search?track_name=First Light", server.requests.get(0));
        // Everything in one field, and more than LRCLIB has.
        eq(1, finder.search("The Samples First Light", "").size());
        eq(1, finder.search("First Light (feat. Bob) [Lyrics]", "Samples").size());
        eq(0, finder.search("Second Wind", ARTIST).size());
        eq("search?q=Second Wind The Samples", server.requests.get(server.requests.size() - 1));
        eq("Player v1.2 (https://github.com/GodFist-MAX/AYN-Thor-Projects)", server.headers.get("User-Agent"));
        server.instead.add(new MusicException(MusicException.TIMEOUT, "LRCLIB took too long to answer."));
        fails(MusicException.TIMEOUT, () -> finder.search(TITLE, ARTIST));
    }

    // The song

    void theLibraryFillsInWhatAnAppLeavesOut() throws Exception {
        start();
        Track empty = Track.local(7, "", "", "", 0);
        eq(song, finder.songOf(empty));
        eq(song, finder.songOf(Track.local(7, "", "<unknown>", "", 5)));
        eq(Track.local(7, "My name for it", ARTIST, "Dawn", 181_000), finder.songOf(Track.local(7, "My name for it", "", "", 0)));
        server.song(TITLE, ARTIST, 181, PLAIN, SYNCED);
        is(SongLyrics.State.SYNCED, SongLyrics.Source.LRCLIB, "LRCLIB", find(empty));
        finder.shift(song, 500);
        eq(500L, finder.kept(empty).shiftMs);

        device.song(8, new File(dir, "music/03 The Samples - First Light.ogg"), "03 The Samples - First Light", "<unknown>", null, 181_000);
        Track named = finder.songOf(Track.local(8, "", "", "", 0));
        eq(TITLE, named.title);
        eq(ARTIST, named.artist);
        eq("", named.album);
        // Nobody is asked about a song that has only a title.
        device.song(9, new File(dir, "music/First Light"), "First Light", "<unknown>", "<unknown>", 181_000);
        beside("First Light.lrc", PLAIN);
        server.requests.clear();
        is(SongLyrics.State.PLAIN, SongLyrics.Source.FILE, "First Light.lrc", find(Track.local(9, "", "", "", 0)));
        eq(0, server.requests.size());

        // Without the permission, or when the song is gone, the track is all there is.
        app.mayReadSongs = false;
        eq(empty, finder.songOf(empty));
        none(find(empty));
        eq(song, finder.songOf(song));
        is(SongLyrics.State.SYNCED, SongLyrics.Source.LRCLIB, "LRCLIB", find(song));
        app.mayReadSongs = true;
        Track gone = Track.local(99, TITLE, ARTIST, "", 0);
        eq(gone, finder.songOf(gone));
    }

    void videosAreLookedUpAsTheirSong() throws Exception {
        start();
        withExtension();
        server.song(TITLE, ARTIST, 181, PLAIN, SYNCED);
        Track video = Track.youtube("aaaaaaaaaaa", "The Samples - First Light (Official Video)", "Some Label", 181_000, "https://example.com/1.jpg");
        Track want = new Track("aaaaaaaaaaa", TITLE, ARTIST, "", 181_000, null, "https://example.com/1.jpg", Track.YOUTUBE, null, "aaaaaaaaaaa");
        eq(want, finder.songOf(video));
        is(SongLyrics.State.SYNCED, SongLyrics.Source.LRCLIB, "LRCLIB", find(video));
        // An intro can make each video different.
        finder.shift(video, 7000);
        Track second = Track.youtube("bbbbbbbbbbb", "The Samples - First Light", "Some Label", 181_000, null);
        eq(0L, find(second).shiftMs);
        eq(7000L, find(video).shiftMs);

        // An extension gets the song, too, and knows its own tracks by their ID.
        JSONObject own = new JSONObject().put("id", "t1").put("title", "The Samples - Second Wind [Lyrics]").put("artist", "Uploads").put("source", "soundcloud").put("uri", "https://example.com/t1");
        find(Track.fromJson(own));
        Track asked = extra.asked.get(0);
        eq("t1", asked.id);
        eq("The Samples - Second Wind", asked.artist + " - " + asked.title);
        eq("https://example.com/t1", asked.uri);
    }
}
