package dev.crosswave.launcher;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ContentProviderClient;
import android.content.Context;
import android.content.Intent;
import android.content.res.AssetFileDescriptor;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.drawable.Icon;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaMetadata;
import android.media.MediaPlayer;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.net.Uri;
import android.os.CancellationSignal;
import android.os.IBinder;
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.MediaStore;
import android.util.Size;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

import dev.crossbeat.core.PlayQueue;
import dev.crossbeat.core.Track;

/** Background music player for songs on the device and tracks from elsewhere, with a media session and notification. */
public class MusicService extends Service implements MediaPlayer.OnCompletionListener,
        MediaPlayer.OnErrorListener, AudioManager.OnAudioFocusChangeListener {
    static volatile MusicService I;
    private static final String CHANNEL = "cb_music";
    private static final int NOTIFICATION_ID = 7;

    private MediaPlayer mp;
    private MediaSession session;
    private AudioManager am;
    private AudioFocusRequest focus;
    /** How many tracks ahead queue() names. The bottom screen lists six. */
    private static final int NAMED_AHEAD = 6;
    /** How long a track from elsewhere may take to start. */
    private static final long LOAD_MS = 30_000;
    /** How long a video's error stays readable before the queue moves on. */
    private static final long VIDEO_ERROR_MS = 5_000;
    /** How far a video may be from where it should be before the lyrics hear of it. */
    private static final long JUMP_MS = 300;

    /** What play() hands over when it has to start the service first. A long list doesn't fit in an intent. */
    private static Runnable waiting;

    private final PlayQueue queue = new PlayQueue();
    private boolean prepared, resumeOnGain;
    /** Playing alongside a game, without audio focus (see App.musicMixes). */
    private volatile boolean mixing;
    private int errors;
    /** Songs whose video still has to be looked up are passed over, until something plays or the user asks. */
    private boolean searchFails;
    private String title = "", artist = "", album = "";
    private volatile long duration;
    /** The track that plays, is paused, or loads; null once stopped. */
    private volatile Track current;
    /** Goes up whenever another track loads, so that a late answer for the one before is dropped. */
    private int load;
    private Bitmap art;
    /** The current track's picture when it isn't from the library, while it loads and after. */
    private volatile Artwork artwork;
    /** What the YouTube player on the top screen last said about the current track, if that's a video. */
    private boolean videoPlaying;
    private long videoPos, videoAt;

    static void command(Context c, String cmd, String arg) {
        MusicService s = I;
        if (s != null) {
            App.I.main.post(() -> s.handle(cmd, arg));
            return;
        }
        if (!"play".equals(cmd)) return;
        c.startForegroundService(new Intent(c, MusicService.class).putExtra("cmd", cmd).putExtra("arg", arg));
    }

    /** Plays tracks from anywhere, starting with the one at index. */
    static void play(Context c, List<Track> tracks, int index, boolean shuffle) {
        App.I.main.post(() -> {
            if (I != null) {
                I.start(tracks, index, shuffle);
                return;
            }
            waiting = () -> I.start(tracks, index, shuffle);
            c.startForegroundService(new Intent(c, MusicService.class));
        });
    }

    static JSONObject state() {
        MusicService s = I;
        Track t = s == null ? null : s.current;
        if (t == null) return Util.obj("active", false);
        long pos = 0;
        boolean playing = false;
        try {
            pos = s.position();
            playing = s.isPlaying();
        } catch (Exception ignored) {
        }
        return Util.obj("active", true, "id", pageId(t), "title", s.title, "artist", s.artist, "album", s.album,
                "playing", playing, "position", pos, "duration", s.duration, "index", s.queue.index(),
                "count", s.queue.size(), "shuffle", s.queue.shuffle(), "repeat", s.queue.repeat(), "video", t.isYouTube());
    }

    /**
     * Song ids in play order and the current position, for the bottom screen's Up Next list. The page looks up the
     * library's songs by id; "tracks" has the names of the others that come next.
     */
    static JSONObject queue() {
        MusicService s = I;
        JSONArray ids = new JSONArray(), tracks = new JSONArray();
        if (s == null) return Util.obj("index", -1, "ids", ids, "tracks", tracks);
        for (Track t : s.queue.tracks()) ids.put(pageId(t));
        for (Track t : s.queue.upNext(NAMED_AHEAD)) {
            if (t.mediaStoreId() < 0) tracks.put(Util.obj("id", pageId(t), "title", t.title, "artist", t.artist));
        }
        return Util.obj("index", s.queue.index(), "ids", ids, "tracks", tracks);
    }

    /** A library song's MediaStore id as a number, and text for a track from anywhere else. */
    private static Object pageId(Track t) {
        long id = t.mediaStoreId();
        return id >= 0 ? (Object) id : t.key();
    }

    /** The current track with all that's known about it by now, or null. A video's length only comes once it plays. */
    static Track track() {
        MusicService s = I;
        Track t = s == null ? null : s.current;
        return t == null ? null : new Track(t.id, s.title, s.artist, s.album, s.duration, t.isrc, t.artworkUrl, t.source, t.uri, t.youtubeVideoId);
    }

    /** Waits a moment for a picture that is still loading, so call it off the main thread. */
    static Bitmap art() {
        MusicService s = I;
        if (s == null) return null;
        Artwork a = s.artwork;
        return a == null ? s.art : a.await();
    }

    static boolean playing() {
        MusicService s = I;
        try {
            return s != null && s.isPlaying();
        } catch (Exception e) {
            return false;
        }
    }

    private boolean onVideo() {
        Track t = current;
        return t != null && t.isYouTube();
    }

    private boolean isPlaying() {
        return onVideo() ? videoPlaying : prepared && mp.isPlaying();
    }

    private long position() {
        if (onVideo()) return videoPos + (videoPlaying ? SystemClock.elapsedRealtime() - videoAt : 0);
        return prepared ? mp.getCurrentPosition() : 0;
    }

    /**
     * Follows App.musicMixes: lets go of audio focus at once (before the game that's starting asks for
     * it, or Android 12+ fades the music out), and asks for it again once back in Crosswave.
     */
    static void mixChanged() {
        MusicService s = I;
        if (s == null) return;
        if (App.I.musicMixes()) {
            s.mixing = true;
            s.am.abandonAudioFocusRequest(s.focus);
        } else if (s.mixing) {
            App.I.main.post(s::unmix);
        }
    }

    private void unmix() {
        if (!mixing || App.I.musicMixes()) return;
        mixing = false;
        if (prepared && mp.isPlaying() && am.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) pause();
    }

    /** Another app's media started playing. Without audio focus nothing else stops the music for it. */
    static void otherMediaStarted() {
        MusicService s = I;
        if (s != null && s.mixing) App.I.main.post(s::pause);
    }

    private boolean focusGranted() {
        return mixing || am.requestAudioFocus(focus) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        I = this;
        am = getSystemService(AudioManager.class);
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, "Music", NotificationManager.IMPORTANCE_LOW));
        AudioAttributes attrs = new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build();
        focus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(attrs).setOnAudioFocusChangeListener(this).build();
        mixing = App.I.musicMixes();
        mp = new MediaPlayer();
        mp.setAudioAttributes(attrs);
        mp.setOnCompletionListener(this);
        mp.setOnErrorListener(this);
        mp.setWakeMode(this, PowerManager.PARTIAL_WAKE_LOCK);
        session = new MediaSession(this, "Crosswave");
        session.setCallback(new MediaSession.Callback() {
            @Override public void onPlay() { resume(); }
            @Override public void onPause() { pause(); }
            @Override public void onSkipToNext() { next(true); }
            @Override public void onSkipToPrevious() { prev(); }
            @Override public void onSeekTo(long pos) { seekTo(pos); }
            @Override public void onStop() { stopAll(); }
        });
        session.setActive(true);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        startForeground(NOTIFICATION_ID, notification());
        if (intent != null) handle(intent.getStringExtra("cmd"), intent.getStringExtra("arg"));
        Runnable start = waiting;
        waiting = null;
        if (start != null) start.run();
        return START_NOT_STICKY;
    }

    void handle(String cmd, String arg) {
        if (cmd == null) return;
        try {
            switch (cmd) {
                case "play": {
                    JSONObject o = new JSONObject(arg);
                    JSONArray ids = o.getJSONArray("ids");
                    List<Track> songs = new ArrayList<>();
                    for (int i = 0; i < ids.length(); i++) songs.add(Track.local(ids.getLong(i), "", "", "", 0));
                    start(songs, o.optInt("index"), o.optBoolean("shuffle"));
                    break;
                }
                case "toggle":
                    if (isPlaying()) pause();
                    else resume();
                    break;
                case "pause": pause(); break;
                case "resume": resume(); break;
                case "next": next(true); break;
                case "prev": prev(); break;
                case "seek": seekTo(Integer.parseInt(arg)); break;
                case "seekBy": {
                    long to = position() + Integer.parseInt(arg);
                    seekTo(Math.max(0, duration > 0 ? Math.min(to, duration - 500) : to));
                    break;
                }
                case "shuffle": queue.markShuffle(!queue.shuffle()); update(); break;
                case "repeat": queue.cycleRepeat(); update(); break;
                case "stop": stopAll(); break;
                default: break;
            }
        } catch (Exception ignored) {
        }
    }

    private void start(List<Track> tracks, int at, boolean shuffled) {
        if (tracks.isEmpty()) return;
        queue.set(tracks, at, shuffled);
        works();
        playIndex();
    }

    /** Plays the queue's current track. */
    private void playIndex() {
        Track t = queue.current();
        if (t == null) return;
        current = t;
        load++;
        prepared = false;
        artwork = null;
        long id = t.mediaStoreId();
        Uri u = id >= 0 ? MediaRepo.uri("audio", id) : null;
        if (id < 0) describe(t);
        else loadMeta(u);
        Lyrics.get().playing(track());
        if (t.isYouTube()) {
            mp.reset();
            videoPlaying = false;
            videoPos = 0;
            showVideo();
            update();
            return;
        }
        TubeActivity.leave();
        try {
            mp.reset();
            mp.setOnPreparedListener(p -> {
                prepared = true;
                works();
                if (id >= 0 || p.getDuration() > 0) duration = p.getDuration();
                if (focusGranted()) p.start();
                update();
                played();
            });
            if (id >= 0) {
                mp.setDataSource(this, u);
                mp.prepareAsync();
            } else {
                open(t.playableUri());
            }
        } catch (Exception e) {
            onError(mp, 0, 0);
        }
        update();
    }

    /** Loads a track from the web or another app. Opening that app's file can take long, so it isn't done here. */
    private void open(String address) throws Exception {
        int asked = load;
        CancellationSignal stop = new CancellationSignal();
        App.I.main.postDelayed(() -> {
            if (asked != load || prepared) return;
            stop.cancel();
            mp.reset();
            onError(mp, 0, 0);
        }, LOAD_MS);
        if (address != null && !address.startsWith("content://")) {
            mp.setDataSource(address);
            mp.prepareAsync();
            return;
        }
        Tunes.run(() -> {
            AssetFileDescriptor file = null;
            // The unstable kind: with the other one, Android closes this app when the extension crashes.
            try (ContentProviderClient c = getContentResolver().acquireUnstableContentProviderClient(Uri.parse(address))) {
                if (c != null) file = c.openAssetFile(Uri.parse(address), "r", stop);
            } catch (Exception ignored) {
                // null fails below
            }
            AssetFileDescriptor opened = file;
            App.I.main.post(() -> {
                try (AssetFileDescriptor f = opened) {
                    if (asked != load) return;
                    mp.setDataSource(f);
                    mp.prepareAsync();
                } catch (Exception e) {
                    onError(mp, 0, 0);
                }
            });
        });
    }

    /** Shows the current track, a video, in YouTube's player on the top screen, or waits there until it can. */
    private void showVideo() {
        // The video asks for audio focus itself. Losing it to the video would pause the queue, which is the video.
        am.abandonAudioFocusRequest(focus);
        resumeOnGain = false;
        Track t = current;
        if (!playable(t)) return;
        if (t.youtubeVideoId != null) {
            TubeActivity.show(t, videoPos);
            return;
        }
        int asked = load;
        TubeActivity.look(t);
        Tunes.get().findVideo(t, (found, why) -> {
            if (asked != load) return;
            if (found != null) {
                queue.replace(t, found);
                playIndex();
                return;
            }
            // What's wrong with this search is wrong with the next one too, and each one counts.
            searchFails = why != null;
            TubeActivity.lost(searchFails ? why : "YouTube has no video for “" + t.title + "”");
            failed(0, 5);
        });
    }

    /** A video needs the top screen, so behind a game or another app it can't play. */
    private boolean playable(Track t) {
        return !t.isYouTube() || TubeActivity.canShow() && (t.youtubeVideoId != null || !searchFails);
    }

    /** The YouTube player on the top screen reports on the video it shows. Main thread, like the next three. */
    static void video(Track t, boolean playing, long pos, long length) {
        MusicService s = I;
        if (s == null || s.current != t) return;
        boolean changed = playing != s.videoPlaying || length > 0 && length != s.duration;
        // It loaded for a while, or the user moved it in YouTube's own controls.
        boolean jumped = Math.abs(pos - s.position()) > JUMP_MS;
        boolean first = playing && !s.prepared;
        s.videoPlaying = playing;
        s.videoPos = pos;
        s.videoAt = SystemClock.elapsedRealtime();
        if (length > 0) s.duration = length;
        if (changed) s.update();
        else if (jumped) Lyrics.tell();
        if (!first) return;
        s.prepared = true;
        s.works();
        s.played();
    }

    static void videoEnded(Track t) {
        MusicService s = I;
        if (s == null || s.current != t) return;
        s.videoPlaying = false;
        s.next(false);
    }

    static void videoFailed(Track t) {
        MusicService s = I;
        if (s == null || s.current != t) return;
        s.videoPlaying = false;
        s.failed(VIDEO_ERROR_MS, 5);
    }

    /** The player left the screen, for YouTube's app maybe. The queue waits at the video, also when it would have moved on. */
    static void videoClosed(Track t, long pos) {
        MusicService s = I;
        if (s == null || s.current != t) return;
        s.load++;
        s.videoPlaying = false;
        s.videoPos = pos;
        s.update();
    }

    /** The radio starts with songs that didn't just play. */
    private void played() {
        Track t = current;
        long id = t.mediaStoreId();
        Tunes.get().played(id < 0 ? t : Track.local(id, title, artist, album, duration));
    }

    private void describe(Track t) {
        title = t.title;
        artist = t.artist;
        album = t.album;
        duration = t.durationMs;
        art = null;
        artwork = Artwork.load(this, t.artworkUrl, a -> {
            if (a != artwork) return;
            art = a.await();
            update();
        });
    }

    private void loadMeta(Uri u) {
        title = "";
        artist = "";
        album = "";
        art = null;
        String[] proj = {MediaStore.Audio.Media.TITLE, MediaStore.Audio.Media.ARTIST, MediaStore.Audio.Media.ALBUM, MediaStore.Audio.Media.DURATION};
        try (Cursor c = getContentResolver().query(u, proj, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                title = c.getString(0) == null ? "" : c.getString(0);
                artist = c.getString(1) == null || "<unknown>".equals(c.getString(1)) ? "" : c.getString(1);
                album = c.getString(2) == null ? "" : c.getString(2);
                duration = c.getLong(3);
            }
        } catch (Exception ignored) {
        }
        try {
            art = getContentResolver().loadThumbnail(u, new Size(512, 512), null);
        } catch (Exception ignored) {
        }
    }

    private void pause() {
        if (onVideo()) TubeActivity.pause();
        else if (prepared && mp.isPlaying()) mp.pause();
        update();
    }

    private void resume() {
        searchFails = false;
        if (onVideo()) {
            if (!TubeActivity.play()) showVideo();
            return;
        }
        if (!prepared) {
            playIndex();
            return;
        }
        if (focusGranted()) mp.start();
        update();
    }

    private void seekTo(long pos) {
        if (onVideo()) {
            videoPos = pos;
            videoAt = SystemClock.elapsedRealtime();
            TubeActivity.seek(pos);
        } else if (prepared) {
            mp.seekTo((int) pos);
        }
        update();
    }

    private void next(boolean user) {
        if (user) searchFails = false;
        int before = queue.index();
        Track t = queue.next(user);
        if (t == null) {
            update();
            return;
        }
        int first = queue.index();
        for (int i = queue.size(); i > 0 && t != null && !playable(t); i--) t = queue.next(user);
        // Only videos follow, and none can play now. Wait at the first, or stay at the one whose search failed.
        if (t == null || !playable(t)) queue.jump(searchFails ? before : first);
        playIndex();
    }

    private void prev() {
        if (queue.isEmpty()) return;
        if (position() > 3000) {
            seekTo(0);
            return;
        }
        searchFails = false;
        Track t = queue.previous();
        for (int i = queue.size(); i > 0 && !playable(t); i--) t = queue.previous();
        playIndex();
    }

    private void stopAll() {
        load++;
        TubeActivity.leave();
        try {
            mp.reset();
        } catch (Exception ignored) {
        }
        prepared = false;
        current = null;
        artwork = null;
        Lyrics.get().playing(null);
        am.abandonAudioFocusRequest(focus);
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    @Override
    public void onCompletion(MediaPlayer p) {
        next(false);
    }

    @Override
    public boolean onError(MediaPlayer p, int what, int extra) {
        prepared = false;
        failed(300, 5);
        return true;
    }

    private void works() {
        errors = 0;
        searchFails = false;
    }

    /** Moves on from a track that can't play, unless as many in a row couldn't either. */
    private void failed(long afterMs, int most) {
        int failed = load;
        if (++errors < Math.min(most, queue.size())) {
            App.I.main.postDelayed(() -> {
                if (failed == load) next(false);
            }, afterMs);
        }
        update();
    }

    @Override
    public void onAudioFocusChange(int change) {
        if (mixing && change != AudioManager.AUDIOFOCUS_GAIN) return;
        switch (change) {
            case AudioManager.AUDIOFOCUS_LOSS:
                resumeOnGain = false;
                pause();
                break;
            case AudioManager.AUDIOFOCUS_LOSS_TRANSIENT:
                resumeOnGain = prepared && mp.isPlaying();
                pause();
                break;
            case AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK:
                if (prepared) mp.setVolume(0.3f, 0.3f);
                break;
            case AudioManager.AUDIOFOCUS_GAIN:
                if (prepared) mp.setVolume(1f, 1f);
                if (resumeOnGain) resume();
                resumeOnGain = false;
                break;
            default:
                break;
        }
    }

    private void update() {
        boolean playing = false;
        long pos = 0;
        try {
            playing = isPlaying();
            pos = position();
        } catch (Exception ignored) {
        }
        MediaMetadata.Builder md = new MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, title)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, artist)
                .putString(MediaMetadata.METADATA_KEY_ALBUM, album)
                .putLong(MediaMetadata.METADATA_KEY_DURATION, duration);
        if (art != null) md.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, art);
        session.setMetadata(md.build());
        session.setPlaybackState(new PlaybackState.Builder()
                .setActions(PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE | PlaybackState.ACTION_PLAY_PAUSE
                        | PlaybackState.ACTION_SKIP_TO_NEXT | PlaybackState.ACTION_SKIP_TO_PREVIOUS
                        | PlaybackState.ACTION_SEEK_TO | PlaybackState.ACTION_STOP)
                .setState(playing ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED, pos, 1f)
                .build());
        getSystemService(NotificationManager.class).notify(NOTIFICATION_ID, notification());
        // While a video covers the menu, that page asks on its own only every 15 seconds.
        BottomActivity bottom = App.I.bottom;
        if (bottom != null) bottom.js("window.Bottom&&Bottom.pollStatus()");
        Lyrics.tell();
    }

    private PendingIntent action(String cmd, int code) {
        Intent i = new Intent(this, MusicService.class).putExtra("cmd", cmd);
        return PendingIntent.getService(this, code, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private Notification notification() {
        boolean playing = false;
        try {
            playing = isPlaying();
        } catch (Exception ignored) {
        }
        Intent open = new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        Notification.Builder b = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_media_play)
                .setContentTitle(title.isEmpty() ? "Crosswave Music" : title)
                .setContentText(artist)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setOngoing(playing)
                .setContentIntent(PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_IMMUTABLE))
                .addAction(new Notification.Action.Builder(Icon.createWithResource(this, android.R.drawable.ic_media_previous), "Previous", action("prev", 1)).build())
                .addAction(new Notification.Action.Builder(Icon.createWithResource(this, playing ? android.R.drawable.ic_media_pause : android.R.drawable.ic_media_play), playing ? "Pause" : "Play", action("toggle", 2)).build())
                .addAction(new Notification.Action.Builder(Icon.createWithResource(this, android.R.drawable.ic_media_next), "Next", action("next", 3)).build())
                .setStyle(new Notification.MediaStyle().setMediaSession(session.getSessionToken()).setShowActionsInCompactView(0, 1, 2));
        if (art != null) b.setLargeIcon(art);
        return b.build();
    }

    @Override
    public void onDestroy() {
        I = null;
        try {
            mp.release();
        } catch (Exception ignored) {
        }
        session.release();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
