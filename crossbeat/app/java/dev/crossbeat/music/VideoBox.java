package dev.crossbeat.music;

import android.content.Context;
import android.util.Log;
import android.webkit.WebView;
import android.widget.FrameLayout;

import dev.crossbeat.core.YouTubePlayer;

/** YouTube's own player, in the place Now Playing keeps free for it. Nothing is ever drawn over it. */
final class VideoBox extends FrameLayout implements Playback.Video, YouTubePlayer.Listener {
    private final Playback playback = App.get.playback;
    private final Runnable shown;
    private WebView web;
    private YouTubePlayer player;
    /** Counts what was asked of the player, so late news about an earlier video is told apart. */
    private int turn;

    /** @param shown runs before a video loads, so the box is in view by then */
    VideoBox(Context ctx, Runnable shown) {
        super(ctx);
        this.shown = shown;
        setVisibility(GONE);
    }

    @Override
    public void load(String videoId, long at, boolean play) {
        turn++;
        shown.run();
        try {
            if (web == null) {
                web = new WebView(getContext());
                addView(web, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
                player = new YouTubePlayer(web, this);
            }
        } catch (RuntimeException e) {
            Log.w(App.TAG, "no WebView: " + e.getClass().getSimpleName());
            onError(true, "This device can't show web pages");
            return;
        }
        setVisibility(VISIBLE);
        player.load(videoId, at, play);
    }

    @Override
    public void play() {
        if (player != null) player.play();
    }

    @Override
    public void pause() {
        if (player != null) player.pause();
    }

    @Override
    public void seek(long ms) {
        if (player != null) player.seekTo(ms);
    }

    /** Also after its process died: the next video gets a new WebView. */
    @Override
    public void close() {
        turn++;
        setVisibility(GONE);
        if (web == null) return;
        player.hidden();
        player.close();
        removeView(web);
        web.destroy();
        web = null;
        player = null;
    }

    @Override
    public void onState(YouTubePlayer.State s) {
        if (player == null) return;
        if (s == YouTubePlayer.State.ENDED) playback.videoEnded();
        else playback.videoState(s == YouTubePlayer.State.PLAYING, s == YouTubePlayer.State.LOADING || s == YouTubePlayer.State.BUFFERING);
    }

    @Override
    public void onPosition(long positionMs, long durationMs) {
        if (player != null) playback.videoPosition(positionMs, durationMs);
    }

    @Override
    public void onError(boolean openInYouTube, String message) {
        int mine = turn;
        // Not right here: the player may still be in the middle of its own work, and this closes it.
        App.get.main.post(() -> {
            if (mine == turn) playback.videoFailed(openInYouTube, message);
        });
    }
}
