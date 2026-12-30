package dev.crossbeat.core;

import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.webkit.JavascriptInterface;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import java.util.Locale;

/**
 * YouTube's official embedded player in a WebView of the app's.
 *
 * <p>YouTube's terms decide how it may be used, so the app has to keep to these:
 * <ul>
 * <li>The WebView is on screen, at least 200 x 200 dp and better 480 x 270, with nothing drawn over it. When it
 *     leaves the screen, call {@link #hidden()}: a video never plays unseen, during a game, or as sound alone.
 * <li>Start with autoplay only when the player is already visible, and never two players at once.
 * <li>Touches on it belong to YouTube. Buttons on the other screen may call {@link #play()} and the others.
 * <li>A video that doesn't play here goes to {@link YouTube#watchUrl}.
 * </ul>
 *
 * <p>Every method and the listener belong to the main thread.
 *
 * <p>When the WebView's process dies, this reports an error and does nothing more: close it, destroy the WebView,
 * and make new ones. An app's WebViews usually share that process, so each of the others needs its own
 * {@code onRenderProcessGone} that returns true, or Android still closes the app.
 */
public final class YouTubePlayer {
    public enum State { LOADING, PLAYING, PAUSED, BUFFERING, ENDED }

    public interface Listener {
        void onState(State state);

        /** About once a second while it plays. */
        void onPosition(long positionMs, long durationMs);

        /**
         * The video can't play here.
         *
         * @param openInYouTube true when it should play in the YouTube app instead, such as when its owner doesn't
         *                      allow it elsewhere. False when it's gone or there's no connection.
         */
        void onError(boolean openInYouTube, String message);
    }

    private static final String BRIDGE = "MusicCoreHost";
    private static final long READY_MS = 20_000;
    /** Not one of YouTube's codes, which are 2, 5, 100, 101, 150, and 153. */
    private static final int NO_CONNECTION = -1;

    private final WebView web;
    private final Listener listener;
    private final String origin;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable late = () -> error(NO_CONNECTION);

    /** Counts the videos, so that late news about the one before is told apart. */
    private int current;
    private boolean ready, wantsPlay, failed, closed;
    private State state;

    /** Takes over the WebView: its settings, its page, and its clients. */
    public YouTubePlayer(WebView web, Listener listener) {
        this.web = web;
        this.listener = listener;
        // YouTube wants to know which app a player is in. This is the address it asks apps to give.
        this.origin = "https://" + web.getContext().getPackageName().toLowerCase(Locale.ROOT);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        // Else the buttons on the other screen couldn't start a video.
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        s.setSupportMultipleWindows(false);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setGeolocationEnabled(false);
        web.setWebChromeClient(new WebChromeClient());
        web.setWebViewClient(new Client());
        // YouTube's own frame can call this as well, so it only ever carries news about the player.
        web.addJavascriptInterface(new Bridge(), BRIDGE);
    }

    /** Shows a video, and starts it when autoplay is on. */
    public void load(String videoId, boolean autoplay) {
        load(videoId, 0, autoplay);
    }

    /**
     * Shows a video from a position in it, and starts it when autoplay is on. It counts in whole seconds.
     *
     * @param startMs where it was, or 0 for its start
     */
    public void load(String videoId, long startMs, boolean autoplay) {
        if (closed) {
            listener.onError(false, "The player was closed. Open it again.");
            return;
        }
        main.removeCallbacks(late);
        current++;
        wantsPlay = autoplay;
        failed = false;
        state = null;
        if (!Track.isVideoId(videoId)) {
            error(2);
            return;
        }
        show(State.LOADING);
        web.onResume();
        long seconds = Math.max(0, startMs) / 1000;
        if (ready) {
            js("load(" + current + ",'" + videoId + "'," + seconds + "," + (autoplay && visible()) + ")");
            return;
        }
        main.postDelayed(late, READY_MS);
        web.loadDataWithBaseURL(origin, page(origin, current, videoId, seconds), "text/html", "utf-8", null);
    }

    public void play() {
        if (closed) return;
        wantsPlay = true;
        // Never unseen: the terms rule that out.
        if (!ready || !visible()) return;
        web.onResume();
        js("player.playVideo()");
    }

    public void pause() {
        wantsPlay = false;
        if (ready) js("player.pauseVideo()");
    }

    public void seekTo(long positionMs) {
        if (ready) js("player.seekTo(" + Math.max(0, positionMs) / 1000.0 + ",true)");
    }

    /** The player is no longer on screen: pauses it. Call it from onStop, and when another screen covers it. */
    public void hidden() {
        if (closed) return;
        pause();
        web.onPause();
    }

    /** Stops the video and empties the page. The app removes and destroys the WebView. */
    public void close() {
        if (closed) return;
        end();
        web.removeJavascriptInterface(BRIDGE);
        web.loadUrl("about:blank");
    }

    private void end() {
        closed = true;
        ready = false;
        main.removeCallbacks(late);
    }

    private void js(String code) {
        web.evaluateJavascript(code, null);
    }

    private boolean visible() {
        return web.isShown() && web.getWindowVisibility() == View.VISIBLE;
    }

    private void show(State s) {
        if (s == state) return;
        state = s;
        listener.onState(s);
    }

    private void error(int code) {
        main.removeCallbacks(late);
        wantsPlay = false;
        failed = true;
        switch (code) {
            case NO_CONNECTION:
                // The next video starts with a new page.
                ready = false;
                listener.onError(false, "YouTube can't be reached. Check the internet connection.");
                break;
            case 2: case 100:
                listener.onError(false, "This video is gone, or it's private.");
                break;
            case 101: case 150:
                listener.onError(true, "Its owner only lets this video play on YouTube.");
                break;
            default:
                listener.onError(true, "This video can't play here. Open it on YouTube.");
        }
    }

    /** What the page reports, on the main thread. */
    private void event(int video, String type, double a, double b) {
        if (closed || video != current || type == null) return;
        switch (type) {
            case "ready":
                main.removeCallbacks(late);
                ready = true;
                if (wantsPlay && visible()) js("player.playVideo()");
                else if (!failed) show(State.PAUSED);
                break;
            case "state":
                if (a == 0) show(State.ENDED);
                else if (a == 1) show(State.PLAYING);
                else if (a == 3) show(State.BUFFERING);
                // -1 comes when a video starts to load, and again when it's paused before its first picture.
                else if (a == 2 || a == 5 || a == -1 && (state != State.LOADING || !wantsPlay)) show(State.PAUSED);
                break;
            case "time":
                // In case the app forgot to say so.
                if (!visible()) hidden();
                if (a >= 0 && b >= 0 && b < 1e7) listener.onPosition((long) (a * 1000), (long) (b * 1000));
                break;
            case "error":
                error((int) a);
                break;
            default:
        }
    }

    private final class Bridge {
        @JavascriptInterface
        public void event(int video, String type, double a, double b) {
            main.post(() -> YouTubePlayer.this.event(video, type, a, b));
        }
    }

    private final class Client extends WebViewClient {
        /** The page itself never goes anywhere. A link that was tapped, such as the video's title, opens outside. */
        @Override
        public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
            if (!request.isForMainFrame()) return false;
            Uri uri = request.getUrl();
            if (request.hasGesture() && "https".equals(uri.getScheme())) {
                try {
                    view.getContext().startActivity(new Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                } catch (ActivityNotFoundException e) {
                    // No browser either, so the tap does nothing.
                }
            }
            return true;
        }

        /** Android closes the whole app when nobody takes care of this. */
        @Override
        public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
            if (!closed) {
                // Nothing may touch the WebView from here on, except to destroy it.
                end();
                listener.onError(false, "The player stopped unexpectedly. Open it again.");
            }
            return true;
        }
    }

    /**
     * The page around YouTube's player, as its IFrame API wants it.
     *
     * @param origin https and the app's package name
     */
    static String page(String origin, int video, String videoId, long seconds) {
        return "<!DOCTYPE html><html><head><meta charset=\"utf-8\">"
                + "<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">"
                + "<meta name=\"referrer\" content=\"strict-origin-when-cross-origin\">"
                + "<style>html,body{margin:0;height:100%;background:#000;overflow:hidden}iframe,#player{display:block;width:100%;height:100%;border:0}</style>"
                + "</head><body><div id=\"player\"></div><script>\n"
                + "var player, video = " + video + ", timer;\n"
                + "function send(type, a, b) { " + BRIDGE + ".event(video, type, Number(a) || 0, Number(b) || 0); }\n"
                + "function time() { send('time', player.getCurrentTime(), player.getDuration()); }\n"
                + "function load(number, id, seconds, play) {\n"
                + "  clearInterval(timer);\n"
                + "  video = number;\n"
                + "  var what = {videoId: id, startSeconds: seconds};\n"
                + "  if (play) player.loadVideoById(what); else player.cueVideoById(what);\n"
                + "}\n"
                + "function onYouTubeIframeAPIReady() {\n"
                + "  player = new YT.Player('player', {\n"
                + "    width: '100%', height: '100%', videoId: '" + videoId + "',\n"
                + "    playerVars: {playsinline: 1, start: " + seconds + ", fs: 0, rel: 0, enablejsapi: 1, origin: '" + origin + "', widget_referrer: '" + origin + "'},\n"
                + "    events: {\n"
                + "      onReady: function () { send('ready'); },\n"
                + "      onStateChange: function (e) {\n"
                + "        clearInterval(timer);\n"
                + "        if (e.data === 1) timer = setInterval(time, 1000);\n"
                + "        if (e.data === 1 || e.data === 2) time();\n"
                + "        send('state', e.data);\n"
                + "      },\n"
                + "      onError: function (e) { send('error', e.data); },\n"
                + "      onAutoplayBlocked: function () { send('state', 2); }\n"
                + "    }\n"
                + "  });\n"
                + "}\n"
                + "</script><script src=\"https://www.youtube.com/iframe_api\" onerror=\"send('error', " + NO_CONNECTION + ")\"></script></body></html>";
    }
}
