package dev.crosswave.launcher;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.PendingIntent;
import android.app.PictureInPictureParams;
import android.app.RemoteAction;
import android.content.BroadcastReceiver;
import android.content.ContentUris;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RenderEffect;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.Icon;
import android.graphics.drawable.RippleDrawable;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.MediaStore;
import android.util.Log;
import android.util.Rational;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.Surface;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.ArrayAdapter;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import dev.crosswave.launcher.cast.CastDevice;
import dev.crosswave.launcher.cast.CastSession;
import dev.crosswave.launcher.cast.Discovery;
import dev.crosswave.launcher.cast.MediaServer;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Crosswave's own video player. Plays a list of library videos full screen, and keeps playing in a
 * picture-in-picture window over the menu when the user leaves: Home while a video plays, or X.
 * Y › Cast to TV plays them on a Chromecast or a TV with Chromecast built in instead, with this as the remote.
 */
public class PlayerActivity extends Activity implements VideoEngine.Listener {
    /** JSON array of {id, title, sub}: the videos L1 and R1 move through, in order. */
    static final String EXTRA_LIST = "dev.crosswave.launcher.VIDEOS";
    static final String EXTRA_INDEX = "dev.crosswave.launcher.INDEX";
    private static final String ACTION_PIP = "dev.crosswave.launcher.PIP_ACTION";
    /** Sent when settings change, for a player that is open in a small window meanwhile. */
    static final String ACTION_LOOK = "dev.crosswave.launcher.LOOK";
    private static final int A_REWIND = 1, A_PLAY = 2, A_PAUSE = 3, A_FORWARD = 4, A_NEXT = 5;
    private static final long STEP_US = 10_000_000L, JUMP_US = 60_000_000L;

    /** The library video in the player right now (playing or paused), or -1. Coronamon's TV skips it. */
    static volatile long playingId = -1;

    private static final class Item {
        final long id;
        final String title, sub;

        Item(long id, String title, String sub) {
            this.id = id;
            this.title = title;
            this.sub = sub;
        }
    }

    private final Handler h = new Handler(Looper.getMainLooper());
    private final List<Item> items = new ArrayList<>();
    private int index;
    private VideoEngine engine;
    private Surface surface;
    private float aspect = 16f / 9f;
    private boolean inPip;

    private Fit fit;
    private SurfaceView video;
    private SubtitleView subsView;
    /** The subtitle choice the next video in this player starts with: "off", a Subs.Track key, or null for each file's default. */
    private String subChoice;
    private boolean subsFramePosted;
    private View controls;
    private TextView title, sub, pos, dur, note;
    private Bar bar;
    private ImageButton playBtn, prevBtn, nextBtn;
    private ImageView flash;
    private ProgressBar spinner;

    private MediaSession session;
    private AudioManager am;
    private AudioFocusRequest focus;
    private boolean pausedForFocus;
    private TextView hints;
    /** Between onStart and onStop. */
    private boolean visible;

    // Casting: the session on the TV, the TV picked while a video gets ready for it, and what the TV reads.
    private Discovery discovery;
    private CastSession cast;
    private CastDevice castTo;
    /** Bumped when what goes to the TV changes, so a late build for an older video is dropped. */
    private int castGen;
    private VideoCast.Built castBuilt;
    /** Where the video was and its length while it gets ready for the TV, before the TV reports. */
    private long castFromMs, castLengthMs, castSavedAt;
    private View castView;
    private LinearLayout castCard;
    private ImageView castArt, castIcon;
    private TextView castLine, castTitle, castState;
    private AlertDialog tvPicker;
    private ArrayAdapter<String> tvAdapter;
    private final List<CastDevice> tvs = new ArrayList<>();
    private long tvLookSince;
    private static final long TV_PATIENCE_MS = 10_000;
    private final CastSession.Listener castListener = new CastSession.Listener() {
        @Override public void changed(CastSession s) {
            if (s == cast) castChanged();
        }

        @Override public void ended(CastSession s, String why) {
            if (s == cast) castEnded(why);
        }
    };

    private final Runnable hideControls = () -> showControls(false);
    private final Runnable hideNote = () -> note.animate().alpha(0).setDuration(400).start();
    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            progress();
            subsFrames();
            h.postDelayed(this, 250);
        }
    };
    /** Moves the subtitles along every frame while a video plays with them on; tick covers the paused case. */
    private final Runnable subsFrame = new Runnable() {
        @Override
        public void run() {
            subsFramePosted = false;
            if (engine == null) return;
            subsView.at(engine.positionUs());
            if (engine.playing() && engine.subtitleStream() >= 0) {
                subsFramePosted = true;
                subsView.postOnAnimation(this);
            }
        }
    };

    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) {
            if (AudioManager.ACTION_AUDIO_BECOMING_NOISY.equals(i.getAction())) {
                pauseHere();
                return;
            }
            if (ACTION_LOOK.equals(i.getAction())) {
                FlatIcon.refresh(getWindow().getDecorView());
                updatePip();
                return;
            }
            switch (i.getIntExtra("a", 0)) {
                case A_REWIND: seekBy(-STEP_US); break;
                case A_FORWARD: seekBy(STEP_US); break;
                case A_PLAY: play(); break;
                case A_PAUSE: pause(); break;
                case A_NEXT: go(1); break;
                default: break;
            }
        }
    };

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().setDecorFitsSystemWindows(false);
        buildViews();
        hideSystemUi();
        am = getSystemService(AudioManager.class);
        focus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                        .build())
                .setOnAudioFocusChangeListener(this::onFocusChange, h)
                .build();
        session = new MediaSession(this, "Crosswave Video");
        session.setCallback(new MediaSession.Callback() {
            @Override public void onPlay() { play(); }
            @Override public void onPause() { pause(); }
            @Override public void onSeekTo(long ms) { seekTo(ms * 1000); }
            @Override public void onSkipToNext() { go(1); }
            @Override public void onSkipToPrevious() { previous(); }
            @Override public void onFastForward() { seekBy(STEP_US); }
            @Override public void onRewind() { seekBy(-STEP_US); }
            @Override public void onStop() { close(); }
        }, h);
        session.setActive(true);
        IntentFilter f = new IntentFilter(ACTION_PIP);
        f.addAction(AudioManager.ACTION_AUDIO_BECOMING_NOISY);
        f.addAction(ACTION_LOOK);
        registerReceiver(receiver, f, Context.RECEIVER_NOT_EXPORTED);
        load(getIntent());
        open(index);
    }

    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        setIntent(i);
        long was = (engine != null || casting()) && !items.isEmpty() ? items.get(index).id : -1;
        saveSpot();
        load(i);
        if (!items.isEmpty() && items.get(index).id == was) {
            // The same video chosen again, as when bringing it back from picture-in-picture, carries on instead of restarting.
            showItem();
            if (!casting()) play();
            poke();
            return;
        }
        open(index);
    }

    private void load(Intent i) {
        items.clear();
        index = 0;
        String json = i.getStringExtra(EXTRA_LIST);
        if (json != null) {
            try {
                JSONArray a = new JSONArray(json);
                for (int k = 0; k < a.length(); k++) {
                    JSONObject o = a.getJSONObject(k);
                    items.add(new Item(o.getLong("id"), o.optString("title", "Video"), o.optString("sub")));
                }
                index = Math.max(0, Math.min(i.getIntExtra(EXTRA_INDEX, 0), items.size() - 1));
            } catch (Exception e) {
                items.clear();
            }
        }
        Uri u = i.getData();
        if (items.isEmpty() && u != null) {
            try {
                items.add(new Item(ContentUris.parseId(u), titleOf(u), ""));
            } catch (RuntimeException ignored) {
            }
        }
    }

    private String titleOf(Uri u) {
        try (Cursor c = getContentResolver().query(u, new String[]{MediaStore.Video.Media.TITLE}, null, null, null)) {
            if (c != null && c.moveToFirst() && c.getString(0) != null) return c.getString(0);
        } catch (Exception ignored) {
        }
        return "Video";
    }

    private static Uri uri(Item it) {
        return MediaRepo.uri("video", it.id);
    }

    /** Starts items[i], where the user left off last time; on the TV while casting. */
    private void open(int i) {
        if (items.isEmpty()) {
            finish();
            return;
        }
        long resume = App.I.store.videoPosition(items.get(i).id);
        if (casting()) castItem(i, resume, 0, castSubKey());
        else openHere(i, resume, true);
    }

    /** Plays items[i] here from resume ms, or waits there paused. */
    private void openHere(int i, long resume, boolean play) {
        if (engine != null) {
            engine.release();
            engine = null;
        }
        index = i;
        Item it = items.get(i);
        playingId = it.id;
        App.I.store.videoOpened(it.id, it.title, it.sub);
        engine = new VideoEngine(this, uri(it), resume * 1000, this);
        engine.setSubtitleChoice(subChoice);
        subsView.bind(engine.subs);
        if (surface != null) engine.setSurface(surface);
        if (play) am.requestAudioFocus(focus);
        engine.start(play);
        spinner.setVisibility(View.VISIBLE);
        showItem();
        bar.set(0);
        if (resume > 0) showNote("Resuming at " + time(resume) + "  ·  Y for Start Over");
        session.setMetadata(new MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, it.title)
                .putString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE, it.sub)
                .build());
        playingChanged();
    }

    private void showItem() {
        Item it = items.get(index);
        title.setText(it.title);
        List<String> s = new ArrayList<>();
        if (!it.sub.isEmpty()) s.add(it.sub);
        if (items.size() > 1) s.add((index + 1) + " of " + items.size());
        sub.setText(String.join("  ·  ", s));
        sub.setVisibility(s.isEmpty() ? View.GONE : View.VISIBLE);
        prevBtn.setAlpha(index > 0 ? 1f : 0.35f);
        nextBtn.setAlpha(index < items.size() - 1 ? 1f : 0.35f);
    }

    /** Remembers the spot in the current video (where the TV is, while casting); finished or barely started videos start over next time. */
    private void saveSpot() {
        if (items.isEmpty() || (casting() ? cast == null : engine == null)) return;
        long p = positionMs(), d = durationMs();
        boolean keep = d > 120_000 && p > 15_000 && p < d - 60_000;
        App.I.store.saveVideoPosition(items.get(index).id, keep ? p : 0);
    }

    private long positionMs() {
        if (casting()) return cast != null ? Math.round(cast.position() * 1000) : castFromMs;
        return engine == null ? 0 : engine.positionUs() / 1000;
    }

    private long durationMs() {
        if (casting()) return cast != null ? Math.round(cast.duration() * 1000) : castLengthMs;
        return engine == null ? 0 : engine.durationUs() / 1000;
    }

    /** Playing, or on its way to (the TV loading the video counts). */
    private boolean isPlaying() {
        if (!casting()) return engine != null && engine.playing();
        if (cast == null) return true;
        String s = cast.state();
        return "playing".equals(s) || "loading".equals(s) || "buffering".equals(s) || "connecting".equals(s);
    }

    // ---------- playback ----------

    private void play() {
        if (casting()) {
            if (cast != null) cast.play();
            return;
        }
        if (engine == null) return;
        pausedForFocus = false;
        am.requestAudioFocus(focus);
        engine.play();
        playingChanged();
    }

    private void pause() {
        if (casting()) {
            if (cast != null) cast.pause();
            return;
        }
        pauseHere();
    }

    /** Pauses the video here, never the TV's (headphones unplugged, another app's sound, leaving the player). */
    private void pauseHere() {
        if (engine == null || !engine.playing()) return;
        engine.pause();
        playingChanged();
        saveSpot();
    }

    private void toggle() {
        if (casting()) {
            if (cast == null) return;
            switch (cast.state()) {
                case "error":
                    castItem(index, positionMs(), durationMs(), castSubKey());
                    return;
                case "finished":
                    cast.seek(0);
                    flash(R.drawable.ic_play);
                    return;
                default:
            }
            if (isPlaying()) {
                cast.pause();
                flash(R.drawable.ic_pause);
            } else {
                cast.play();
                flash(R.drawable.ic_play);
            }
            return;
        }
        if (engine == null) return;
        if (engine.playing()) {
            pause();
            flash(R.drawable.ic_pause);
        } else {
            play();
            flash(R.drawable.ic_play);
        }
    }

    private void seekBy(long deltaUs) {
        if (casting()) {
            if (cast != null) cast.seek(cast.position() + deltaUs / 1e6);
        } else {
            if (engine == null) return;
            engine.seekBy(deltaUs);
        }
        flash(deltaUs < 0 ? R.drawable.ic_rewind : R.drawable.ic_forward);
        afterSeek();
    }

    private void seekTo(long us) {
        if (casting()) {
            if (cast != null) cast.seek(us / 1e6);
        } else {
            if (engine == null) return;
            engine.seekTo(us);
        }
        afterSeek();
    }

    private void afterSeek() {
        progress();
        updateSession();
        subsFrames();
        poke();
    }

    private void subsFrames() {
        if (subsFramePosted || engine == null) return;
        subsFramePosted = true;
        subsView.postOnAnimation(subsFrame);
    }

    private void go(int d) {
        int ni = index + d;
        if (ni < 0 || ni >= items.size()) return;
        saveSpot();
        open(ni);
    }

    /** Back to the start of this video, or to the previous one when it just started. */
    private void previous() {
        if ((engine != null || casting()) && (index == 0 || positionMs() > 5_000)) {
            seekTo(0);
            flash(R.drawable.ic_prev);
        } else {
            go(-1);
        }
    }

    /** B: leaves the player; a video on a TV stops there too. */
    private void close() {
        if (casting()) {
            saveSpot();
            endCast();
            Toast.makeText(this, "Stopped casting", Toast.LENGTH_SHORT).show();
        }
        if (engine != null) engine.pause();
        finish();
    }

    private void playingChanged() {
        boolean on = isPlaying();
        FlatIcon.put(playBtn, on ? R.drawable.ic_pause : R.drawable.ic_play);
        // A remote for the TV may sleep: the video keeps being served with the screen off.
        if (on && !casting()) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        App.I.lights.video(on && !items.isEmpty() ? uri(items.get(index)) : null);
        updateSession();
        updatePip();
        subsFrames();
        poke();
    }

    private void updateSession() {
        if (engine == null && !casting()) return;
        boolean on = isPlaying();
        long actions = PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE | PlaybackState.ACTION_PLAY_PAUSE
                | PlaybackState.ACTION_SEEK_TO | PlaybackState.ACTION_FAST_FORWARD | PlaybackState.ACTION_REWIND
                | PlaybackState.ACTION_STOP | PlaybackState.ACTION_SKIP_TO_PREVIOUS
                | (index < items.size() - 1 ? PlaybackState.ACTION_SKIP_TO_NEXT : 0);
        session.setPlaybackState(new PlaybackState.Builder()
                .setActions(actions)
                .setState(on ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED,
                        positionMs(), on ? 1f : 0f, SystemClock.elapsedRealtime())
                .build());
    }

    private void onFocusChange(int change) {
        switch (change) {
            case AudioManager.AUDIOFOCUS_LOSS:
                pauseHere();
                break;
            case AudioManager.AUDIOFOCUS_LOSS_TRANSIENT:
                if (engine != null && engine.playing()) {
                    pauseHere();
                    pausedForFocus = true;
                }
                break;
            case AudioManager.AUDIOFOCUS_GAIN:
                if (pausedForFocus && !casting()) play();
                break;
            default:
                break;
        }
    }

    // ---------- VideoEngine.Listener ----------

    @Override
    public void onVideoSize(int width, int height) {
        aspect = width / (float) height;
        fit.setAspect(aspect);
        subsView.setVideoHeight(height);
        updatePip();
    }

    @Override
    public void onReady() {
        spinner.setVisibility(View.GONE);
        if (engine != null && engine.durationUs() > 0) {
            Item it = items.get(index);
            session.setMetadata(new MediaMetadata.Builder()
                    .putString(MediaMetadata.METADATA_KEY_TITLE, it.title)
                    .putString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE, it.sub)
                    .putLong(MediaMetadata.METADATA_KEY_DURATION, engine.durationUs() / 1000)
                    .build());
        }
        updateSession();
        progress();
    }

    @Override
    public void onEnded() {
        App.I.store.saveVideoPosition(items.get(index).id, 0);
        if (index < items.size() - 1) open(index + 1);
        else close();
    }

    @Override
    public void onError(String message) {
        App.I.store.saveVideoPosition(items.get(index).id, 0);
        showNote(message);
        spinner.setVisibility(View.GONE);
        h.postDelayed(() -> {
            if (index < items.size() - 1) open(index + 1);
            else close();
        }, 2500);
    }

    // ---------- picture-in-picture ----------

    private boolean pipAvailable() {
        return getPackageManager().hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE);
    }

    private void enterPip() {
        if (!pipAvailable()) {
            showNote("Picture-in-picture isn't available on this device");
            return;
        }
        showControlsNow(false);
        try {
            enterPictureInPictureMode(pipParams());
        } catch (RuntimeException e) {
            Log.w(App.TAG, "picture-in-picture failed: " + e);
            poke();
        }
    }

    /** Keeps the system's picture-in-picture setup current: shape, buttons, and Home entering it while playing. */
    private void updatePip() {
        if (!pipAvailable() || isFinishing()) return;
        try {
            setPictureInPictureParams(pipParams());
        } catch (RuntimeException e) {
            Log.w(App.TAG, "picture-in-picture params: " + e);
        }
    }

    private PictureInPictureParams pipParams() {
        float a = casting() ? 16f / 9f : Math.max(0.42f, Math.min(2.39f, aspect));
        PictureInPictureParams.Builder b = new PictureInPictureParams.Builder()
                .setAspectRatio(new Rational(Math.round(a * 1000), 1000))
                .setActions(pipActions())
                .setAutoEnterEnabled(isPlaying())
                .setSeamlessResizeEnabled(false);
        Rect r = new Rect();
        if (!casting() && video.getGlobalVisibleRect(r) && !r.isEmpty()) b.setSourceRectHint(r);
        if (!items.isEmpty()) b.setTitle(items.get(index).title).setSubtitle(items.get(index).sub);
        return b.build();
    }

    private List<RemoteAction> pipActions() {
        boolean on = isPlaying(), hasNext = index < items.size() - 1;
        int max = getMaxNumPictureInPictureActions();
        List<RemoteAction> out = new ArrayList<>();
        if (max >= 3) out.add(action(A_REWIND, R.drawable.ic_rewind, "Back 10 seconds"));
        out.add(on ? action(A_PAUSE, R.drawable.ic_pause, "Pause") : action(A_PLAY, R.drawable.ic_play, "Play"));
        if (hasNext && max >= 4) out.add(action(A_FORWARD, R.drawable.ic_forward, "Forward 10 seconds"));
        out.add(hasNext ? action(A_NEXT, R.drawable.ic_next, "Next video") : action(A_FORWARD, R.drawable.ic_forward, "Forward 10 seconds"));
        return out.size() > max ? out.subList(0, Math.max(0, max)) : out;
    }

    private RemoteAction action(int id, int icon, String label) {
        Intent i = new Intent(ACTION_PIP).setPackage(getPackageName()).putExtra("a", id);
        PendingIntent pi = PendingIntent.getBroadcast(this, id, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        return new RemoteAction(Icon.createWithResource(this, FlatIcon.of(icon)), label, label, pi);
    }

    @Override
    protected void onUserLeaveHint() {
        super.onUserLeaveHint();
        if (isPlaying()) showControlsNow(false);
    }

    @Override
    public void onPictureInPictureModeChanged(boolean pip, Configuration cfg) {
        super.onPictureInPictureModeChanged(pip, cfg);
        inPip = pip;
        castCompact(pip);
        if (pip) {
            showControlsNow(false);
            flash.animate().cancel();
            flash.setAlpha(0f);
            note.setAlpha(0f);
        } else {
            hideSystemUi();
            poke();
        }
    }

    // ---------- lifecycle ----------

    @Override
    protected void onStart() {
        super.onStart();
        visible = true;
        h.removeCallbacks(tick);
        h.post(tick);
    }

    @Override
    protected void onPause() {
        super.onPause();
        // The menu resumes, and reads the play history, before onStop and onDestroy run.
        saveSpot();
    }

    @Override
    protected void onStop() {
        super.onStop();
        visible = false;
        h.removeCallbacks(tick);
        if (isFinishing()) return;
        // The TV plays on, with the player staying behind as its remote (open the video again to get it back).
        if (casting()) return;
        PowerManager pm = getSystemService(PowerManager.class);
        boolean screenOn = pm == null || pm.isInteractive();
        if (isInPictureInPictureMode() && screenOn) return;
        pauseHere();
        // Sent behind another app without picture-in-picture (Home while paused): close, keeping the spot.
        if (screenOn) finish();
    }

    @Override
    protected void onDestroy() {
        h.removeCallbacksAndMessages(null);
        subsView.removeCallbacks(subsFrame);
        saveSpot();
        if (casting()) endCast();
        stopLooking();
        playingId = -1;
        if (engine != null) engine.release();
        engine = null;
        App.I.lights.video(null);
        session.release();
        am.abandonAudioFocusRequest(focus);
        unregisterReceiver(receiver);
        super.onDestroy();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) hideSystemUi();
    }

    private void hideSystemUi() {
        WindowInsetsController c = getWindow().getInsetsController();
        if (c != null) {
            c.hide(WindowInsets.Type.systemBars());
            c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        }
    }

    // ---------- keys ----------

    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        String k = MainActivity.map(e.getKeyCode());
        if (k == null) return super.dispatchKeyEvent(e);
        if (e.getAction() == KeyEvent.ACTION_DOWN) key(k, e.getRepeatCount() > 0);
        return true;
    }

    private void key(String k, boolean repeat) {
        switch (k) {
            case "left": seekBy(-STEP_US); return;
            case "right": seekBy(STEP_US); return;
            case "up": seekBy(JUMP_US); return;
            case "down": seekBy(-JUMP_US); return;
            default: break;
        }
        if (repeat) return;
        switch (k) {
            case "ok": case "playpause": toggle(); break;
            case "l1": case "prev": previous(); break;
            case "r1": case "next": go(1); break;
            case "x": enterPip(); break;
            case "options": case "start": options(); break;
            case "back": close(); break;
            default: poke(); break;
        }
    }

    private void options() {
        if (casting()) {
            castOptions();
            return;
        }
        if (engine == null) return;
        List<String> labels = new ArrayList<>();
        List<Runnable> acts = new ArrayList<>();
        labels.add("Picture-in-Picture");
        acts.add(this::enterPip);
        labels.add("Start Over");
        acts.add(() -> {
            seekTo(0);
            play();
        });
        labels.add("Cast to TV…");
        acts.add(this::pickTv);
        List<VideoEngine.Track> tracks = engine.audioTracks();
        if (tracks.size() > 1) {
            for (VideoEngine.Track t : tracks) {
                labels.add((t.selected ? "✓  " : "      ") + "Sound: " + t.label());
                acts.add(() -> {
                    if (engine == null || t.selected) return;
                    engine.selectAudio(t.stream);
                    showNote("Sound: " + t.label());
                });
            }
        }
        List<Subs.Track> subs = engine.subtitleTracks();
        if (!subs.isEmpty()) {
            int showing = engine.subtitleStream();
            labels.add((showing < 0 ? "✓  " : "      ") + "Subtitles: Off");
            acts.add(() -> setSubtitles(null));
            for (Subs.Track t : subs) {
                labels.add((t.stream == showing ? "✓  " : "      ") + "Subtitles: " + t.label());
                acts.add(() -> setSubtitles(t));
            }
        }
        poke();
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(items.get(index).title)
                .setItems(labels.toArray(new String[0]), (d, which) -> acts.get(which).run())
                .show();
    }

    /** Shows a subtitle track (null for none); the next videos in this player start with the same choice. */
    private void setSubtitles(Subs.Track t) {
        if (engine == null) return;
        int showing = engine.subtitleStream();
        if (t == null ? showing < 0 : t.stream == showing) return;
        subChoice = t == null ? "off" : t.key();
        engine.selectSubtitle(t == null ? -1 : t.stream);
        showNote(t == null ? "Subtitles off" : "Subtitles: " + t.label());
        subsFrames();
    }

    // ---------- casting ----------

    /** On a TV, or getting ready to be. */
    private boolean casting() {
        return castTo != null || (cast != null && !cast.isOver());
    }

    /** The cast entry follows the live session, and clears when none is active. */
    private void syncCastEntry() {
        if (cast != null && !cast.isOver()) CastEntry.set(cast.state());
        else CastEntry.clear();
    }

    private String castName() {
        return castTo != null ? castTo.name : cast != null ? cast.device.name : "the TV";
    }

    private void castOptions() {
        List<String> labels = new ArrayList<>();
        List<Runnable> acts = new ArrayList<>();
        labels.add("Stop Casting (Play Here)");
        acts.add(this::stopCast);
        labels.add("Start Over");
        acts.add(() -> {
            seekTo(0);
            play();
        });
        labels.add("Picture-in-Picture");
        acts.add(this::enterPip);
        labels.add("Cast to Another TV…");
        acts.add(this::pickTv);
        if (cast != null && castBuilt != null && !castBuilt.trackNames.isEmpty()) {
            int shown = cast.shownTrack();
            labels.add((shown == 0 ? "✓  " : "      ") + "Subtitles: Off");
            acts.add(() -> castSubtitles(0));
            for (int k = 0; k < castBuilt.trackNames.size(); k++) {
                int id = k + 1;
                labels.add((shown == id ? "✓  " : "      ") + "Subtitles: " + castBuilt.trackNames.get(k));
                acts.add(() -> castSubtitles(id));
            }
        }
        poke();
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Casting to " + castName())
                .setItems(labels.toArray(new String[0]), (d, which) -> acts.get(which).run())
                .show();
    }

    /** Shows the TV's subtitle track id (0 for none); playing here later starts with the same choice. */
    private void castSubtitles(int id) {
        if (cast == null || castBuilt == null) return;
        cast.showTrack(id);
        subChoice = id == 0 ? "off" : castBuilt.trackKeys.get(id - 1);
        showNote(id == 0 ? "Subtitles off" : "Subtitles: " + castBuilt.trackNames.get(id - 1));
    }

    /** The subtitles to show on the TV, by Subs.Track key: the ones showing now, here or on the TV; null for none. */
    private String castSubKey() {
        if (cast != null && !cast.isOver() && castBuilt != null) {
            int shown = cast.shownTrack();
            return shown > 0 && shown <= castBuilt.trackKeys.size() ? castBuilt.trackKeys.get(shown - 1) : null;
        }
        if (engine != null) {
            int showing = engine.subtitleStream();
            for (Subs.Track t : engine.subtitleTracks()) if (t.stream == showing) return t.key();
            return null;
        }
        return "off".equals(subChoice) ? null : subChoice;
    }

    /** The TVs on the Wi-Fi, looked for while this shows. */
    private void pickTv() {
        if (discovery == null) discovery = new Discovery(this);
        testReceiver();
        tvs.clear();
        tvs.addAll(discovery.devices());
        tvAdapter = new ArrayAdapter<>(this, android.R.layout.simple_list_item_1, new ArrayList<>());
        tvLookSince = SystemClock.uptimeMillis();
        ListView list = new ListView(this);
        list.setPadding(dp(8), 0, dp(8), 0);
        list.setAdapter(tvAdapter);
        list.setOnItemClickListener((p, v, which, id) -> {
            if (which >= tvs.size()) return;
            CastDevice d = tvs.get(which);
            if (tvPicker != null) tvPicker.dismiss();
            startCast(d);
        });
        refreshTvs();
        tvPicker = new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Cast to TV")
                .setView(list)
                .setNegativeButton("Cancel", null)
                .create();
        tvPicker.setOnDismissListener(x -> {
            tvPicker = null;
            tvAdapter = null;
            if (discovery != null) discovery.stop();
        });
        tvPicker.show();
        discovery.start(found -> {
            tvs.clear();
            tvs.addAll(found);
            refreshTvs();
        });
        h.postDelayed(this::refreshTvs, TV_PATIENCE_MS + 100);
    }

    private void refreshTvs() {
        if (tvAdapter == null) return;
        tvAdapter.clear();
        for (CastDevice d : tvs) {
            boolean now = cast != null && !cast.isOver() && cast.device.id.equals(d.id);
            tvAdapter.add(d.name + (now ? "  ·  casting" : d.model.isEmpty() || d.model.equals(d.name) ? "" : "  ·  " + d.model));
        }
        if (tvs.isEmpty()) tvAdapter.add(SystemClock.uptimeMillis() - tvLookSince < TV_PATIENCE_MS ? "Looking for TVs on this Wi-Fi…"
                : "No TVs found. The TV or Chromecast has to be on and on the same Wi-Fi as the Thor.");
        tvAdapter.notifyDataSetChanged();
    }

    private void stopLooking() {
        if (tvPicker != null) tvPicker.dismiss();
        if (discovery != null) discovery.stop();
    }

    /** For tests without a TV: `adb shell setprop debug.crosswave.cast HOST:PORT` lists a receiver at that address. */
    private void testReceiver() {
        String v = "";
        try {
            Process p = Runtime.getRuntime().exec(new String[] {"getprop", "debug.crosswave.cast"});
            try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                String line = r.readLine();
                v = line == null ? "" : line.trim();
            }
        } catch (IOException ignored) {
        }
        int colon = v.lastIndexOf(':');
        if (colon <= 0) return;
        try {
            int port = Integer.parseInt(v.substring(colon + 1));
            discovery.add(new CastDevice("manual:" + v, "Test receiver (" + v + ")", "", v.substring(0, colon), port));
        } catch (NumberFormatException ignored) {
        }
    }

    /** Plays the video on d from where it is here. */
    private void startCast(CastDevice d) {
        if (items.isEmpty()) return;
        if (cast != null && !cast.isOver() && cast.device.id.equals(d.id)) return;
        long at = positionMs(), length = durationMs();
        String want = castSubKey();
        saveSpot();
        if (cast != null && !cast.isOver()) {
            // Moving to another TV: the first one stops.
            CastSession old = cast;
            cast = null;
            syncCastEntry();
            old.end();
        }
        if (engine != null) {
            engine.release();
            engine = null;
        }
        am.abandonAudioFocusRequest(focus);
        castTo = d;
        castItem(index, at, length, want);
    }

    /** Gets items[i] ready for the TV (reading its subtitles off the main thread), then plays it there from at ms. */
    private void castItem(int i, long at, long length, String want) {
        index = i;
        Item it = items.get(i);
        playingId = it.id;
        App.I.store.videoOpened(it.id, it.title, it.sub);
        int g = ++castGen;
        castFromMs = at;
        castLengthMs = length;
        showItem();
        showCasting(it, "Getting ready…");
        playingChanged();
        Context app = getApplicationContext();
        new Thread(() -> {
            VideoCast.Built b = null;
            String why = null;
            try {
                b = VideoCast.build(app, it.id, it.title, it.sub, at, length, want);
            } catch (IOException | RuntimeException e) {
                Log.w(App.TAG, "cast: " + e);
                why = e.getMessage();
            }
            VideoCast.Built built = b;
            String err = why;
            h.post(() -> castReady(g, built, err));
        }, "cast-build").start();
    }

    private void castReady(int g, VideoCast.Built b, String why) {
        if (g != castGen || isDestroyed()) {
            // Called off while it got ready (unless a newer video for the TV is on its way).
            if (!casting()) {
                MediaServer.get().clear();
                syncCastEntry();
            }
            return;
        }
        boolean on = cast != null && !cast.isOver();
        CastDevice d = castTo != null ? castTo : on ? cast.device : null;
        castTo = null;
        if (b == null || d == null) {
            String msg = why == null || why.isEmpty() ? "This video couldn't be cast" : why;
            showNote(msg);
            if (on) {
                castState.setText(msg);
                return;
            }
            MediaServer.get().clear();
            hideCasting();
            syncCastEntry();
            openHere(index, castFromMs, false);
            return;
        }
        List<String> old = castBuilt == null ? null : castBuilt.urls;
        castBuilt = b;
        if (b.thumb != null) castArt.setImageBitmap(b.thumb);
        if (on && cast.device.id.equals(d.id)) cast.load(b.media);
        else cast = CastSession.start(d, b.media, castListener);
        if (old != null) for (String u : old) MediaServer.get().remove(u);
        stopLooking();
        lastCastState = "";
        castChanged();
    }

    private String lastCastState = "";

    /** The TV's state, position or subtitles changed. */
    private void castChanged() {
        if (cast == null) return;
        String s = cast.state(), line;
        switch (s) {
            case "connecting": line = "Connecting…"; break;
            case "loading":
            case "buffering": line = "Loading…"; break;
            case "playing": line = "Playing"; break;
            case "paused": line = "Paused"; break;
            case "finished": line = "Finished"; break;
            case "error": line = cast.error() + "  ·  A to try again"; break;
            default: line = "Ready";
        }
        castLine.setText("Casting to " + cast.device.name);
        castState.setText(line);
        if (!s.equals(lastCastState)) {
            lastCastState = s;
            playingChanged();
            if ("finished".equals(s)) castFinished();
        } else {
            updateSession();
        }
        long now = SystemClock.uptimeMillis();
        if (now - castSavedAt > 10_000 && ("playing".equals(s) || "paused".equals(s))) {
            castSavedAt = now;
            saveSpot();
        }
        syncCastEntry();
    }

    /** The video ended on the TV: the next one in the list goes there, as it would here. */
    private void castFinished() {
        App.I.store.saveVideoPosition(items.get(index).id, 0);
        if (index >= items.size() - 1) return;
        int at = castGen;
        h.postDelayed(() -> {
            if (at == castGen && cast != null && "finished".equals(cast.state())) go(1);
        }, 1200);
    }

    /** The TV session is over: the video carries on here from where the TV was (paused when the TV dropped out). */
    private void castEnded(String why) {
        CastSession s = cast;
        long at = Math.round(s.position() * 1000), length = Math.round(s.duration() * 1000);
        cast = null;
        castTo = null;
        castGen++;
        lastCastState = "";
        castBuilt = null;
        syncCastEntry();
        MediaServer.get().clear();
        if (!items.isEmpty()) {
            boolean keep = length > 120_000 && at > 15_000 && at < length - 60_000;
            App.I.store.saveVideoPosition(items.get(index).id, keep ? at : 0);
        }
        hideCasting();
        if (!visible && !inPip) {
            // Nobody is looking at the player: it closes, keeping the spot.
            finish();
            return;
        }
        openHere(index, at, why == null);
        showNote(why == null ? "Stopped casting. Playing here" : why);
    }

    /** Back to playing here, from where the TV was. */
    private void stopCast() {
        if (cast != null && !cast.isOver()) {
            cast.end();
        } else if (castTo != null) {
            castTo = null;
            castGen++;
            MediaServer.get().clear();
            hideCasting();
            syncCastEntry();
            openHere(index, castFromMs, true);
        }
    }

    /** Stops the TV for good (the player is closing). */
    private void endCast() {
        castGen++;
        castTo = null;
        CastSession s = cast;
        cast = null;
        if (s != null) s.end();
        castBuilt = null;
        syncCastEntry();
        MediaServer.get().clear();
        stopLooking();
    }

    private void showCasting(Item it, String state) {
        castView.setVisibility(View.VISIBLE);
        castLine.setText("Casting to " + castName());
        castTitle.setText(it.title);
        castState.setText(state);
        hints.setText(CAST_HINTS);
        spinner.setVisibility(View.GONE);
    }

    private void hideCasting() {
        castView.setVisibility(View.GONE);
        castArt.setImageDrawable(null);
        hints.setText(HINTS);
    }

    /** In the picture-in-picture window (about 230 × 130 dp) the card keeps the TV and its state only. */
    private void castCompact(boolean on) {
        ViewGroup.LayoutParams lp = castIcon.getLayoutParams();
        lp.width = lp.height = dp(on ? 28 : 72);
        castIcon.setLayoutParams(lp);
        castLine.setTextSize(TypedValue.COMPLEX_UNIT_SP, on ? 13 : 24);
        castState.setTextSize(TypedValue.COMPLEX_UNIT_SP, on ? 11 : 15);
        castTitle.setVisibility(on ? View.GONE : View.VISIBLE);
        castCard.setPadding(dp(on ? 8 : 0), 0, dp(on ? 8 : 0), 0);
    }

    // ---------- the screen ----------

    private int dp(float v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()));
    }

    private void buildViews() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        fit = new Fit(this);
        video = new SurfaceView(this);
        fit.addView(video);
        subsView = new SubtitleView(this);
        fit.addView(subsView);
        root.addView(fit, new FrameLayout.LayoutParams(-1, -1));
        castView = buildCastView();
        root.addView(castView, new FrameLayout.LayoutParams(-1, -1));
        video.getHolder().addCallback(new SurfaceHolder.Callback() {
            @Override
            public void surfaceCreated(SurfaceHolder sh) {
                surface = sh.getSurface();
                if (engine != null) engine.setSurface(surface);
            }

            @Override
            public void surfaceChanged(SurfaceHolder sh, int format, int w, int hgt) {
            }

            @Override
            public void surfaceDestroyed(SurfaceHolder sh) {
                surface = null;
                if (engine != null) engine.setSurface(null);
            }
        });
        video.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if (l != ol || t != ot || r != or || b != ob) updatePip();
        });

        spinner = new ProgressBar(this);
        spinner.setIndeterminateTintList(ColorStateList.valueOf(0xCCFFFFFF));
        // Its path, dark: the last picture of the video before can still be there.
        GradientDrawable path = new GradientDrawable();
        path.setShape(GradientDrawable.RING);
        path.setLevel(10000);
        path.setInnerRadius(dp(13.5f));
        path.setThickness(dp(6));
        path.setColor(0xB3070605);
        spinner.setBackground(path);
        root.addView(spinner, new FrameLayout.LayoutParams(dp(44), dp(44), Gravity.CENTER));

        flash = new ImageView(this);
        flash.setBackground(oval(0x8C000000));
        flash.setPadding(dp(18), dp(18), dp(18), dp(18));
        flash.setAlpha(0f);
        root.addView(flash, new FrameLayout.LayoutParams(dp(80), dp(80), Gravity.CENTER));

        controls = buildControls();
        root.addView(controls, new FrameLayout.LayoutParams(-1, -1));

        note = text(14, 0xFFFFFFFF, false);
        GradientDrawable nb = new GradientDrawable();
        nb.setColor(0xB3000000);
        nb.setCornerRadius(dp(18));
        note.setBackground(nb);
        note.setPadding(dp(16), dp(8), dp(16), dp(8));
        note.setAlpha(0f);
        FrameLayout.LayoutParams np = new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER_HORIZONTAL | Gravity.TOP);
        np.topMargin = dp(84);
        root.addView(note, np);

        root.setOnClickListener(v -> {
            if (controls.getVisibility() == View.VISIBLE) showControls(false);
            else poke();
        });
        noFocus(root);
        setContentView(root);
    }

    /**
     * Keys are all handled in dispatchKeyEvent, so nothing here may take focus. Clickable views are focusable by
     * default, and then the first d-pad press after a touch is spent leaving touch mode (it never reaches
     * dispatchKeyEvent) and the focused view gets the system's grey focus highlight.
     */
    private static void noFocus(View v) {
        v.setFocusable(View.NOT_FOCUSABLE);
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int k = 0; k < g.getChildCount(); k++) noFocus(g.getChildAt(k));
        }
    }

    private View buildControls() {
        FrameLayout c = new FrameLayout(this);

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.VERTICAL);
        top.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0xC0000000, 0x00000000}));
        top.setPadding(dp(30), dp(22), dp(30), dp(48));
        title = text(21, 0xFFFFFFFF, true);
        sub = text(14, 0xCCFFFFFF, false);
        top.addView(title);
        top.addView(sub);
        c.addView(top, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));

        LinearLayout bottom = new LinearLayout(this);
        bottom.setOrientation(LinearLayout.VERTICAL);
        bottom.setBackground(new GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP, new int[]{0xD0000000, 0x00000000}));
        bottom.setPadding(dp(28), dp(56), dp(28), dp(14));

        bar = new Bar(this);
        bottom.addView(bar, new LinearLayout.LayoutParams(-1, dp(26)));

        LinearLayout times = new LinearLayout(this);
        pos = text(13, 0xE6FFFFFF, false);
        dur = text(13, 0xB3FFFFFF, false);
        View gap = new View(this);
        times.addView(pos);
        times.addView(gap, new LinearLayout.LayoutParams(0, 1, 1));
        times.addView(dur);
        times.setPadding(dp(4), 0, dp(4), 0);
        bottom.addView(times);

        FrameLayout row = new FrameLayout(this);
        LinearLayout mid = new LinearLayout(this);
        mid.setGravity(Gravity.CENTER_VERTICAL);
        prevBtn = button(R.drawable.ic_prev, "Previous", 44, v -> previous());
        nextBtn = button(R.drawable.ic_next, "Next", 44, v -> go(1));
        playBtn = button(R.drawable.ic_pause, "Play or pause", 58, v -> toggle());
        mid.addView(prevBtn);
        mid.addView(button(R.drawable.ic_rewind, "Back 10 seconds", 44, v -> seekBy(-STEP_US)));
        mid.addView(playBtn);
        mid.addView(button(R.drawable.ic_forward, "Forward 10 seconds", 44, v -> seekBy(STEP_US)));
        mid.addView(nextBtn);
        row.addView(mid, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        row.addView(button(R.drawable.ic_pip, "Picture-in-picture", 44, v -> enterPip()),
                new FrameLayout.LayoutParams(-2, -2, Gravity.END | Gravity.CENTER_VERTICAL));
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(-1, -2);
        rp.topMargin = dp(2);
        bottom.addView(row, rp);

        hints = text(12, 0x99FFFFFF, false);
        hints.setText(HINTS);
        hints.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(-1, -2);
        hp.topMargin = dp(8);
        bottom.addView(hints, hp);
        c.addView(bottom, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        return c;
    }

    private static final String HINTS = "A  Play/Pause     ◀ ▶  10 s     ▲ ▼  1 min     L1 R1  Previous/Next     X  Picture-in-Picture     Y  Options     B  Back",
            CAST_HINTS = "A  Play/Pause     ◀ ▶  10 s     ▲ ▼  1 min     L1 R1  Previous/Next     X  Picture-in-Picture     Y  Options     B  Stop Casting";

    /** What the screen shows while the video plays on a TV: its thumbnail, blurred, behind where it's playing. */
    private View buildCastView() {
        FrameLayout v = new FrameLayout(this);
        v.setBackgroundColor(Color.BLACK);
        castArt = new ImageView(this);
        castArt.setScaleType(ImageView.ScaleType.CENTER_CROP);
        castArt.setColorFilter(0x99000000);
        castArt.setRenderEffect(RenderEffect.createBlurEffect(dp(28), dp(28), Shader.TileMode.CLAMP));
        v.addView(castArt, new FrameLayout.LayoutParams(-1, -1));
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        castIcon = new ImageView(this);
        FlatIcon.put(castIcon, R.drawable.ic_cast);
        card.addView(castIcon, new LinearLayout.LayoutParams(dp(72), dp(72)));
        castLine = text(24, 0xFFFFFFFF, true);
        castTitle = text(16, 0xE6FFFFFF, false);
        castState = text(15, 0xB3FFFFFF, false);
        for (TextView t : new TextView[] {castLine, castTitle, castState}) {
            t.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.topMargin = dp(8);
            card.addView(t, lp);
        }
        castCard = card;
        v.addView(card, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        v.setVisibility(View.GONE);
        return v;
    }

    /** Text over the video. Each letter has a dark edge, as in the Time Stranger look's menus (icons-flat.css). */
    private static final class Caption extends TextView {
        Caption(Context c) {
            super(c);
        }

        @Override
        protected void onDraw(Canvas c) {
            if (getLayout() != null) {
                Paint p = getPaint();
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeJoin(Paint.Join.ROUND);
                p.setStrokeWidth(1.5f * getResources().getDisplayMetrics().density);
                p.setColor(FlatIcon.DARK);
                c.save();
                c.translate(getTotalPaddingLeft(), getTotalPaddingTop());
                getLayout().draw(c);
                c.restore();
                p.setStyle(Paint.Style.FILL);
            }
            super.onDraw(c);
        }
    }

    private TextView text(float sp, int color, boolean bold) {
        TextView t = new Caption(this);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        t.setSingleLine(true);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        t.setShadowLayer(dp(3), 0, dp(1), 0x99000000);
        // Room for the dark edge of the first and the last letter.
        t.setPadding(dp(2), 0, dp(2), 0);
        if (bold) t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        return t;
    }

    private GradientDrawable oval(int color) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        d.setColor(color);
        return d;
    }

    private ImageButton button(int icon, String label, int sizeDp, View.OnClickListener l) {
        ImageButton b = new ImageButton(this);
        b.setContentDescription(label);
        b.setScaleType(ImageView.ScaleType.FIT_CENTER);
        int pad = dp(sizeDp / 4.5f);
        b.setPadding(pad, pad, pad, pad);
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(0x66FFFFFF), oval(0x26FFFFFF), null));
        FlatIcon.put(b, icon);
        b.setFocusable(false);
        b.setOnClickListener(v -> {
            l.onClick(v);
            poke();
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp));
        lp.setMargins(dp(10), 0, dp(10), 0);
        b.setLayoutParams(lp);
        return b;
    }

    /** Shows the controls, and hides them again after a while if a video is playing. */
    private void poke() {
        showControls(true);
        h.removeCallbacks(hideControls);
        if (isPlaying()) h.postDelayed(hideControls, 3500);
    }

    private void showControls(boolean on) {
        if (inPip) on = false;
        if (on) {
            if (controls.getVisibility() != View.VISIBLE) {
                controls.setAlpha(0f);
                controls.setVisibility(View.VISIBLE);
            }
            controls.animate().alpha(1f).setDuration(150).withEndAction(null).start();
        } else if (controls.getVisibility() == View.VISIBLE) {
            controls.animate().alpha(0f).setDuration(350).withEndAction(() -> controls.setVisibility(View.GONE)).start();
        }
    }

    private void showControlsNow(boolean on) {
        h.removeCallbacks(hideControls);
        controls.animate().cancel();
        controls.setAlpha(on ? 1f : 0f);
        controls.setVisibility(on ? View.VISIBLE : View.GONE);
    }

    private void flash(int icon) {
        if (inPip) return;
        FlatIcon.put(flash, icon);
        flash.animate().cancel();
        flash.setAlpha(1f);
        flash.animate().alpha(0f).setStartDelay(450).setDuration(300).start();
    }

    private void showNote(String s) {
        note.setText(s);
        note.animate().cancel();
        note.setAlpha(inPip ? 0f : 1f);
        h.removeCallbacks(hideNote);
        h.postDelayed(hideNote, 3500);
    }

    private void progress() {
        if ((engine == null && !casting()) || inPip) return;
        long p = positionMs(), d = durationMs();
        if (bar.dragging) p = (long) (bar.value * d);
        else bar.set(d > 0 ? p / (float) d : 0);
        pos.setText(time(p));
        dur.setText(d > 0 ? time(d) : "");
    }

    private static String time(long ms) {
        long s = Math.max(0, ms / 1000);
        return s >= 3600 ? String.format(Locale.ROOT, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60)
                : String.format(Locale.ROOT, "%d:%02d", s / 60, s % 60);
    }

    /** Fits the picture in the window at its own shape. */
    private static final class Fit extends FrameLayout {
        private float aspect = 16f / 9f;

        Fit(Context c) {
            super(c);
        }

        void setAspect(float a) {
            if (a > 0 && Math.abs(a - aspect) > 0.001f) {
                aspect = a;
                requestLayout();
            }
        }

        @Override
        protected void onMeasure(int ws, int hs) {
            int w = MeasureSpec.getSize(ws), hgt = MeasureSpec.getSize(hs);
            int cw = w, ch = Math.round(w / aspect);
            if (ch > hgt) {
                ch = hgt;
                cw = Math.round(hgt * aspect);
            }
            for (int i = 0; i < getChildCount(); i++) {
                getChildAt(i).measure(MeasureSpec.makeMeasureSpec(cw, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(ch, MeasureSpec.EXACTLY));
            }
            setMeasuredDimension(w, hgt);
        }

        @Override
        protected void onLayout(boolean changed, int l, int t, int r, int b) {
            for (int i = 0; i < getChildCount(); i++) {
                View v = getChildAt(i);
                int x = (r - l - v.getMeasuredWidth()) / 2, y = (b - t - v.getMeasuredHeight()) / 2;
                v.layout(x, y, x + v.getMeasuredWidth(), y + v.getMeasuredHeight());
            }
        }
    }

    /** The progress line; drag along it to seek. */
    private final class Bar extends View {
        float value;
        boolean dragging;
        private final Paint edge = new Paint(Paint.ANTI_ALIAS_FLAG), back = new Paint(Paint.ANTI_ALIAS_FLAG), front = new Paint(Paint.ANTI_ALIAS_FLAG);

        Bar(Context c) {
            super(c);
            edge.setColor(FlatIcon.DARK);
            back.setColor(0x47FFFFFF);
            front.setColor(Color.WHITE);
        }

        void set(float v) {
            value = Math.max(0, Math.min(1, v));
            invalidate();
        }

        @Override
        protected void onDraw(Canvas c) {
            float r = dp(dragging ? 8 : 6), th = dp(dragging ? 5 : 4), e = dp(1.5f), y = getHeight() / 2f;
            float x0 = r + e, x1 = getWidth() - r - e, x = x0 + (x1 - x0) * value;
            c.drawRoundRect(x0 - e, y - th / 2 - e, x1 + e, y + th / 2 + e, th / 2 + e, th / 2 + e, edge);
            c.drawCircle(x, y, r + e, edge);
            c.drawRoundRect(x0, y - th / 2, x1, y + th / 2, th / 2, th / 2, back);
            c.drawRoundRect(x0, y - th / 2, x, y + th / 2, th / 2, th / 2, front);
            c.drawCircle(x, y, r, front);
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            float r = dp(7.5f);
            float v = (e.getX() - r) / Math.max(1, getWidth() - 2 * r);
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    dragging = true;
                    getParent().requestDisallowInterceptTouchEvent(true);
                    // fall through
                case MotionEvent.ACTION_MOVE:
                    set(v);
                    progress();
                    poke();
                    return true;
                case MotionEvent.ACTION_UP:
                    if (dragging && durationMs() > 0) seekTo((long) (value * durationMs() * 1000));
                    dragging = false;
                    invalidate();
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    dragging = false;
                    invalidate();
                    return true;
                default:
                    return true;
            }
        }
    }
}
