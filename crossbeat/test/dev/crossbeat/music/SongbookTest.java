package dev.crossbeat.music;

import android.media.AudioManager;
import android.media.MediaPlayer;
import android.os.Handler;

import dev.crossbeat.core.LanguageModel;
import dev.crossbeat.core.LineExtra;
import dev.crossbeat.core.LyricsMatch;
import dev.crossbeat.core.Made;
import dev.crossbeat.core.MusicException;
import dev.crossbeat.core.PlayHistory;
import dev.crossbeat.core.SongLyrics;
import dev.crossbeat.core.Track;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.function.Consumer;

/** Which lyrics are on the screen when, with a core that answers what a test tells it to. The lyrics are made up. */
final class SongbookTest extends Test {
    private static final String KETTLE = "[00:02.00]Good morning, kettle\n[00:05.00]Good morning, spoon",
            PLAIN = "Good morning, kettle\nGood morning, spoon", RAIN = "[00:01.00]Rain on the radio\n[00:03.00]Rain on the roof";

    private static final class Fake extends Songbook.Core {
        final List<String> asked = Collections.synchronizedList(new ArrayList<>());
        /** By title. */
        final Map<String, SongLyrics> kept = new ConcurrentHashMap<>(), found = new ConcurrentHashMap<>(), soFar = new ConcurrentHashMap<>();
        /** Its search doesn't come to an end by itself. */
        volatile String endless = "";
        final CountDownLatch interrupted = new CountDownLatch(1);
        volatile boolean useful, broken;
        volatile LanguageModel.State japanese = LanguageModel.State.READY;
        volatile long done = -1;

        Fake() {
            super(null, null);
        }

        @Override
        SongLyrics kept(Track t) {
            asked.add("kept " + t.title);
            return kept.get(t.title);
        }

        @Override
        SongLyrics find(Track t, boolean again, Consumer<SongLyrics> show) throws MusicException {
            asked.add((again ? "again " : "find ") + t.title);
            if (soFar.containsKey(t.title)) show.accept(soFar.get(t.title));
            if (endless.equals(t.title)) {
                try {
                    Thread.sleep(60_000);
                } catch (InterruptedException e) {
                    interrupted.countDown();
                    throw new MusicException(MusicException.CANCELLED, "Stopped");
                }
            }
            return found.getOrDefault(t.title, SongLyrics.of("", ""));
        }

        @Override
        SongLyrics pick(Track t, LyricsMatch m) throws MusicException {
            asked.add("pick " + t.title);
            if (broken) throw new MusicException(MusicException.STORAGE, "Couldn't save that");
            return SongLyrics.of(RAIN, "LRCLIB");
        }

        @Override
        SongLyrics none(Track t) {
            asked.add("none " + t.title);
            return SongLyrics.of("", "");
        }

        @Override
        SongLyrics undo(Track t) {
            asked.add("undo " + t.title);
            return found.get(t.title);
        }

        @Override
        SongLyrics shift(Track t, long ms) throws MusicException {
            asked.add("shift " + t.title + " " + ms);
            if (broken) throw new MusicException(MusicException.STORAGE, "Couldn't save that");
            return Made.shifted(KETTLE, ms);
        }

        @Override
        void target(String code) {
            asked.add("target " + code);
        }

        @Override
        void online(boolean on) {
            asked.add("online " + on);
        }

        @Override
        boolean useful(SongLyrics l) {
            return useful;
        }

        @Override
        List<LanguageModel> missing(SongLyrics l) {
            return japanese == LanguageModel.State.READY ? Collections.emptyList() : models();
        }

        @Override
        List<LineExtra> translate(SongLyrics l) {
            asked.add("translate");
            return Collections.nCopies(l.lines.size(), Made.extra(japanese == LanguageModel.State.READY ? "Hello" : null, "konnichiwa"));
        }

        @Override
        List<LanguageModel> models() {
            return Collections.singletonList(Made.model("ja", "Japanese", 48_000_000, japanese, done));
        }

        @Override
        void download(LanguageModel m) {
            asked.add("download " + m.code);
            japanese = LanguageModel.State.DOWNLOADING;
        }
    }

    private final App app = new App();
    private final Fake core = new Fake();
    private Songbook book;
    /** How often the screen heard about something, and how often there was nothing under the lines then. */
    private int heard, bare;
    /** A screen with the lyrics. */
    private final Songbook.Reader reader = new Songbook.Reader() {
        @Override
        public void onLyrics() {
            heard++;
            if (book.extras() == null) bare++;
        }

        @Override
        public String where() {
            return "";
        }
    };

    private static Track song(int id, String title) {
        return Track.local(id, title, "Kite Theory", "Signal", 180_000);
    }

    /** Plays the first of these, in an app that has just started. */
    private void play(String... titles) throws Exception {
        App.get = app;
        app.files = dir;
        app.resolver = new SampleFiles();
        app.slow = app.io;
        app.services.put(AudioManager.class, new AudioManager());
        app.prefs = new Prefs(app);
        app.art = new Art(app) {
            @Override
            void large(Track t, LargeReady ready) {}
        };
        app.library = new Library(app);
        app.extensionFiles = new ExtensionFiles(app);
        app.history = new PlayHistory(new File(dir, "played.json"));
        new PlaybackService().onDestroy();
        MediaPlayer.last = null;
        app.playback = new Playback(app);
        book = new Songbook(app, core);
        app.playback.add(book);
        List<Track> all = new ArrayList<>();
        for (String t : titles) all.add(song(all.size() + 1, t));
        app.playback.play(all, 0, "Signal");
    }

    /** One answer can be the start of the next question: from the song's lyrics to their translation it's six. */
    private void settle() throws Exception {
        for (int round = 0; round < 8; round++) {
            drain(book.inOrder, 1);
            drain(app.io, 2);
            Handler.pass(0);
        }
    }

    @Override
    void end() throws Exception {
        book.reading(reader, false);
        app.playback.clear();
        Handler.pass(60_000);
        settle();
        drain(app.disk, 1);
    }

    private static String first(SongLyrics l) {
        return l == null ? null : l.lines.isEmpty() ? "" : l.lines.get(0).text;
    }

    void nobodyIsAskedWhileNoScreenShowsLyrics() throws Exception {
        core.kept.put("Kettle", SongLyrics.of(PLAIN, "The file's tags"));
        play("Kettle");
        settle();
        eq(Arrays.asList("kept Kettle"), core.asked);
        eq("Good morning, kettle", first(book.lyrics()));
        no(book.searching());
    }

    void aScreenWithLyricsStartsTheSearch() throws Exception {
        core.found.put("Kettle", SongLyrics.of(KETTLE, "LRCLIB"));
        play("Kettle");
        settle();
        eq(null, book.lyrics());
        book.reading(reader, true);
        yes(book.searching());
        settle();
        eq(Arrays.asList("kept Kettle", "find Kettle"), core.asked);
        yes(book.verses().synced);
        no(book.searching());
        yes(heard > 0);
        // It's known now, however often the lyrics are opened.
        book.reading(reader, false);
        book.reading(reader, true);
        settle();
        eq(2, core.asked.size());
    }

    void plainLyricsShowWhileItLooksForSyncedOnes() throws Exception {
        core.soFar.put("Kettle", SongLyrics.of(PLAIN, "The file's tags"));
        core.endless = "Kettle";
        play("Kettle", "Rain");
        book.reading(reader, true);
        drain(book.inOrder, 1);
        Handler.pass(0);
        while (book.lyrics() == null) {
            Thread.sleep(5);
            Handler.pass(0);
        }
        eq(SongLyrics.State.PLAIN, book.lyrics().state);
        yes(book.searching());
    }

    void theNextSongStopsTheSearch() throws Exception {
        core.endless = "Kettle";
        core.found.put("Rain", SongLyrics.of(RAIN, "LRCLIB"));
        play("Kettle", "Rain");
        book.reading(reader, true);
        drain(book.inOrder, 1);
        Handler.pass(0);
        while (!core.asked.contains("find Kettle")) Thread.sleep(5);
        app.playback.next();
        core.interrupted.await();
        eq(null, book.lyrics());
        settle();
        eq("Rain on the radio", first(book.lyrics()));
    }

    void theUsersChoiceWinsOverASearchThatStillRuns() throws Exception {
        core.endless = "Kettle";
        play("Kettle");
        book.reading(reader, true);
        drain(book.inOrder, 1);
        Handler.pass(0);
        while (!core.asked.contains("find Kettle")) Thread.sleep(5);
        book.pick(book.track(), null);
        drain(book.inOrder, 1);
        Handler.pass(0);
        core.interrupted.await();
        settle();
        eq("Rain on the radio", first(book.lyrics()));
        no(book.searching());
    }

    void aChoiceBelongsToTheSongItWasMadeFor() throws Exception {
        core.found.put("Rain", SongLyrics.of(KETTLE, "LRCLIB"));
        play("Kettle", "Rain");
        book.reading(reader, true);
        settle();
        Track kettle = book.track();
        app.playback.next();
        book.pick(kettle, null);
        settle();
        yes(core.asked.contains("pick Kettle"));
        eq("Good morning, kettle", first(book.lyrics()));
    }

    void aChoiceThatCouldNotBeSavedChangesNothing() throws Exception {
        core.found.put("Kettle", SongLyrics.of(KETTLE, "LRCLIB"));
        play("Kettle");
        book.reading(reader, true);
        settle();
        core.broken = true;
        book.pick(book.track(), null);
        settle();
        eq("Good morning, kettle", first(book.lyrics()));
        book.shift(700);
        eq(700L, book.shift());
        Handler.pass(1_000);
        settle();
        eq(0L, book.shift());
    }

    void onlyTheEndOfManyStepsIsSaved() throws Exception {
        core.found.put("Kettle", SongLyrics.of(KETTLE, "LRCLIB"));
        play("Kettle");
        book.reading(reader, true);
        settle();
        for (int i = 1; i <= 5; i++) book.shift(i * 100);
        // The screen doesn't wait for that.
        eq(500L, book.shift());
        Handler.pass(1_000);
        settle();
        eq(Arrays.asList("kept Kettle", "find Kettle", "shift Kettle 500"), core.asked);
        eq(500L, book.shift());
        eq(500L, book.lyrics().shiftMs);
    }

    void aSkipRightAfterAStepStillSavesIt() throws Exception {
        core.found.put("Kettle", SongLyrics.of(KETTLE, "LRCLIB"));
        play("Kettle", "Rain");
        book.reading(reader, true);
        settle();
        book.shift(-300);
        app.playback.next();
        settle();
        yes(core.asked.contains("shift Kettle -300"));
        eq(0L, book.shift());
    }

    void undoForgetsTheTimingToo() throws Exception {
        core.found.put("Kettle", SongLyrics.of(KETTLE, "LRCLIB"));
        play("Kettle");
        book.reading(reader, true);
        settle();
        book.shift(400);
        book.undo();
        eq(null, book.lyrics());
        yes(book.searching());
        settle();
        Handler.pass(1_000);
        settle();
        no(core.asked.contains("shift Kettle 400"));
        eq(0L, book.shift());
        eq("Good morning, kettle", first(book.lyrics()));
    }

    void linesAreMovedByTheShift() throws Exception {
        core.found.put("Kettle", SongLyrics.of(KETTLE, "LRCLIB"));
        play("Kettle");
        MediaPlayer.last.ready();
        book.reading(reader, true);
        settle();
        app.playback.seek(3_000);
        eq(0, book.verses().at(book.position()));
        book.now(book.verses().all.get(1));
        eq(-2_000L, book.shift());
        eq(1, book.verses().at(book.position()));
        book.jump(book.verses().all.get(0));
        eq(0L, app.playback.position());
    }

    void theSwitchDecidesWhetherLinesAreTranslated() throws Exception {
        core.useful = true;
        core.found.put("Kettle", SongLyrics.of(KETTLE, "LRCLIB"));
        play("Kettle");
        book.reading(reader, true);
        settle();
        yes(book.useful());
        no(core.asked.contains("translate"));
        eq(null, book.extras());
        book.translates(true);
        yes(book.translating());
        settle();
        eq("Hello", book.extras().get(0).translation);
        no(book.translating());
        book.translates(false);
        eq(null, book.extras());
    }

    void movedLinesKeepTheirTranslation() throws Exception {
        core.useful = true;
        core.found.put("Kettle", SongLyrics.of(KETTLE, "LRCLIB"));
        play("Kettle");
        app.prefs.translate(true);
        book.reading(reader, true);
        settle();
        book.shift(500);
        Handler.pass(1_000);
        settle();
        eq("Hello", book.extras().get(0).translation);
        eq(1, Collections.frequency(core.asked, "translate"));
    }

    void aFinishedDownloadBringsTheTranslation() throws Exception {
        core.useful = true;
        core.japanese = LanguageModel.State.MISSING;
        core.found.put("Kettle", SongLyrics.of(KETTLE, "LRCLIB"));
        play("Kettle");
        app.prefs.translate(true);
        book.reading(reader, true);
        settle();
        // Until then there is only the sound.
        eq(null, book.extras().get(0).translation);
        eq("konnichiwa", book.extras().get(0).romanization);
        eq(LanguageModel.State.MISSING, book.missing().get(0).state);
        book.download(book.missing().get(0));
        settle();
        eq(LanguageModel.State.DOWNLOADING, book.missing().get(0).state);
        core.done = 24_000_000;
        Handler.pass(1_000);
        settle();
        eq(24_000_000L, book.missing().get(0).doneBytes);
        core.japanese = LanguageModel.State.READY;
        Handler.pass(1_000);
        settle();
        eq("Hello", book.extras().get(0).translation);
        eq(0, book.missing().size());
        // Nothing is on its way any more, so it stops asking.
        int before = heard;
        Handler.pass(10_000);
        settle();
        eq(before, heard);
    }

    void linesKeepTheirSoundUntilTheTranslationIsThere() throws Exception {
        core.useful = true;
        core.japanese = LanguageModel.State.MISSING;
        core.found.put("Kettle", SongLyrics.of(KETTLE, "LRCLIB"));
        play("Kettle", "Rain");
        app.prefs.translate(true);
        book.reading(reader, true);
        settle();
        bare = 0;
        book.download(book.missing().get(0));
        settle();
        core.japanese = LanguageModel.State.READY;
        Handler.pass(1_000);
        settle();
        eq("Hello", book.extras().get(0).translation);
        eq(0, bare);
        app.playback.next();
        eq(null, book.extras());
    }

    void anotherLanguageTranslatesThemAgain() throws Exception {
        core.useful = true;
        core.found.put("Kettle", SongLyrics.of(KETTLE, "LRCLIB"));
        play("Kettle");
        app.prefs.translate(true);
        book.reading(reader, true);
        settle();
        book.target("es");
        eq("es", book.target());
        settle();
        eq(2, Collections.frequency(core.asked, "translate"));
        yes(core.asked.indexOf("target es") < core.asked.lastIndexOf("translate"));
    }

    void switchingTheOnlineSearchOnLooksAgain() throws Exception {
        play("Kettle");
        book.reading(reader, true);
        settle();
        eq(SongLyrics.State.NONE, book.lyrics().state);
        core.found.put("Kettle", SongLyrics.of(KETTLE, "LRCLIB"));
        book.online(true);
        settle();
        yes(core.asked.contains("again Kettle"));
        yes(book.verses().synced);
    }
}
