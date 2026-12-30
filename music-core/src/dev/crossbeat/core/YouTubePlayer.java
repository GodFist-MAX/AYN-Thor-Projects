package dev.crossbeat.core;

import android.webkit.WebView;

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

    private final WebView web;
    private final Listener listener;

    /** Takes over the WebView: its settings, its page, and its clients. */
    public YouTubePlayer(WebView web, Listener listener) {
        this.web = web;
        this.listener = listener;
    }

    /** Shows a video, and starts it when autoplay is on. */
    public void load(String videoId, boolean autoplay) {
        listener.onError(true, "Not built yet.");
    }

    public void play() {
    }

    public void pause() {
    }

    public void seekTo(long positionMs) {
    }

    /** The player is no longer on screen: pauses it. Call it from onStop, and when another screen covers it. */
    public void hidden() {
    }

    /** Stops the video and empties the page. The app removes and destroys the WebView. */
    public void close() {
    }
}
