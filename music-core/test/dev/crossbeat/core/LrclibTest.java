package dev.crossbeat.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;

/** Which lyrics belong to a song, and how LRCLIB is asked for them. */
final class LrclibTest extends Test {
    private static final String TITLE = "First Light", ARTIST = "The Samples", PLAIN = "Paper boats\nGo by", SYNCED = "[00:01.00]Paper boats\n[00:04.00]Go by";

    private final LyricsServer server = new LyricsServer();
    private final Lrclib lrclib = new Lrclib(server, "Test v1 (https://example.com)", 0);
    private final List<LyricsMatch> soFar = new ArrayList<>();

    private static Track song(String title, String artist, int seconds) {
        return Track.local(7, title, artist, "", seconds * 1000L);
    }

    private LyricsMatch find(Track song) throws MusicException {
        soFar.clear();
        return lrclib.find(song, soFar::add);
    }

    /** What it finds for this song: the match's number with s, p, or i for synced, plain, or instrumental, or null. */
    private String found(String title, String artist, int seconds) throws MusicException {
        LyricsMatch m = find(song(title, artist, seconds));
        return m == null ? null : m.id.replace("lrclib:", "") + (m.instrumental ? "i" : m.synced ? "s" : "p");
    }

    void aRequestSaysWhoAsksAndNotMoreThanItHasTo() throws Exception {
        server.song(TITLE, ARTIST, 181, PLAIN, SYNCED);
        LyricsMatch m = find(Track.local(7, TITLE, ARTIST, "Dawn (Deluxe)", 181_400));
        eq(Collections.singletonList("get?track_name=First Light&artist_name=The Samples&duration=181"), server.requests);
        eq("Test v1 (https://example.com)", server.headers.get("User-Agent"));
        eq(2, server.headers.size());
        eq("lrclib:1", m.id);
        eq(TITLE, m.title);
        eq(ARTIST, m.artist);
        eq("Dawn", m.album);
        eq(181_000L, m.durationMs);
        eq("LRCLIB", m.sourceName);
        eq(SYNCED, m.lyrics.syncedLyrics);
        yes(m.synced);
        eq(0, soFar.size());
    }

    void plainLyricsComeWhileItLooksForSyncedOnes() throws Exception {
        server.song(TITLE, ARTIST, 181, PLAIN, null).song("First Light (Single)", ARTIST, 180.4, PLAIN, SYNCED);
        eq("2s", found(TITLE, ARTIST, 181));
        eq(1, soFar.size());
        eq(PLAIN, soFar.get(0).lyrics.plainLyrics);
        eq("search?track_name=First Light&artist_name=The Samples", server.requests.get(1));
        server.forget();
        server.song(TITLE, ARTIST, 181, PLAIN, null).song(TITLE, ARTIST, 240, "Other words", null);
        eq("1p", found(TITLE, ARTIST, 181));
    }

    void aTitleAloneIsNotEnough() throws Exception {
        server.song(TITLE, "Someone Else", 181, PLAIN, SYNCED).song("Second Light", ARTIST, 181, PLAIN, SYNCED).song("Light", ARTIST, 181, PLAIN, SYNCED);
        eq(null, found(TITLE, ARTIST, 181));
        eq(null, found(TITLE, ARTIST, 0));
        eq(null, Lrclib.best(lrclib.search(TITLE, ""), song(TITLE, ARTIST, 181)));
        eq("1s", found(TITLE, "Someone Else feat. The Samples", 181));
    }

    void anotherLengthIsAnotherRecording() throws Exception {
        server.song(TITLE, ARTIST, 200, null, SYNCED);
        eq("1s", found(TITLE, ARTIST, 198));
        // Its words are the same, but they are sung at other times.
        eq("1p", found(TITLE, ARTIST, 181));
        LyricsMatch m = find(song(TITLE, ARTIST, 181));
        eq(null, m.lyrics.syncedLyrics);
        eq("Paper boats\nGo by\n", m.lyrics.plainLyrics);
        eq(200_000L, m.durationMs);
        eq(null, found(TITLE, ARTIST, 100));
        // The closest one wins, and synced lyrics before plain ones.
        server.song(TITLE, ARTIST, 199, PLAIN, SYNCED).song(TITLE, ARTIST, 201, PLAIN, null);
        eq("2s", found(TITLE + "!", ARTIST, 199));
        eq("1s", found(TITLE + "!", ARTIST, 201));
        // LRCLIB takes no more than an hour, so a longer one is only searched for.
        server.requests.clear();
        eq(null, found(TITLE, ARTIST, 3601));
        eq(1, server.requests.size());
    }

    void anUnknownLengthFitsWhenThereIsOnlyOneRecording() throws Exception {
        server.song(TITLE, ARTIST, 200, PLAIN, SYNCED).song(TITLE, ARTIST, 203, PLAIN, SYNCED);
        eq("1s", found(TITLE, ARTIST, 0));
        server.song(TITLE, ARTIST, 260, PLAIN, SYNCED);
        eq("1p", found(TITLE, ARTIST, 0));
        eq(3, server.requests.size() + 1);
    }

    void titlesMaySayMoreWhenTheLengthIsTheSame() throws Exception {
        server.song("First Light (From \"Dawn\")", ARTIST, 181, PLAIN, SYNCED);
        eq("1s", found(TITLE, ARTIST, 181));
        eq("1s", found("First Light - Single Version", ARTIST, 180));
        eq(null, found(TITLE, ARTIST, 195));
        server.forget();
        // Here it does say something: the one with the words isn't an instrumental.
        server.song("First Light (Instrumental)", ARTIST, 181, null, null);
        eq(null, found(TITLE, ARTIST, 181));
        eq("1i", found("First Light (Instrumental)", ARTIST, 181));
        server.forget();
        server.song(TITLE, ARTIST, 181, null, null).song(TITLE, ARTIST, 181, PLAIN, null);
        eq("2p", Lrclib.best(lrclib.search(TITLE, ARTIST), song(TITLE, ARTIST, 181)).id.replace("lrclib:", "") + "p");
        eq("1i", found(TITLE, ARTIST, 182));
        eq(null, found(TITLE, ARTIST, 240 + 40));
    }

    void additionsAndOtherArtistsDontHideASong() throws Exception {
        server.song(TITLE, ARTIST, 181, PLAIN, SYNCED);
        eq("1s", found("First Light (feat. Bob) [Official Video]", "The Samples, Bob", 181));
        eq("search?track_name=First Light&artist_name=The Samples", server.requests.get(1));
        eq("1s", found("FIRST LIGHT!", "samples", 181));
    }

    void whatItCantReadIsAnError() throws Exception {
        Track song = song(TITLE, ARTIST, 181);
        String deep = "[".repeat(5000) + "]".repeat(5000);
        for (String body : new String[]{"", "<html>", "{\"id\":1", "null", deep}) {
            server.instead.add(new Http.Reply(200, body));
            fails(MusicException.BAD_RESPONSE, () -> find(song));
            server.instead.addAll(Arrays.asList(new Http.Reply(404, "{}"), new Http.Reply(200, body)));
            fails(MusicException.BAD_RESPONSE, () -> find(song));
        }
        for (int status : new int[]{500, 302, 403}) {
            server.instead.add(new Http.Reply(status, "{}"));
            fails(MusicException.BAD_RESPONSE, () -> find(song));
        }
        for (String code : new String[]{MusicException.OFFLINE, MusicException.TIMEOUT}) {
            server.instead.add(new MusicException(code, "LRCLIB can't be reached."));
            fails(code, () -> find(song));
        }
        // It refuses some titles, and has records that say nothing.
        server.instead.add(new Http.Reply(400, "{\"code\":400}"));
        server.instead.add(new Http.Reply(200, "[null,7,{},{\"id\":\"x\",\"trackName\":\"First Light\"},{\"id\":3,\"trackName\":\"First Light\",\"artistName\":\"The Samples\",\"duration\":181,\"plainLyrics\":null}]"));
        eq(null, find(song));
        eq(0, server.instead.size());
    }

    void oversizedAnswersAreCut() throws Exception {
        StringBuilder b = new StringBuilder("[");
        for (int i = 0; i < 100; i++) b.append(i == 0 ? "" : ",").append("{\"id\":").append(i).append(",\"trackName\":\"").append("x".repeat(9000)).append("\",\"duration\":1e300,\"plainLyrics\":\"La\"}");
        server.instead.add(new Http.Reply(200, b.append("]").toString()));
        List<LyricsMatch> all = lrclib.search("x", null);
        eq(20, all.size());
        eq(Track.MAX_TEXT, all.get(0).title.length());
        eq(0L, all.get(0).durationMs);
    }

    void requestsComeOneAfterAnotherWithAPause() throws Exception {
        Lrclib slow = new Lrclib(server, "Test", 40);
        server.meanwhile = () -> rest(30);
        List<Thread> threads = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            Thread t = new Thread(() -> {
                try {
                    slow.search(TITLE, ARTIST);
                } catch (MusicException e) {
                    throw new IllegalStateException(e);
                }
            });
            t.start();
            threads.add(t);
        }
        for (Thread t : threads) t.join();
        eq(4, server.requests.size());
        for (int i = 2; i < 8; i += 2) between(39, 2000, server.times.get(i) - server.times.get(i - 1));
    }

    private static void rest(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    void itWaitsForAsLongAsItsTold() throws Exception {
        server.song(TITLE, ARTIST, 181, PLAIN, SYNCED);
        for (int status : new int[]{429, 503}) {
            server.times.clear();
            server.instead.add(new Http.Reply(status, "slow down", "1"));
            eq("1s", found(TITLE, ARTIST, 181));
            between(1000, 1700, server.times.get(2) - server.times.get(1));
        }
        // Twice is enough.
        server.instead.addAll(Arrays.asList(new Http.Reply(503, "", "0"), new Http.Reply(503, "")));
        fails(MusicException.BAD_RESPONSE, () -> find(song(TITLE, ARTIST, 181)));
        rest(1400);

        server.requests.clear();
        server.instead.add(new Http.Reply(429, "", "100"));
        yes(fails(MusicException.RATE_LIMITED, () -> find(song(TITLE, ARTIST, 181))).getMessage().matches(".* in [23] minutes\\."));
        // Until then nothing is sent at all.
        fails(MusicException.RATE_LIMITED, () -> lrclib.search(TITLE, ARTIST));
        eq(1, server.requests.size());
    }

    void withoutATimeItWaitsAMinute() throws Exception {
        for (String after : new String[]{null, "soon", "Wed, 30 Dec 2026 12:00:00 GMT"}) {
            Lrclib other = new Lrclib(server, "Test", 0);
            server.instead.add(new Http.Reply(429, "", after));
            yes(fails(MusicException.RATE_LIMITED, () -> other.search(TITLE, ARTIST)).getMessage().matches(".* in (a minute|2 minutes)\\."));
        }
        Lrclib other = new Lrclib(server, "Test", 0);
        server.instead.add(new Http.Reply(429, "", "99999999"));
        yes(fails(MusicException.RATE_LIMITED, () -> other.search(TITLE, ARTIST)).getMessage().matches(".* in (6\\d|7\\d) minutes\\."));
        eq(4, server.requests.size());
    }

    void anInterruptEndsTheWait() throws Exception {
        CountDownLatch sent = new CountDownLatch(1), answer = new CountDownLatch(1);
        server.meanwhile = () -> {
            sent.countDown();
            try {
                answer.await();
            } catch (InterruptedException e) {
                // The real connection goes on, too.
                Thread.currentThread().interrupt();
            }
        };
        String[] codes = new String[2];
        Thread[] threads = new Thread[2];
        for (int i = 0; i < 2; i++) {
            int n = i;
            threads[i] = new Thread(() -> {
                try {
                    lrclib.search(TITLE, n == 0 ? ARTIST : "Someone");
                } catch (MusicException e) {
                    codes[n] = Thread.currentThread().isInterrupted() ? e.code : "not interrupted";
                }
            });
            threads[i].start();
            if (i == 0) sent.await();
        }
        rest(50);
        for (int i = 1; i >= 0; i--) {
            threads[i].interrupt();
            threads[i].join(2000);
            eq(MusicException.CANCELLED, codes[i]);
        }
        answer.countDown();
        // The one that was waiting for its turn is never sent, and the next one is.
        lrclib.search("Second Wind", ARTIST);
        eq(Arrays.asList("search?track_name=First Light&artist_name=The Samples", "search?track_name=Second Wind&artist_name=The Samples"), server.requests);
    }
}
