package dev.crosswave.launcher;

import android.app.Activity;
import android.app.ActivityManager;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.PowerManager;
import android.os.SystemClock;
import android.text.TextUtils;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import dev.crossbeat.core.Track;
import dev.crossbeat.core.YouTube;
import dev.crossbeat.core.YouTubePlayer;

/**
 * YouTube's own player on the top screen, for the videos in the music queue. Nothing is drawn over it, and the video
 * stops when something else covers it. The row below it works the queue, or hands the video to one of YouTube's apps.
 * With one screen, the lyrics lie beside the video.
 */
public class TubeActivity extends Activity implements YouTubePlayer.Listener {
    private static final long STEP_MS = 10_000, SEEK_PAUSE_MS = 200;
    private static final int PLAIN = 0x26FFFFFF;
    /** How strong a symbol is that's switched off. */
    private static final int OFF = 153;
    /** The lyrics take this part of the width, as long as the video keeps the size YouTube recommends at least. */
    private static final float LYRICS_PART = 0.38f;
    private static final int LYRICS_MIN_DP = 240, VIDEO_MIN_DP = 480;
    /** These work the player while the controller is in the lyrics, too. */
    private static final List<String> PLAYER_KEYS = Arrays.asList("l1", "r1", "prev", "next", "playpause", "start");
    private static final String HINTS = "A  Play/Pause     ◀ ▶  10 s     L1 R1  Previous/Next     ▼  Buttons     X  YouTube     Y  YouTube Music     B  Close",
            ROW_HINTS = "A  Press     ◀ ▶  Choose     ▼  Lyrics     L1 R1  Previous/Next     ▲ B  Back to the Video",
            LYRICS_HINTS = "The controller is in the lyrics     L1 R1  Previous/Next     B  Back to the Video";

    /** The player that's open, from onCreate to onDestroy. This and all below belong to the main thread. */
    private static TubeActivity open;
    /** What show() asked for, until the player is in front. */
    private static Track asked;
    private static long askedAt;

    private YouTubePlayer player;
    private WebView web;
    private LinearLayout stage;
    private FrameLayout picture;
    /** The page with the lyrics beside the video, while they belong there. */
    private WebView lyrics;
    /** Whether the controller is in the lyrics, beside the video or on the bottom screen. */
    private boolean reading;
    /** Whether the video goes on once the user has typed. */
    private boolean goesOn;
    /** The queue's current track, or null once the queue moved on from this player. */
    private Track track;
    private long position, duration, soughtAt;
    /** looking: there's no video for the track yet, so what the player says is about the one before. */
    private boolean visible, playing, failed, looking;
    private String status = "";
    private TextView title, line, hints;
    private ImageButton playButton, lyricsButton;
    private final List<View> buttons = new ArrayList<>();
    /** The button the D-pad is on, or -1 while it works the video. */
    private int at = -1;

    /** Whether a video would be seen now: the menu or this player is in front on the top screen. */
    static boolean canShow() {
        if (open != null && open.visible && !open.isFinishing()) return true;
        MainActivity top = App.I.top;
        return top != null && App.I.topVisible && !top.textMode && Screens.topOn(App.I);
    }

    /** Plays a video from fromMs. */
    static void show(Track t, long fromMs) {
        asked = t;
        askedAt = fromMs;
        if (open != null && open.visible && !open.isFinishing()) {
            open.load();
            return;
        }
        Tunes.watching();
        App.I.opening(true, false);
        try {
            App.I.startActivity(new Intent(App.I, TubeActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), Screens.top());
        } catch (RuntimeException e) {
            Log.w(App.TAG, "could not open the YouTube player: " + e);
            App.I.back(true);
        }
    }

    /** The next song's video still has to be looked up. What played before stops. */
    static void look(Track t) {
        if (open == null || !open.visible || open.isFinishing()) {
            Tunes.say("Looking for “" + t.title + "” on YouTube…");
            return;
        }
        open.track = t;
        open.looking = true;
        open.playing(false);
        open.player.pause();
        open.title.setText(t.title);
        open.status("Looking for it on YouTube…");
    }

    /** The song that was looked up has no video to show. This stays here when the queue has nothing else either. */
    static void lost(String why) {
        Tunes.say(why);
        if (open != null && open.looking) open.status(why);
    }

    /** The queue moved on to something that isn't a video. */
    static void leave() {
        asked = null;
        if (open == null) return;
        open.track = null;
        open.player.pause();
        open.finish();
    }

    /** False when the video has to be shown anew. */
    static boolean play() {
        if (open == null || !open.visible || open.isFinishing() || open.looking || open.failed) return false;
        open.player.play();
        return true;
    }

    static void pause() {
        if (open != null) open.player.pause();
    }

    static void seek(long toMs) {
        if (open == null) return;
        open.position = toMs;
        open.player.seekTo(toMs);
        open.write();
    }

    // ---------- lyrics ----------

    /** Lyrics.tell(): whether the lyrics belong beside the video, and what their page should know. */
    static void lyrics(boolean beside, String news) {
        if (open == null || open.player == null) return;
        if (!beside) open.closeLyrics();
        else if (open.lyrics == null) open.openLyrics();
        if (!Lyrics.shown) open.read(false);
        open.lyricsButton.setImageAlpha(Lyrics.shown ? 255 : OFF);
        js(news);
    }

    /** Runs in the lyrics beside the video. */
    static void js(String code) {
        if (open != null && open.lyrics != null) open.lyrics.evaluateJavascript(code, null);
    }

    /** The controller comes back from the lyrics. False when this player isn't in front. */
    static boolean lyricsLeft() {
        if (open == null || !open.visible || open.isFinishing()) return false;
        if (open.reading) {
            open.read(false);
            open.move(open.buttons.indexOf(open.lyricsButton));
        }
        return true;
    }

    /** A text field covers this screen for a while. Nothing may lie over YouTube's player, so it stops and goes out of sight. */
    static void typing(boolean on) {
        if (open == null || open.web == null || on == (open.web.getAlpha() == 0)) return;
        if (on) {
            open.goesOn = open.playing;
            open.player.pause();
        }
        open.web.setAlpha(on ? 0 : 1);
        if (!on && open.goesOn) open.player.play();
    }

    private void openLyrics() {
        lyrics = new WebView(this);
        lyrics.setBackgroundColor(Color.BLACK);
        lyrics.setFocusable(View.NOT_FOCUSABLE);
        lyrics.setVerticalScrollBarEnabled(false);
        lyrics.setOverScrollMode(View.OVER_SCROLL_NEVER);
        WebSettings s = lyrics.getSettings();
        s.setJavaScriptEnabled(true);
        s.setTextZoom(100);
        s.setNeedInitialFocus(false);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        lyrics.setWebViewClient(new WebViewClient() {
            @Override
            public boolean onRenderProcessGone(WebView v, RenderProcessGoneDetail d) {
                CoroBugs.rendererGone(TubeActivity.this, "lyrics", d.didCrash());
                App.I.main.post(() -> {
                    closeLyrics();
                    Lyrics.tell();
                });
                return true;
            }
        });
        int all = getResources().getDisplayMetrics().widthPixels;
        int width = Math.max(dp(LYRICS_MIN_DP), Math.min(Math.round(all * LYRICS_PART), all - dp(VIDEO_MIN_DP)));
        stage.addView(lyrics, new LinearLayout.LayoutParams(width, -1));
        lyrics.loadUrl(App.I.server.url("/app/lyrics.html?t=" + App.I.server.token));
    }

    private void closeLyrics() {
        if (lyrics == null) return;
        stage.removeView(lyrics);
        lyrics.destroy();
        lyrics = null;
    }

    /** Hands the controller to the lyrics, or takes it back. */
    private void read(boolean on) {
        if (reading == on) return;
        reading = on;
        move(-1);
        Lyrics.key(on ? "enter" : "leave", false);
    }

    // ---------- lifecycle ----------

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        if (asked == null) {
            // The queue moved on before this opened, or Android brought it back without a queue.
            finish();
            return;
        }
        open = this;
        getWindow().setDecorFitsSystemWindows(false);
        build();
        hideSystemUi();
        openPlayer();
    }

    @Override
    protected void onStart() {
        super.onStart();
        visible = true;
        if (web != null) web.onResume();
        if (lyrics != null) lyrics.onResume();
        Lyrics.tell();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (player != null && asked != null) load();
    }

    @Override
    protected void onStop() {
        super.onStop();
        visible = false;
        if (player == null) return;
        player.hidden();
        web.onPause();
        if (lyrics != null) lyrics.onPause();
        read(false);
        playing(false);
        if (track != null) MusicService.videoClosed(track, position);
        // Still here when the screen comes back on, but not after a visit to another app.
        if (getSystemService(PowerManager.class).isInteractive()) finish();
    }

    @Override
    protected void onDestroy() {
        if (open == this) open = null;
        closeLyrics();
        if (player != null) closePlayer();
        super.onDestroy();
    }

    private void openPlayer() {
        web = new WebView(this);
        web.setBackgroundColor(Color.BLACK);
        web.setFocusable(View.NOT_FOCUSABLE);
        // Else the page's first button gets a frame whenever this window comes back.
        web.getSettings().setNeedInitialFocus(false);
        picture.addView(web);
        player = new YouTubePlayer(web, this);
    }

    private void closePlayer() {
        player.close();
        player = null;
        picture.removeView(web);
        web.destroy();
    }

    private void load() {
        Track t = asked;
        asked = null;
        closePictureInPicture();
        track = t;
        failed = looking = false;
        position = askedAt;
        duration = t.durationMs;
        title.setText(t.title);
        status("Loading…");
        player.load(t.youtubeVideoId, position, true);
    }

    private void close() {
        player.pause();
        finish();
    }

    /** The video player's small window would lie over YouTube's player. Its spot is kept; a TV it casts to plays on. */
    private void closePictureInPicture() {
        if (PlayerActivity.playingId < 0 || CastEntry.active()) return;
        for (ActivityManager.AppTask t : getSystemService(ActivityManager.class).getAppTasks()) {
            ComponentName base = t.getTaskInfo().baseActivity;
            if (base != null && PlayerActivity.class.getName().equals(base.getClassName())) t.finishAndRemoveTask();
        }
    }

    // ---------- the player's reports ----------

    @Override
    public void onState(YouTubePlayer.State state) {
        if (track == null || looking) return;
        switch (state) {
            case PLAYING:
                status("");
                playing(true);
                MusicService.video(track, true, position, duration);
                break;
            case PAUSED:
                playing(false);
                MusicService.video(track, false, position, duration);
                break;
            case ENDED:
                playing(false);
                MusicService.videoEnded(track);
                break;
            case LOADING:
            case BUFFERING:
                break;
            default:
                throw new AssertionError(state);
        }
    }

    @Override
    public void onPosition(long positionMs, long durationMs) {
        if (track == null || looking) return;
        position = positionMs;
        duration = durationMs;
        write();
        MusicService.video(track, playing, positionMs, durationMs);
    }

    @Override
    public void onError(boolean openInYouTube, String message) {
        // Maybe the WebView's process is gone, and then it can't be used any more. The next video gets a new one.
        if (!openInYouTube) App.I.main.post(() -> {
            if (player == null) return;
            closePlayer();
            openPlayer();
        });
        if (track == null || looking) return;
        failed = true;
        playing(false);
        status(message);
        MusicService.videoFailed(track);
    }

    private void playing(boolean on) {
        playing = on;
        playButton.setImageResource(on ? R.drawable.ic_pause : R.drawable.ic_play);
        if (on) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    /** What goes in place of the artist and the time, or nothing. A message can take more lines, as nothing plays then. */
    private void status(String s) {
        status = s;
        line.setMaxLines(s.isEmpty() ? 1 : 3);
        write();
    }

    private void write() {
        if (!status.isEmpty()) {
            line.setText(status);
            return;
        }
        String time = duration > 0 ? time(position) + " / " + time(duration) : time(position);
        line.setText(track == null || track.artist.isEmpty() ? time : track.artist + "  ·  " + time);
    }

    private static String time(long ms) {
        long s = Math.max(0, ms / 1000);
        return s >= 3600 ? String.format(Locale.ROOT, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60)
                : String.format(Locale.ROOT, "%d:%02d", s / 60, s % 60);
    }

    // ---------- keys ----------

    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        String k = MainActivity.map(e.getKeyCode());
        if (k == null || player == null) return super.dispatchKeyEvent(e);
        if (e.getAction() == KeyEvent.ACTION_DOWN) key(k, e.getRepeatCount() > 0);
        return true;
    }

    private void key(String k, boolean repeat) {
        if (reading && !PLAYER_KEYS.contains(k)) {
            Lyrics.key(k, repeat);
            return;
        }
        boolean right = "right".equals(k);
        if (right || "left".equals(k)) {
            if (at >= 0) move(Math.max(0, right ? at + 1 : at - 1));
            else seekBy(right ? STEP_MS : -STEP_MS, repeat);
            return;
        }
        if (repeat) return;
        switch (k) {
            case "ok":
                if (at < 0) command("toggle");
                else buttons.get(at).performClick();
                break;
            case "playpause": case "start": command("toggle"); break;
            case "down":
                if (at < 0) move(buttons.indexOf(playButton));
                else if (Lyrics.shown) read(true);
                else Lyrics.show(true);
                break;
            case "up": move(-1); break;
            case "l1": case "prev": command("prev"); break;
            case "r1": case "next": command("next"); break;
            case "x": openIn(YouTube.YOUTUBE_APP); break;
            case "options": openIn(YouTube.YOUTUBE_MUSIC_APP); break;
            case "back":
                if (at < 0) close();
                else move(-1);
                break;
            default: break;
        }
    }

    private void seekBy(long ms, boolean repeat) {
        long now = SystemClock.uptimeMillis();
        if (repeat && now - soughtAt < SEEK_PAUSE_MS) return;
        soughtAt = now;
        MusicService.command(this, "seekBy", Long.toString(ms));
    }

    private void command(String cmd) {
        MusicService.command(this, cmd, null);
    }

    /** Puts the D-pad on a button, or back on the video with -1. */
    private void move(int to) {
        at = Math.min(to, buttons.size() - 1);
        for (int i = 0; i < buttons.size(); i++) {
            ((GradientDrawable) buttons.get(i).getTag()).setStroke(i == at ? dp(3) : 0, Color.WHITE);
        }
        hints.setText(reading ? LYRICS_HINTS : at < 0 ? HINTS : ROW_HINTS);
    }

    /** Hands the video to one of YouTube's apps, or to what opens its links when that app isn't here. */
    private void openIn(String app) {
        Track t = track;
        if (t == null) return;
        boolean music = YouTube.YOUTUBE_MUSIC_APP.equals(app);
        Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(music ? YouTube.musicUrl(t) : YouTube.watchUrl(t)))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            startActivity(new Intent(i).setPackage(app));
        } catch (ActivityNotFoundException notInstalled) {
            try {
                startActivity(i);
            } catch (ActivityNotFoundException e) {
                Toast.makeText(this, "Nothing on this device opens YouTube links.", Toast.LENGTH_LONG).show();
            }
        }
    }

    // ---------- the screen ----------

    @Override
    public void onWindowFocusChanged(boolean focus) {
        super.onWindowFocusChanged(focus);
        if (focus) hideSystemUi();
    }

    private void hideSystemUi() {
        WindowInsetsController c = getWindow().getInsetsController();
        if (c == null) return;
        c.hide(WindowInsets.Type.systemBars());
        c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
    }

    private int dp(float v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()));
    }

    private void build() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.BLACK);
        stage = new LinearLayout(this);
        picture = new PlayerActivity.Fit(this);
        stage.addView(picture, new LinearLayout.LayoutParams(0, -1, 1));
        root.addView(stage, new LinearLayout.LayoutParams(-1, 0, 1));

        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout names = new LinearLayout(this);
        names.setOrientation(LinearLayout.VERTICAL);
        title = text(17, 0xFFFFFFFF, true);
        line = text(13, 0xE6FFFFFF, false);
        line.setSingleLine(false);
        names.addView(title);
        names.addView(line);
        row.addView(names, new LinearLayout.LayoutParams(0, -2, 1));
        icon(row, R.drawable.ic_prev, "Previous", v -> command("prev"));
        playButton = icon(row, R.drawable.ic_play, "Play or pause", v -> command("toggle"));
        icon(row, R.drawable.ic_next, "Next", v -> command("next"));
        lyricsButton = icon(row, R.drawable.ic_lyrics, "Lyrics", v -> Lyrics.show(!Lyrics.shown));
        // Only the symbol itself says whether it's on.
        ((GradientDrawable) lyricsButton.getTag()).setColor(Color.TRANSPARENT);
        lyricsButton.setImageAlpha(Lyrics.shown ? 255 : OFF);
        LinearLayout apps = new LinearLayout(this);
        apps.setGravity(Gravity.END);
        word(apps, "YouTube", v -> openIn(YouTube.YOUTUBE_APP));
        word(apps, "YouTube Music", v -> openIn(YouTube.YOUTUBE_MUSIC_APP));
        word(apps, "Close", v -> close());
        row.addView(apps, new LinearLayout.LayoutParams(0, -2, 1));
        row.setPadding(dp(24), dp(8), dp(24), 0);
        root.addView(row);

        hints = text(12, 0xB3FFFFFF, false);
        hints.setGravity(Gravity.CENTER);
        hints.setPadding(0, dp(4), 0, dp(8));
        root.addView(hints, new LinearLayout.LayoutParams(-1, -2));
        noFocus(root);
        setContentView(root);
        move(-1);
    }

    /** All keys go through dispatchKeyEvent. See PlayerActivity.noFocus. */
    private static void noFocus(View v) {
        v.setFocusable(View.NOT_FOCUSABLE);
        if (!(v instanceof ViewGroup)) return;
        ViewGroup g = (ViewGroup) v;
        for (int i = 0; i < g.getChildCount(); i++) noFocus(g.getChildAt(i));
    }

    private TextView text(float sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        if (bold) t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        return t;
    }

    private ImageButton icon(LinearLayout row, int image, String label, View.OnClickListener l) {
        ImageButton b = new ImageButton(this);
        b.setImageResource(image);
        b.setContentDescription(label);
        b.setScaleType(ImageView.ScaleType.FIT_CENTER);
        b.setPadding(dp(11), dp(11), dp(11), dp(11));
        add(row, b, dp(48), l);
        return b;
    }

    private void word(LinearLayout row, String label, View.OnClickListener l) {
        TextView b = text(14, 0xFFFFFFFF, true);
        b.setText(label);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(16), 0, dp(16), 0);
        add(row, b, ViewGroup.LayoutParams.WRAP_CONTENT, l);
    }

    private void add(LinearLayout row, View b, int width, View.OnClickListener l) {
        GradientDrawable face = new GradientDrawable();
        face.setColor(PLAIN);
        face.setCornerRadius(dp(24));
        b.setTag(face);
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(0x66FFFFFF), face, null));
        b.setOnClickListener(l);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(width, dp(48));
        p.setMargins(dp(5), 0, dp(5), 0);
        row.addView(b, p);
        buttons.add(b);
    }
}
