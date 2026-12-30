package dev.crossbeat.music;

import android.Manifest;
import android.media.AudioManager;
import android.media.MediaMetadata;
import android.media.MediaPlayer;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.net.Uri;
import android.os.Handler;
import android.os.SystemClock;

import dev.crossbeat.core.Extension;
import dev.crossbeat.core.PlayHistory;
import dev.crossbeat.core.PlayQueue;
import dev.crossbeat.core.Song;
import dev.crossbeat.core.Track;

import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** What happens to the music when another app, the headphones, a file, or the screen gets in its way. */
final class PlaybackTest extends Test {
    private static final String BAND = "Kite Theory";

    private final App app = new App();
    private final AudioManager audio = new AudioManager();
    private final SampleFiles sample = new SampleFiles();
    /** The extensions at this moment, when the app doesn't know them yet. */
    private volatile List<Extension> now;
    /** The song that made the app ask its extension whether they are still paired. */
    private String checked;

    /** Playback in an app that has just started, with nothing in its queue. */
    private Playback playback() {
        App.get = app;
        app.files = dir;
        app.resolver = sample;
        // So that settle() waits for the files as well.
        app.slow = app.io;
        app.services.put(AudioManager.class, audio);
        app.art = new Art(app) {
            @Override
            void large(Track t, LargeReady ready) {}
        };
        app.library = new Library(app);
        app.extensionFiles = new ExtensionFiles(app) {
            @Override
            List<Extension> now() {
                return now != null ? now : app.extensionList;
            }

            @Override
            void check(Uri song) {
                checked = song.toString();
            }
        };
        app.history = new PlayHistory(new File(dir, "played.json"));
        // Forgets a service that another test asked for.
        new PlaybackService().onDestroy();
        MediaPlayer.GONE.clear();
        MediaPlayer.last = null;
        audio.held = null;
        return app.playback = new Playback(app);
    }

    private static List<Track> songs(int first, String... titles) {
        List<Track> out = new ArrayList<>();
        for (int i = 0; i < titles.length; i++) out.add(Track.local(first + i, titles[i], BAND, "Signal", 180_000));
        return out;
    }

    /** Plays these, with the first one's file open. */
    private Playback playing(String... titles) throws Exception {
        Playback p = playback();
        p.restore();
        settle();
        p.play(songs(1, titles), 0, "Signal");
        MediaPlayer.last.ready();
        is(p, titles[0], Playback.State.PLAYING);
        return p;
    }

    private static void is(Playback p, String title, Playback.State state) {
        eq(title, p.current() == null ? null : p.current().title);
        eq(state, p.state());
        // Only a song that plays makes a sound.
        eq(state == Playback.State.PLAYING && !p.video(), MediaPlayer.last != null && MediaPlayer.last.playing);
    }

    /** Lets the threads in the background and the main thread finish what they hand each other. */
    private void settle() throws Exception {
        for (int round = 0; round < 3; round++) {
            drain(app.io, 2);
            drain(app.disk, 1);
            Handler.pass(0);
        }
    }

    /** All tests share the main thread's queue, and nothing may still be writing when the test's folder goes away. */
    @Override
    void end() throws Exception {
        app.playback.clear();
        Handler.pass(60_000);
        settle();
    }

    private void pass(long ms) throws Exception {
        for (long left = ms; left > 0; left -= 100) {
            SystemClock.now += Math.min(100, left);
            Handler.pass(Math.min(100, left));
            settle();
        }
    }

    // ---- from song to song

    void oneSongFollowsTheOther() throws Exception {
        Playback p = playing("Signal", "Noise");
        eq(1, app.foregroundServices);
        MediaPlayer first = MediaPlayer.last;
        first.finish();
        yes(first.released);
        is(p, "Noise", Playback.State.LOADING);
        MediaPlayer.last.ready();
        is(p, "Noise", Playback.State.PLAYING);
        settle();
        eq(Arrays.asList(Song.key("Noise", BAND), Song.key("Signal", BAND)), app.history.songs());
    }

    void restsAtTheEndWithoutRepeat() throws Exception {
        Playback p = playing("Signal");
        p.queue.setRepeat(PlayQueue.REPEAT_OFF);
        MediaPlayer.last.finish();
        is(p, "Signal", Playback.State.PAUSED);
        eq(0L, p.position());
        eq(null, audio.held);
        p.toggle();
        MediaPlayer.last.ready();
        is(p, "Signal", Playback.State.PLAYING);
    }

    void theRestOfAListJoinsItsQueue() throws Exception {
        Playback p = playing("Signal", "Noise");
        int list = p.list();
        p.rest(songs(3, "Static"), list);
        eq(3, p.queue.size());
        is(p, "Signal", Playback.State.PLAYING);

        // With shuffle, all that is still to come gets mixed. The song that plays stays the first one.
        p.shuffle(true);
        p.rest(songs(4, "Hum"), list);
        yes(p.queue.shuffle());
        eq(0, p.queue.index());
        eq(4, p.queue.size());
        is(p, "Signal", Playback.State.PLAYING);

        p.play(songs(9, "Hiss"), 0, "Another");
        p.rest(songs(5, "Drone"), list);
        eq(1, p.queue.size());
        int cleared = p.list();
        p.clear();
        p.rest(songs(5, "Drone"), cleared);
        yes(p.queue.isEmpty());
    }

    void previousGoesToTheStartOfTheSongFirst() throws Exception {
        Playback p = playing("Signal", "Noise");
        p.next();
        MediaPlayer.last.ready();
        MediaPlayer.last.position = 9000;
        p.previous();
        is(p, "Noise", Playback.State.PLAYING);
        eq(0L, p.position());
        p.previous();
        is(p, "Signal", Playback.State.LOADING);
    }

    void removingTheSongThatPlaysGoesOnWithTheNext() throws Exception {
        Playback p = playing("Signal", "Noise");
        p.remove(0);
        MediaPlayer.last.ready();
        is(p, "Noise", Playback.State.PLAYING);
        p.clear();
        eq(Playback.State.EMPTY, p.state());
        yes(MediaPlayer.last.released);
        eq(null, audio.held);
        yes(app.receivers.isEmpty());
    }

    // ---- other apps and headphones

    void anotherAppsMusicStopsIt() throws Exception {
        Playback p = playing("Signal");
        audio.change(AudioManager.AUDIOFOCUS_LOSS);
        is(p, "Signal", Playback.State.PAUSED);
        audio.change(AudioManager.AUDIOFOCUS_GAIN);
        is(p, "Signal", Playback.State.PAUSED);
    }

    void aCallOnlyInterruptsIt() throws Exception {
        Playback p = playing("Signal");
        audio.change(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT);
        is(p, "Signal", Playback.State.PAUSED);
        audio.change(AudioManager.AUDIOFOCUS_GAIN);
        is(p, "Signal", Playback.State.PLAYING);
        audio.change(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK);
        is(p, "Signal", Playback.State.PLAYING);
    }

    void whatTheUserPausesStaysPaused() throws Exception {
        Playback p = playing("Signal");
        audio.change(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT);
        p.pause();
        audio.change(AudioManager.AUDIOFOCUS_GAIN);
        is(p, "Signal", Playback.State.PAUSED);
        p.resume();
        p.pause();
        audio.change(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT);
        audio.change(AudioManager.AUDIOFOCUS_GAIN);
        is(p, "Signal", Playback.State.PAUSED);
    }

    void waitsWhileACallHasTheSpeaker() {
        Playback p = playback();
        audio.answer = AudioManager.AUDIOFOCUS_REQUEST_DELAYED;
        p.play(songs(1, "Signal"), 0, "");
        MediaPlayer.last.ready();
        is(p, "Signal", Playback.State.PAUSED);
        audio.answer = AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
        audio.change(AudioManager.AUDIOFOCUS_GAIN);
        is(p, "Signal", Playback.State.PLAYING);
    }

    void staysQuietWithoutTheSpeaker() {
        Playback p = playback();
        audio.answer = AudioManager.AUDIOFOCUS_REQUEST_FAILED;
        p.play(songs(1, "Signal"), 0, "");
        MediaPlayer.last.ready();
        is(p, "Signal", Playback.State.PAUSED);
        p.resume();
        is(p, "Signal", Playback.State.PAUSED);
        eq(0, app.foregroundServices);
    }

    void pausesWhenTheHeadphonesComeOut() throws Exception {
        Playback p = playing("Signal");
        app.broadcast(AudioManager.ACTION_AUDIO_BECOMING_NOISY);
        is(p, "Signal", Playback.State.PAUSED);
        yes(app.receivers.isEmpty());
        p.resume();
        is(p, "Signal", Playback.State.PLAYING);
        eq(1, app.receivers.size());
    }

    void headsetButtonsWork() throws Exception {
        Playback p = playing("Signal", "Noise");
        MediaSession s = p.session();
        yes(s.active);
        eq("Signal", s.metadata.getString(MediaMetadata.METADATA_KEY_TITLE));
        s.callback.onPause();
        is(p, "Signal", Playback.State.PAUSED);
        eq(PlaybackState.STATE_PAUSED, s.state.getState());
        s.callback.onPlay();
        is(p, "Signal", Playback.State.PLAYING);
        s.callback.onSeekTo(42_000);
        eq(42_000L, s.state.getPosition());
        s.callback.onSkipToNext();
        MediaPlayer.last.ready();
        is(p, "Noise", Playback.State.PLAYING);
        eq("Noise", s.metadata.getString(MediaMetadata.METADATA_KEY_TITLE));
        eq(PlaybackState.STATE_PLAYING, s.state.getState());
    }

    /** Android refuses the service when the app starts to play from the background. */
    void staysPausedWhenAndroidForbidsIt() {
        Playback p = playback();
        app.foregroundFails = new IllegalStateException("not allowed");
        p.play(songs(1, "Signal"), 0, "");
        MediaPlayer.last.ready();
        is(p, "Signal", Playback.State.PAUSED);
    }

    // ---- files

    void passesAFileThatIsGone() throws Exception {
        Playback p = playback();
        MediaPlayer.GONE.add(songs(1, "Signal").get(0).uri);
        p.play(songs(1, "Signal", "Noise"), 0, "");
        settle();
        MediaPlayer.last.ready();
        is(p, "Noise", Playback.State.PLAYING);
        // It isn't tried again in the next round.
        MediaPlayer.last.finish();
        is(p, "Noise", Playback.State.LOADING);
    }

    void givesUpWhenNoFileOpens() throws Exception {
        Playback p = playback();
        List<Track> all = songs(1, "1", "2", "3", "4", "5", "6", "7", "8");
        for (Track t : all) MediaPlayer.GONE.add(t.uri);
        p.play(all, 0, "");
        pass(1000);
        is(p, "5", Playback.State.PAUSED);
        eq(null, audio.held);
    }

    void aSongGoesOnWhereAndroidsPlayerBroke() throws Exception {
        Playback p = playing("Signal", "Noise");
        pass(10_000);
        MediaPlayer broken = MediaPlayer.last;
        broken.fail();
        yes(broken.released);
        is(p, "Signal", Playback.State.LOADING);
        MediaPlayer.last.ready();
        is(p, "Signal", Playback.State.PLAYING);
        eq(10_000L, p.position());
        // The second time in a row it's the song.
        pass(5000);
        MediaPlayer.last.fail();
        is(p, "Noise", Playback.State.LOADING);
    }

    void aPausedSongKeepsItsPlaceWhenThePlayerBreaks() throws Exception {
        Playback p = playing("Signal", "Noise");
        pass(10_000);
        MediaPlayer.last.position = 10_000;
        p.pause();
        pass(60_000);
        MediaPlayer.last.fail();
        is(p, "Signal", Playback.State.PAUSED);
        eq(10_000L, p.position());
        p.resume();
        MediaPlayer.last.ready();
        is(p, "Signal", Playback.State.PLAYING);
        eq(10_000L, p.position());
    }

    void waitsForThePermissionToReadMusic() {
        app.denied.add(Manifest.permission.READ_MEDIA_AUDIO);
        Playback p = playback();
        List<Track> songs = songs(1, "Signal", "Noise");
        p.play(songs, 0, "Signal");
        is(p, "Signal", Playback.State.PAUSED);
        eq(null, MediaPlayer.last);
        no(p.here(songs.get(0)));
        yes(p.trouble().contains("permission"));
        // Another song on the device needs it as well.
        p.next();
        is(p, "Noise", Playback.State.PAUSED);
        eq(null, MediaPlayer.last);
        // It was given somewhere else: nothing plays before the user asks for it.
        app.denied.clear();
        p.recheck();
        is(p, "Noise", Playback.State.PAUSED);
        eq("", p.trouble());
        p.toggle();
        MediaPlayer.last.ready();
        is(p, "Noise", Playback.State.PLAYING);
    }

    // ---- the last queue

    void comesBackPausedWhereItWas() throws Exception {
        Playback p = playing("Signal", "Noise", "Between Stations");
        p.next();
        MediaPlayer.last.ready();
        p.seek(61_000);
        p.save();
        settle();
        Playback next = playback();
        next.restore();
        settle();
        is(next, "Noise", Playback.State.PAUSED);
        eq(61_000L, next.position());
        eq("Signal", next.from());
        eq(3, next.queue.size());
        eq(null, audio.held);
        eq(1, app.foregroundServices);
    }

    void anEarlySaveKeepsTheLastQueue() throws Exception {
        playing("Signal", "Noise").save();
        settle();
        Playback next = playback();
        // The app opens and looks at the extensions, or its service ends, before the last queue is back.
        next.recheck();
        Handler.pass(1000);
        next.save();
        settle();
        next.restore();
        settle();
        is(next, "Signal", Playback.State.PAUSED);
        eq(2, next.queue.size());
    }

    void aSongStartedBeforeThatIsTheLastQueueFromThenOn() throws Exception {
        playing("Signal", "Noise").save();
        settle();
        Playback next = playback();
        next.play(songs(3, "Margins"), 0, "");
        MediaPlayer.last.ready();
        Handler.pass(1000);
        next.restore();
        settle();
        is(next, "Margins", Playback.State.PLAYING);
        next = playback();
        next.restore();
        settle();
        is(next, "Margins", Playback.State.PAUSED);
    }

    void aBrokenFileStartsWithAnEmptyQueue() throws Exception {
        Files.write(new File(dir, "queue.json").toPath(), new byte[]{'{', '"', 0, 7});
        Playback p = playback();
        p.restore();
        settle();
        eq(Playback.State.EMPTY, p.state());
        boolean[] ran = {false};
        p.ready(() -> ran[0] = true);
        yes(ran[0]);
    }

    void findsSongsAgainThatWereCopiedAnew() throws Exception {
        Playback p = playing("Signal", "Noise", "Margins");
        p.seek(30_000);
        p.pause();
        p.save();
        settle();
        Playback next = playback();
        // The same songs under other numbers, and one of them gone for good.
        app.library.songs = songs(70, "Noise", "Signal (Official Audio)");
        next.restore();
        settle();
        is(next, "Signal (Official Audio)", Playback.State.PAUSED);
        eq(30_000L, next.position());
        eq(71L, next.queue.tracks().get(0).mediaStoreId());
        eq(70L, next.queue.tracks().get(1).mediaStoreId());
        eq(3L, next.queue.tracks().get(2).mediaStoreId());
    }

    void aSongThatPlaysIsNotInterruptedByThat() throws Exception {
        Playback p = playback();
        p.restore();
        settle();
        p.play(songs(1, "Signal", "Noise"), 0, "");
        MediaPlayer player = MediaPlayer.last;
        player.ready();
        app.library.songs = songs(70, "Signal", "Noise");
        p.relink();
        settle();
        is(p, "Signal", Playback.State.PLAYING);
        eq(player, MediaPlayer.last);
        eq(71L, p.queue.tracks().get(1).mediaStoreId());
    }

    // ---- songs from elsewhere

    void anExtensionsSongPlaysWhileItIsPaired() throws Exception {
        Playback p = playback();
        app.extensionList = SampleFiles.extension(Extension.State.PAIRED);
        p.play(Arrays.asList(SampleFiles.TRACK, songs(1, "Signal").get(0)), 0, "");
        is(p, "Paper Boats", Playback.State.LOADING);
        settle();
        eq(SampleFiles.SONG, MediaPlayer.last.source);
        MediaPlayer.last.ready();
        is(p, "Paper Boats", Playback.State.PLAYING);

        // The user takes the pairing back: its songs are passed, and one that they choose says why.
        app.extensionList = SampleFiles.extension(Extension.State.AVAILABLE);
        p.next();
        is(p, "Signal", Playback.State.LOADING);
        p.next();
        is(p, "Signal", Playback.State.LOADING);
        p.jump(0);
        is(p, "Paper Boats", Playback.State.PAUSED);
        eq("Its extension isn't paired", p.away());
        settle();
        eq(1, sample.asked.size());

        app.extensionList = SampleFiles.extension(Extension.State.PAIRED);
        p.recheck();
        eq(null, p.away());
        is(p, "Paper Boats", Playback.State.PAUSED);
        p.toggle();
        settle();
        MediaPlayer.last.ready();
        is(p, "Paper Boats", Playback.State.PLAYING);
    }

    void asksNothingOfAnExtensionThatWasReplaced() throws Exception {
        Playback p = playback();
        app.extensionList = SampleFiles.extension(Extension.State.PAIRED);
        now = SampleFiles.extension(Extension.State.CHANGED);
        p.play(Arrays.asList(SampleFiles.TRACK, songs(1, "Signal").get(0)), 0, "");
        settle();
        MediaPlayer.last.ready();
        is(p, "Signal", Playback.State.PLAYING);
        yes(sample.asked.isEmpty());
        eq(SampleFiles.SONG, checked);
    }

    void anExtensionThatGoesAwayIsNoticed() throws Exception {
        Playback p = playback();
        app.extensionList = SampleFiles.extension(Extension.State.PAIRED);
        p.play(Collections.singletonList(SampleFiles.TRACK), 0, "");
        settle();
        MediaPlayer.last.ready();
        // The file is open, so the song plays to its end.
        app.extensionList = SampleFiles.extension(Extension.State.MISSING);
        p.extensionsChanged();
        is(p, "Paper Boats", Playback.State.PLAYING);
        eq(null, p.away());
        MediaPlayer.last.finish();
        is(p, "Paper Boats", Playback.State.PAUSED);
        eq("Its extension isn't paired", p.away());
        app.extensionList = SampleFiles.extension(Extension.State.PAIRED);
        p.extensionsChanged();
        eq(null, p.away());
    }

    void aSongThatDidNotOpenSaysWhenItsExtensionIsGone() throws Exception {
        Playback p = playback();
        app.extensionList = SampleFiles.extension(Extension.State.PAIRED);
        sample.answer = u -> null;
        p.play(Collections.singletonList(SampleFiles.TRACK), 0, "");
        settle();
        is(p, "Paper Boats", Playback.State.PAUSED);
        eq(null, p.away());
        app.extensionList = SampleFiles.extension(Extension.State.MISSING);
        p.extensionsChanged();
        eq("Its extension isn't paired", p.away());
    }

    /** The user goes on before the file is there. The late answer then changes nothing. */
    void aSongThatOpensTooLateStaysQuiet() throws Exception {
        Playback p = playback();
        app.extensionList = SampleFiles.extension(Extension.State.PAIRED);
        p.play(Arrays.asList(SampleFiles.TRACK, songs(1, "Signal").get(0)), 0, "");
        MediaPlayer late = MediaPlayer.last;
        p.next();
        yes(late.released);
        settle();
        MediaPlayer.last.ready();
        is(p, "Signal", Playback.State.PLAYING);
    }

    /** YouTube's player on a screen. */
    private static final class Player implements Playback.Video {
        String video;
        long at;
        boolean playing;

        @Override
        public void load(String videoId, long at, boolean play) {
            video = videoId;
            this.at = at;
            playing = play;
        }

        @Override
        public void play() {
            playing = true;
        }

        @Override
        public void pause() {
            playing = false;
        }

        @Override
        public void seek(long ms) {
            at = ms;
        }

        @Override
        public void close() {
            video = null;
            playing = false;
        }
    }

    private static final Track VIDEO = Track.youtube("abcdefghijk", "Margins", BAND, 200_000, null);

    void whenNoneIsLeftThatPlaysTheLastOneSaysWhy() {
        Playback p = playback();
        p.play(Arrays.asList(songs(1, "Signal").get(0), VIDEO), 0, "");
        p.queue.setRepeat(PlayQueue.REPEAT_OFF);
        MediaPlayer.last.ready();
        MediaPlayer.last.finish();
        is(p, "Margins", Playback.State.PAUSED);
        eq("YouTube only plays while CrossBeat is on screen", p.away());
        eq(200_000L, p.duration());
    }

    void passesASongThatIsNotOnTheDevice() {
        Playback p = playback();
        List<Track> list = songs(1, "Signal", "Noise");
        list.add(1, Track.wanted("Midnight Ferry", "Luma Vale"));
        p.play(list, 0, "");
        MediaPlayer.last.ready();
        MediaPlayer.last.finish();
        is(p, "Noise", Playback.State.LOADING);
        // The user can still choose it, and is told why it doesn't play.
        p.jump(1);
        is(p, "Midnight Ferry", Playback.State.PAUSED);
        eq("Not on this device", p.away());
    }

    void saysWhatReallyComesNext() throws Exception {
        Playback p = playing("Signal", "Noise", "Static");
        p.playNext(Track.wanted("Midnight Ferry", "Luma Vale"));
        eq("Noise", p.coming().title);
        MediaPlayer.last.finish();
        is(p, "Noise", Playback.State.LOADING);

        // From the last one it starts over, unless repeat is off or stays on this song.
        p.jump(3);
        eq("Signal", p.coming().title);
        p.queue.setRepeat(PlayQueue.REPEAT_OFF);
        eq(null, p.coming());
        p.queue.setRepeat(PlayQueue.REPEAT_ONE);
        eq("Static", p.coming().title);

        // A file that is gone doesn't come around again.
        p.queue.setRepeat(PlayQueue.REPEAT_ALL);
        MediaPlayer.GONE.add(songs(1, "Signal").get(0).uri);
        MediaPlayer.last.finish();
        settle();
        is(p, "Noise", Playback.State.LOADING);
        p.jump(3);
        eq("Noise", p.coming().title);
    }

    void aVideoOnlyPlaysOnAScreen() {
        Playback p = playback();
        p.play(Collections.singletonList(VIDEO), 0, "");
        is(p, "Margins", Playback.State.PAUSED);
        yes(p.away() != null);
        Player player = new Player();
        p.screen(player);
        eq(null, p.away());
        eq(null, player.video);
        p.resume();
        eq("abcdefghijk", player.video);
        yes(player.playing);
        p.videoState(true, false);
        is(p, "Margins", Playback.State.PLAYING);
        // The player takes the speaker itself, and nothing goes on in the background.
        eq(null, audio.held);
        eq(0, app.foregroundServices);
    }

    void aHiddenVideoStops() throws Exception {
        Playback p = playback();
        Player player = new Player();
        p.screen(player);
        p.play(Arrays.asList(VIDEO, songs(1, "Signal").get(0)), 0, "");
        p.videoState(true, false);
        p.videoPosition(20_000, 200_000);
        pass(3000);
        p.videoHidden();
        eq(null, player.video);
        is(p, "Margins", Playback.State.PAUSED);
        eq(23_000L, p.position());
        p.resume();
        eq(23_000L, player.at);
        p.videoState(true, false);
        // Home was pressed: no screen is left.
        p.screen(null);
        is(p, "Margins", Playback.State.PAUSED);
        eq(null, player.video);
        p.next();
        MediaPlayer.last.ready();
        is(p, "Signal", Playback.State.PLAYING);
    }

    void aVideoThatMayNotPlayHereOffersYouTube() {
        Playback p = playback();
        p.screen(new Player());
        p.play(Collections.singletonList(VIDEO), 0, "");
        p.videoFailed(true, "Its owner only allows it on YouTube");
        is(p, "Margins", Playback.State.PAUSED);
        eq("Its owner only allows it on YouTube", p.away());
    }
}
