package dev.crossbeat.music;

import android.Manifest;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Bitmap;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.net.Uri;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.AtomicFile;
import android.util.Log;

import dev.crossbeat.core.PlayQueue;
import dev.crossbeat.core.Song;
import dev.crossbeat.core.Track;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;

/**
 * What plays, for both screens, the notification, and headset buttons. Songs with an address of their own play in
 * the background. YouTube videos only play in YouTube's player on screen: when the app isn't, they are skipped.
 * Main thread only.
 */
final class Playback {
    enum State { EMPTY, LOADING, PLAYING, PAUSED }

    interface Listener {
        /** The song, the state, the queue, or the cover changed. */
        void onPlayback();
    }

    /** YouTube's player on a screen the user can see. */
    interface Video {
        void load(String videoId, long at, boolean play);

        void play();

        void pause();

        void seek(long ms);

        void close();
    }

    private static final String SHUFFLE = "shuffle", REPEAT = "repeat";
    private static final int MOST_FAILURES = 5;

    final PlayQueue queue = new PlayQueue();
    private final App app;
    private final List<Listener> listeners = new ArrayList<>();
    private final Random random = new Random();
    private final AudioManager audio;
    private final AtomicFile saved;

    private State state = State.EMPTY;
    private String from = "";
    /** Counts the lists that were started, so the rest of an earlier one is told apart. */
    private int lists;
    /** Why the current song can't play here, or null when it can. */
    private String away;
    /** What went wrong with it. Unlike with a song that can't play here, another try may work. */
    private String trouble = "";
    /** It's a file that the user hasn't let the app read, and whether it plays once they do. */
    private boolean forbidden, playAllowed;
    /** It came by itself, after the one before or as the start of a mix. */
    private boolean unasked;
    private Art.Large cover;
    private long duration, position, positionAt;
    private int turn;

    private LocalPlayer local;
    /** When the song was opened a second time after Android's player failed on it, or 0. */
    private long secondTry;
    private Video screen;
    private boolean onVideo;
    /** Since when the video plays, or 0 while it hasn't yet. */
    private long videoSince;
    private AudioFocusRequest focus;
    private boolean resumeOnFocus;
    private boolean listening;
    private final Set<String> failed = new HashSet<>();
    private int failures;

    /** What a button of the notification asked for before the last queue was back. */
    private final List<Runnable> waiting = new ArrayList<>();
    private boolean restored;

    private MediaSession session;
    private Bitmap sessionArt, sessionArtOf;

    Playback(App app) {
        this.app = app;
        audio = app.getSystemService(AudioManager.class);
        saved = new AtomicFile(new File(app.getFilesDir(), "queue.json"));
    }

    // ---- what the screens show

    void add(Listener l) {
        listeners.add(l);
    }

    void remove(Listener l) {
        listeners.remove(l);
    }

    State state() {
        return state;
    }

    boolean playing() {
        return state == State.PLAYING || state == State.LOADING;
    }

    Track current() {
        return queue.current();
    }

    /** What the queue was started from, such as an album's name. */
    String from() {
        return from;
    }

    String away() {
        return away;
    }

    String trouble() {
        return trouble;
    }

    Art.Large cover() {
        return cover;
    }

    boolean video() {
        return onVideo;
    }

    long duration() {
        return duration;
    }

    long position() {
        if (local != null) return local.position();
        if (onVideo && state == State.PLAYING) return Math.min(duration, position + SystemClock.elapsedRealtime() - positionAt);
        return position;
    }

    /** Whether a song can play in this app right now. */
    boolean here(Track t) {
        if (t.playableUri() != null) return allowed(t) && app.extensionFiles.offers(Uri.parse(t.playableUri()));
        return screen != null && (t.youtubeVideoId != null || app.youtubeReady());
    }

    /** Whether it gets its turn when the queue moves on. The others are passed. */
    private boolean plays(Track t) {
        return here(t) && !failed.contains(t.key());
    }

    /** The song that follows this one by itself, or null when the music ends here. */
    Track coming() {
        List<Track> all = queue.tracks();
        int n = all.size(), repeat = queue.repeat();
        if (n < 2) return null;
        if (repeat == PlayQueue.REPEAT_ONE) return current();
        int end = repeat == PlayQueue.REPEAT_ALL ? queue.index() + n : n - 1;
        for (int i = queue.index() + 1; i <= end; i++) if (plays(all.get(i % n))) return all.get(i % n);
        return null;
    }

    private boolean allowed(Track t) {
        return t.mediaStoreId() < 0 || Library.allowed(app);
    }

    // ---- choosing

    void play(List<Track> tracks, int start, String from) {
        if (tracks.isEmpty()) return;
        fresh(from);
        open(queue.set(tracks, start, queue.shuffle()), true, 0);
    }

    /**
     * For a list whose order matters, like the radio's: shuffle goes off.
     *
     * @param chosen the user picked the song at the start, not just the list
     */
    void playInOrder(List<Track> tracks, int start, boolean chosen, String from) {
        if (tracks.isEmpty()) return;
        fresh(from);
        unasked = !chosen;
        open(queue.set(tracks, start, false), true, 0);
    }

    void shuffle(List<Track> tracks, String from) {
        if (tracks.isEmpty()) return;
        fresh(from);
        unasked = true;
        // Begins with a song that can play right here, if there is one.
        int first = random.nextInt(tracks.size());
        for (int i = 0; i < tracks.size() && !here(tracks.get(first)); i++) first = (first + 1) % tracks.size();
        open(queue.set(tracks, first, true), true, 0);
    }

    private void fresh(String from) {
        lists++;
        this.from = from;
        failed.clear();
        failures = 0;
        unasked = false;
    }

    /** Which list this is, for {@link #rest}. */
    int list() {
        return lists;
    }

    /** What hadn't loaded yet when a list started to play. It's too late for that once the user has started another one. */
    void rest(List<Track> tracks, int list) {
        if (list != lists || tracks.isEmpty()) return;
        boolean shuffle = queue.shuffle();
        // Mixes all of them again, not only the new ones among themselves.
        queue.setShuffle(false);
        queue.add(tracks);
        queue.setShuffle(shuffle);
        changed();
    }

    void playNext(Track t) {
        boolean start = queue.isEmpty();
        queue.addNext(Collections.singletonList(t));
        added(start, "Plays next");
    }

    void append(List<Track> tracks) {
        boolean start = queue.isEmpty();
        queue.add(tracks);
        added(start, tracks.size() == 1 ? "Added to the queue" : "Added " + Texts.count(tracks.size(), "song", "songs"));
    }

    private void added(boolean start, String note) {
        if (start) {
            fresh("");
            open(queue.current(), true, 0);
        } else {
            changed();
        }
        app.notice(note);
    }

    void jump(int position) {
        Track t = queue.jump(position);
        if (t == null) return;
        failed.remove(t.key());
        failures = 0;
        unasked = false;
        open(t, true, 0);
    }

    void remove(int position) {
        boolean current = position == queue.index(), was = playing();
        if (queue.remove(position) == null) return;
        if (current) open(queue.current(), was, 0);
        else changed();
    }

    void move(int from, int to) {
        if (queue.move(from, to)) changed();
    }

    void clear() {
        queue.clear();
        fresh("");
        open(null, false, 0);
    }

    // ---- the buttons

    void toggle() {
        if (state == State.EMPTY) {
            if (!queue.isEmpty()) open(queue.current(), true, 0);
            else shuffle(app.library.songs, "All songs");
        } else if (away != null) {
            Links.open(app.front(), current(), true);
        } else if (playing()) {
            pause();
        } else {
            resume();
        }
    }

    void resume() {
        resumeOnFocus = false;
        unasked = false;
        if (away != null || current() == null) return;
        if (local == null && !onVideo) {
            open(current(), true, position);
            return;
        }
        if (onVideo) {
            if (screen == null) return;
            screen.play();
        } else {
            if (!takeFocus()) return;
            local.play();
        }
        state = State.PLAYING;
        changed();
    }

    void pause() {
        resumeOnFocus = false;
        quiet();
    }

    /** Pauses without forgetting that another app only borrowed the speaker. */
    private void quiet() {
        if (!playing()) return;
        position = position();
        if (local != null) local.pause();
        if (onVideo && screen != null) screen.pause();
        state = State.PAUSED;
        changed();
    }

    void next() {
        failures = 0;
        advance(true);
    }

    /** Moves on to the next song that can play here, and says so when it passed others. */
    private void advance(boolean user) {
        unasked = !user;
        int n = queue.size(), passed = 0;
        for (int i = 0; i < n; i++) {
            Track t = queue.next(user);
            if (t == null) break;
            if (plays(t)) {
                if (passed > 0) app.notice("Passed " + Texts.count(passed, "song", "songs") + " that can't play here right now");
                open(t, true, 0);
                return;
            }
            passed++;
        }
        if (passed > 0) {
            // None of them can. The one it ends on says why.
            open(user ? queue.next(true) : current(), user, 0);
            return;
        }
        // The end of the queue: rest at the start of the last song.
        closePlayers();
        state = queue.isEmpty() ? State.EMPTY : State.PAUSED;
        position = 0;
        dropFocus();
        changed();
    }

    void previous() {
        failures = 0;
        unasked = false;
        if (position() > 4000 && away == null) {
            seek(0);
            return;
        }
        Track t = queue.previous();
        for (int i = 1; t != null && !here(t) && i < queue.size(); i++) t = queue.previous();
        if (t != null) open(t, true, 0);
    }

    void seek(long ms) {
        position = Math.max(0, Math.min(ms, duration > 0 ? duration : ms));
        positionAt = SystemClock.elapsedRealtime();
        if (local != null) local.seek(position);
        else if (onVideo && screen != null) screen.seek(position);
        changed();
    }

    void shuffle(boolean on) {
        queue.setShuffle(on);
        changed();
    }

    void cycleRepeat() {
        queue.cycleRepeat();
        changed();
    }

    // ---- opening a song

    private void open(Track t, boolean play, long at) {
        // From one video to the next, the player stays.
        if (!(onVideo && play && t != null && t.playableUri() == null && t.youtubeVideoId != null)) closePlayers();
        int mine = ++turn;
        secondTry = 0;
        away = null;
        trouble = "";
        forbidden = false;
        position = at;
        positionAt = SystemClock.elapsedRealtime();
        duration = t == null ? 0 : t.durationMs;
        if (t == null) {
            state = State.EMPTY;
            cover = null;
            app.look.show(Tone.BRAND);
            dropFocus();
            changed();
            return;
        }
        if (t.playableUri() != null) openLocal(t, play, at);
        else if (t.youtubeVideoId != null) openVideo(t, play, at);
        else find(t, play, mine);
        changed();
        showCover();
    }

    private void showCover() {
        Track t = current();
        if (t == null) return;
        app.art.large(t, l -> {
            if (l == cover || current() == null || !current().key().equals(t.key())) return;
            cover = l;
            app.look.show(l.tone);
            changed();
        });
    }

    /** Asks for the covers again that didn't load. The lists do that when they hear of a change. */
    void showCovers() {
        app.art.retry();
        changed();
        showCover();
    }

    private void openLocal(Track t, boolean play, long at) {
        if (!allowed(t)) {
            state = State.PAUSED;
            dropFocus();
            forbidden = true;
            playAllowed = play && app.front() != null;
            trouble = "CrossBeat needs your permission to play the music on this device";
            if (playAllowed) app.front().ask(Manifest.permission.READ_MEDIA_AUDIO);
            return;
        }
        Uri song = Uri.parse(t.playableUri());
        if (!app.extensionFiles.offers(song)) {
            away("Its extension isn't paired");
            return;
        }
        boolean start = play && takeFocus();
        state = start ? State.LOADING : State.PAUSED;
        local = new LocalPlayer(app, song, at, new LocalPlayer.Listener() {
            @Override
            public void ready(long ms) {
                if (ms > 0) duration = ms;
                failures = 0;
                if (state == State.LOADING) state = State.PLAYING;
                if (state == State.PLAYING) played(t);
                changed();
            }

            @Override
            public void ended() {
                advance(false);
            }

            @Override
            public void failed(long at) {
                local = null;
                boolean was = playing();
                long now = SystemClock.elapsedRealtime();
                if (at >= 0) position = at;
                state = State.PAUSED;
                if (ExtensionFiles.has(song)) app.extensionFiles.check(song);
                // The file is fine when it did open: Android's media service died, or was too busy.
                if (was && at >= 0 && (secondTry == 0 || now - secondTry > 30_000)) {
                    open(t, true, at);
                    secondTry = now;
                    return;
                }
                if (was) {
                    failed.add(t.key());
                    app.notice("Couldn't play " + t.title);
                    if (++failures < Math.min(MOST_FAILURES, queue.size() + 1)) {
                        advance(false);
                        return;
                    }
                }
                dropFocus();
                changed();
            }
        });
        if (start) local.play();
    }

    private void openVideo(Track t, boolean play, long at) {
        if (!onScreen()) return;
        state = play ? State.LOADING : State.PAUSED;
        // The page with the player only loads once the user wants to see the video.
        if (!play) return;
        // The player asks for the speaker itself.
        dropFocus();
        onVideo = true;
        videoSince = 0;
        screen.load(t.youtubeVideoId, at, true);
        played(t);
    }

    /** A liked song that isn't on the device: finds its official video when YouTube is set up. */
    private void find(Track t, boolean play, int mine) {
        if (!app.youtubeReady()) {
            away("Not on this device");
            return;
        }
        if (!onScreen()) return;
        state = play ? State.LOADING : State.PAUSED;
        if (!play) return;
        app.load(() -> app.youtube.findTrack(t.title, t.artist), (found, error) -> {
            if (mine != turn) return;
            if (found == null) {
                failed.add(t.key());
                giveUp(t, true, error != null ? error.getMessage() : "YouTube has no official video for it");
                return;
            }
            queue.replace(t, found);
            open(queue.current(), playing(), 0);
        });
    }

    private boolean onScreen() {
        if (screen != null) return true;
        away("YouTube only plays while CrossBeat is on screen");
        return false;
    }

    private void away(String why) {
        away = why;
        state = State.PAUSED;
        dropFocus();
    }

    private void played(Track t) {
        app.io.execute(() -> app.history.add(t));
    }

    private void closePlayers() {
        if (local != null) local.close();
        local = null;
        if (onVideo && screen != null) screen.close();
        onVideo = false;
    }

    // ---- YouTube's player on a screen

    /** The screen that shows the player, or null when none is visible any more. */
    void screen(Video v) {
        if (v == screen) return;
        boolean was = onVideo && playing();
        videoHidden();
        screen = v;
        if (v == null) return;
        if (was) open(current(), true, position);
        else recheck();
    }

    /** The player is covered or gone. The video stops there, and loads again when the user plays on. */
    void videoHidden() {
        if (!onVideo) return;
        position = position();
        screen.close();
        onVideo = false;
        state = State.PAUSED;
        changed();
    }

    /** Something that kept the song from playing here may be different now. */
    void recheck() {
        if (away != null) {
            open(current(), false, position);
        } else if (forbidden && allowed(current())) {
            open(current(), playAllowed, position);
        } else {
            if (playAllowed && forbidden) app.notice(trouble);
            playAllowed = false;
            changed();
        }
    }

    /** An extension was paired, or its pairing ended. Its song plays on if the file is open. */
    void extensionsChanged() {
        Track t = current();
        boolean gone = t != null && local == null && t.playableUri() != null && !app.extensionFiles.offers(Uri.parse(t.playableUri()));
        if (away != null || gone) open(t, false, position);
        showCovers();
    }

    void videoState(boolean playing, boolean loading) {
        if (!onVideo) return;
        position = position();
        positionAt = SystemClock.elapsedRealtime();
        if (playing && videoSince == 0) videoSince = positionAt;
        if (playing) failures = 0;
        state = playing ? State.PLAYING : loading ? State.LOADING : State.PAUSED;
        changed();
    }

    void videoPosition(long at, long length) {
        if (!onVideo) return;
        position = at;
        positionAt = SystemClock.elapsedRealtime();
        if (length > 0 && length != duration) {
            duration = length;
            changed();
        }
    }

    void videoEnded() {
        if (onVideo) advance(false);
    }

    /**
     * The player gave up on the video.
     *
     * @param elsewhere it can still play in the YouTube app
     */
    void videoFailed(boolean elsewhere, String why) {
        Track t = current();
        if (!onVideo || t == null) return;
        long at = position(), ran = videoSince == 0 ? 0 : SystemClock.elapsedRealtime() - videoSince;
        closePlayers();
        // It was fine until the process behind the player died: go on with a new one.
        if (!elsewhere && ran > 10_000 && playing()) {
            open(t, true, at);
            return;
        }
        if (elsewhere) failed.add(t.key());
        position = at;
        giveUp(t, elsewhere, why);
    }

    /** Goes on with the next song when this one came by itself. Else it stays, and says why it doesn't play. */
    private void giveUp(Track t, boolean elsewhere, String why) {
        if (unasked && playing() && ++failures < Math.min(MOST_FAILURES, queue.size() + 1)) {
            app.notice("Couldn't play " + t.title + " here");
            advance(false);
            return;
        }
        if (elsewhere) {
            away(why);
        } else {
            trouble = why;
            state = State.PAUSED;
            app.notice(why);
        }
        changed();
    }

    // ---- sharing the speaker

    private boolean takeFocus() {
        if (focus == null) {
            focus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN).setAudioAttributes(LocalPlayer.MUSIC)
                    .setAcceptsDelayedFocusGain(true).setOnAudioFocusChangeListener(this::onFocus, app.main).build();
        }
        int r = audio.requestAudioFocus(focus);
        if (r == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) return true;
        resumeOnFocus = r == AudioManager.AUDIOFOCUS_REQUEST_DELAYED;
        app.notice(resumeOnFocus ? "Plays when the call is over" : "Another app is using the speaker");
        return false;
    }

    private void dropFocus() {
        resumeOnFocus = false;
        if (focus != null) audio.abandonAudioFocusRequest(focus);
    }

    private void onFocus(int change) {
        switch (change) {
            case AudioManager.AUDIOFOCUS_GAIN:
                if (resumeOnFocus) resume();
                break;
            case AudioManager.AUDIOFOCUS_LOSS:
                pause();
                break;
            case AudioManager.AUDIOFOCUS_LOSS_TRANSIENT:
                boolean was = playing();
                quiet();
                resumeOnFocus = was;
                break;
            default:
                // Android turns the music down by itself for a short sound.
        }
    }

    /** Headphones came out, or a Bluetooth speaker went away: don't go on through the Thor's own speakers. */
    private final BroadcastReceiver unplugged = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) {
            if (AudioManager.ACTION_AUDIO_BECOMING_NOISY.equals(i.getAction())) pause();
        }
    };

    // ---- telling everyone

    private void changed() {
        boolean playing = playing();
        if (playing != listening) {
            listening = playing;
            if (playing) app.registerReceiver(unplugged, new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY));
            else app.unregisterReceiver(unplugged);
        }
        publish();
        if (local != null && playing) {
            try {
                PlaybackService.foreground(app);
            } catch (IllegalStateException e) {
                // Android doesn't let an app in the background start playing out of nowhere.
                Log.w(App.TAG, "could not play in the background: " + e.getClass().getSimpleName());
                local.pause();
                state = State.PAUSED;
                publish();
            }
        } else {
            PlaybackService.background();
        }
        for (Listener l : new ArrayList<>(listeners)) l.onPlayback();
        app.main.removeCallbacks(save);
        app.main.postDelayed(save, 800);
    }

    MediaSession session() {
        if (session != null) return session;
        session = new MediaSession(app, "CrossBeat");
        session.setSessionActivity(PendingIntent.getActivity(app, 0, new Intent(app, MainActivity.class), PendingIntent.FLAG_IMMUTABLE));
        session.setCallback(new MediaSession.Callback() {
            @Override
            public void onPlay() {
                resume();
            }

            @Override
            public void onPause() {
                pause();
            }

            @Override
            public void onStop() {
                pause();
            }

            @Override
            public void onSkipToNext() {
                next();
            }

            @Override
            public void onSkipToPrevious() {
                previous();
            }

            @Override
            public void onSeekTo(long ms) {
                seek(ms);
            }

            @Override
            public void onCustomAction(String action, Bundle extras) {
                if (SHUFFLE.equals(action)) shuffle(!queue.shuffle());
                else if (REPEAT.equals(action)) cycleRepeat();
            }
        }, app.main);
        return session;
    }

    private void publish() {
        Track t = current();
        if (t == null) {
            if (session != null) session.setActive(false);
            return;
        }
        Bitmap art = cover == null ? null : cover.art;
        MediaMetadata.Builder m = new MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, t.title)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, t.artist).putString(MediaMetadata.METADATA_KEY_ALBUM, t.album)
                .putLong(MediaMetadata.METADATA_KEY_DURATION, duration > 0 ? duration : -1);
        if (art != null) {
            if (sessionArt == null || sessionArtOf != art) {
                sessionArtOf = art;
                float scale = Math.min(1, 512f / Math.max(art.getWidth(), art.getHeight()));
                sessionArt = Bitmap.createScaledBitmap(art, Math.max(1, Math.round(art.getWidth() * scale)),
                        Math.max(1, Math.round(art.getHeight() * scale)), true);
            }
            m.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, sessionArt);
        }
        MediaSession s = session();
        s.setMetadata(m.build());
        boolean shuffle = queue.shuffle();
        int repeat = queue.repeat();
        s.setPlaybackState(new PlaybackState.Builder()
                .setActions(PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE | PlaybackState.ACTION_PLAY_PAUSE
                        | PlaybackState.ACTION_SKIP_TO_NEXT | PlaybackState.ACTION_SKIP_TO_PREVIOUS | PlaybackState.ACTION_SEEK_TO
                        | PlaybackState.ACTION_STOP)
                .addCustomAction(SHUFFLE, shuffle ? "Shuffle is on" : "Shuffle is off", R.drawable.ic_shuffle)
                .addCustomAction(REPEAT, repeatName(repeat), repeat == PlayQueue.REPEAT_ONE ? R.drawable.ic_repeat_one : R.drawable.ic_repeat)
                .setState(state == State.PLAYING ? PlaybackState.STATE_PLAYING
                        : state == State.LOADING ? PlaybackState.STATE_BUFFERING : PlaybackState.STATE_PAUSED,
                        position(), state == State.PLAYING ? 1 : 0)
                .build());
        s.setActive(true);
    }

    Bitmap sessionArt() {
        return sessionArt;
    }

    static String repeatName(int repeat) {
        return repeat == PlayQueue.REPEAT_ONE ? "Repeats this song" : repeat == PlayQueue.REPEAT_ALL ? "Repeats the queue" : "Repeat is off";
    }

    // ---- where the user left off

    private final Runnable save = this::save;

    void save() {
        app.main.removeCallbacks(save);
        // Until the last queue is back, this one would only overwrite it.
        if (!restored) return;
        JSONObject o = new JSONObject();
        try {
            o.put("queue", queue.toJson()).put("position", position()).put("from", from);
        } catch (JSONException e) {
            return;
        }
        app.disk.execute(() -> {
            FileOutputStream out = null;
            try {
                out = saved.startWrite();
                out.write(o.toString().getBytes(StandardCharsets.UTF_8));
                saved.finishWrite(out);
            } catch (IOException e) {
                Log.w(App.TAG, "could not save the queue: " + e.getClass().getSimpleName());
                saved.failWrite(out);
            }
        });
    }

    /** Brings the last queue back, paused where it was. */
    void restore() {
        app.disk.execute(() -> {
            JSONObject o = null;
            try {
                o = new JSONObject(new String(saved.readFully(), StandardCharsets.UTF_8));
            } catch (IOException | JSONException e) {
                // The first start, or a file that broke: begin with an empty queue.
            }
            JSONObject last = o;
            app.main.post(() -> {
                restored = true;
                if (!queue.isEmpty()) {
                    // The user already chose something else.
                    save();
                } else if (last != null) {
                    queue.restore(last.optJSONObject("queue"));
                    from = last.optString("from");
                    if (!queue.isEmpty()) open(queue.current(), false, Math.max(0, last.optInt("position", 0)));
                }
                for (Runnable r : waiting) r.run();
                waiting.clear();
                relink();
            });
        });
    }

    /** A file that was moved or copied again has a new address in the library. The queue goes on with that one. */
    void relink() {
        List<Track> library = app.library.songs;
        if (!restored || queue.isEmpty() || library.isEmpty()) return;
        List<Track> queued = queue.tracks();
        app.io.execute(() -> {
            Set<String> here = new HashSet<>();
            for (Track t : library) here.add(t.key());
            Map<Track, Track> moved = new LinkedHashMap<>();
            for (Track t : queued) if (t.mediaStoreId() >= 0 && !here.contains(t.key())) moved.put(t, null);
            if (moved.isEmpty()) return;
            Map<String, Track> songs = new HashMap<>();
            for (Track t : library) songs.putIfAbsent(Song.key(t.title, t.artist), t);
            moved.replaceAll((t, x) -> songs.get(Song.key(t.title, t.artist)));
            app.main.post(() -> {
                Track was = current();
                boolean any = false;
                for (Map.Entry<Track, Track> e : moved.entrySet()) if (e.getValue() != null) any |= queue.replace(e.getKey(), e.getValue());
                if (!any) return;
                if (was != current() && !playing()) open(current(), false, position());
                else changed();
            });
        });
    }

    /** Runs it once the last queue is back: right away, except in the first moments of the app. */
    void ready(Runnable r) {
        if (restored) r.run();
        else waiting.add(r);
    }

    /** What plays and what comes next, as text. */
    void dump(PrintWriter out) {
        Track now = current();
        out.println("state " + state + ", " + Texts.time(position()) + " of " + Texts.time(duration) + (away == null ? "" : ", " + away));
        out.println("queue " + (from.isEmpty() ? "" : "from " + from + ", ") + Texts.count(queue.size(), "song", "songs")
                + ", shuffle " + (queue.shuffle() ? "on" : "off") + ", " + repeatName(queue.repeat()).toLowerCase(Locale.ROOT));
        int i = 0;
        for (Track t : queue.tracks()) {
            i++;
            out.printf(Locale.ROOT, "%s %2d. %s - %s (%s)%n", t == now ? ">" : " ", i, t.title, t.artist,
                    t.mediaStoreId() >= 0 ? "on this device" : t.playableUri() != null ? "from an extension"
                            : t.youtubeVideoId != null ? "YouTube" : "not on this device");
        }
    }
}
