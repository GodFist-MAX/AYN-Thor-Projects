package dev.anideck.app;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
import android.os.SystemClock;

import androidx.media3.common.Format;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.datasource.HttpDataSource;
import androidx.media3.exoplayer.DecoderCounters;
import androidx.media3.exoplayer.DecoderReuseEvaluation;
import androidx.media3.exoplayer.analytics.AnalyticsListener;
import androidx.media3.exoplayer.mediacodec.MediaCodecDecoderException;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * How each episode played, in numbers: the wait for the picture, rebuffering, dropped frames, the decoder and the video
 * format. The {@link VideoPlayer} says when an episode begins and ends; the rest comes from ExoPlayer. It never holds
 * a show, a source or an address. Main thread only.
 */
final class PlayLog implements AnalyticsListener {
    private static final int LIST_MAX = 5;

    private final Context app;
    /** The episode being measured, or null. */
    private JSONObject cur;
    private long begunAt, loadingAt, stalledAt, playingAt;
    private boolean picture, seeking, wanted = true;
    private long played, stalled, longestStall;
    private int stalls, soundGaps;
    /** The frame counts of the decoder in use, and the sums of the ones before it. */
    private DecoderCounters live;
    private int shown, dropped, streak;

    PlayLog(Context c) {
        app = c;
    }

    // ---- from the player ----

    void begin(boolean download) {
        end();
        begunAt = SystemClock.uptimeMillis();
        loadingAt = stalledAt = playingAt = 0;
        picture = seeking = false;
        played = stalled = longestStall = 0;
        stalls = soundGaps = shown = dropped = streak = 0;
        live = null;
        float temp = Report.batteryTemp(app);
        Perf.get().playing = true;
        cur = App.obj("at", System.currentTimeMillis(), "download", download, "net", network(), "temp0", temp, "temp", temp);
    }

    /** The video was found and starts to load; the wait before this is the source's. */
    void loading() {
        if (cur == null || loadingAt > 0) return;
        loadingAt = SystemClock.uptimeMillis();
        App.put(cur, "find", loadingAt - begunAt);
    }

    void end() {
        JSONObject p = snapshot();
        cur = null;
        live = null;
        Perf.get().playing = false;
        if (p != null) Perf.get().played(p);
    }

    /** The phone's own decoder failed, so the episode goes on with Android's. */
    void softened() {
        if (cur != null) App.put(cur, "soft", true);
    }

    /** The episode so far, or null when there's nothing to tell: none is open, or it went to a TV or closed before it loaded. */
    JSONObject snapshot() {
        if (cur == null || loadingAt == 0) return null;
        long now = SystemClock.uptimeMillis();
        long stall = stalledAt > 0 ? now - stalledAt : 0;
        App.put(cur, "played", played + (playingAt > 0 ? now - playingAt : 0));
        App.put(cur, "stalls", stalls);
        App.put(cur, "stalled", stalled + stall);
        App.put(cur, "stallMax", Math.max(longestStall, stall));
        App.put(cur, "gaps", soundGaps);
        if (live != null) live.ensureUpdated();
        App.put(cur, "shown", shown + (live == null ? 0 : live.renderedOutputBufferCount));
        App.put(cur, "dropped", dropped + (live == null ? 0 : live.droppedBufferCount));
        App.put(cur, "streak", Math.max(streak, live == null ? 0 : live.maxConsecutiveDroppedBufferCount));
        App.put(cur, "temp", Math.max(cur.optDouble("temp"), Report.batteryTemp(app)));
        try {
            return new JSONObject(cur.toString());
        } catch (JSONException e) {
            return null;
        }
    }

    private String network() {
        ConnectivityManager cm = app.getSystemService(ConnectivityManager.class);
        NetworkCapabilities n = cm.getNetworkCapabilities(cm.getActiveNetwork());
        if (n == null) return "no internet";
        return n.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ? "Wi-Fi"
                : n.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ? "mobile data" : "another connection";
    }

    /** Adds to a short list of different values, like the sizes a stream switched between. */
    private void add(String key, String value) {
        if (cur == null) return;
        JSONArray a = cur.optJSONArray(key);
        if (a == null) App.put(cur, key, a = new JSONArray());
        for (int i = 0; i < a.length(); i++) if (value.equals(a.optString(i))) return;
        if (a.length() < LIST_MAX) a.put(value);
    }

    // ---- from ExoPlayer ----

    @Override public void onRenderedFirstFrame(EventTime t, Object output, long at) {
        if (cur == null || picture) return;
        picture = true;
        long now = SystemClock.uptimeMillis();
        App.put(cur, "load", now - Math.max(loadingAt, begunAt));
        App.put(cur, "picture", now - begunAt);
    }

    /** Rebuffering is a wait after the picture came, while playing, that no seek asked for. */
    @Override public void onPlaybackStateChanged(EventTime t, int state) {
        if (state == Player.STATE_BUFFERING) {
            if (cur != null && picture && !seeking && wanted && stalledAt == 0) {
                stalledAt = SystemClock.uptimeMillis();
                stalls++;
            }
            return;
        }
        seeking = false;
        stallOver();
    }

    @Override public void onPlayWhenReadyChanged(EventTime t, boolean play, int reason) {
        wanted = play;
        if (!play) stallOver();
    }

    @Override public void onSeekStarted(EventTime t) {
        seeking = true;
        stallOver();
    }

    private void stallOver() {
        if (stalledAt == 0) return;
        long ms = SystemClock.uptimeMillis() - stalledAt;
        stalledAt = 0;
        stalled += ms;
        longestStall = Math.max(longestStall, ms);
    }

    @Override public void onIsPlayingChanged(EventTime t, boolean playing) {
        long now = SystemClock.uptimeMillis();
        if (playingAt > 0) played += now - playingAt;
        playingAt = playing ? now : 0;
    }

    @Override public void onVideoEnabled(EventTime t, DecoderCounters c) {
        live = c;
    }

    /** Also arrives after the next episode began, from the decoder of the one before, which is counted already. */
    @Override public void onVideoDisabled(EventTime t, DecoderCounters c) {
        if (c != live) return;
        c.ensureUpdated();
        shown += c.renderedOutputBufferCount;
        dropped += c.droppedBufferCount;
        streak = Math.max(streak, c.maxConsecutiveDroppedBufferCount);
        live = null;
    }

    @Override public void onVideoDecoderInitialized(EventTime t, String name, long at, long took) {
        add("decoders", name);
    }

    @Override public void onVideoInputFormatChanged(EventTime t, Format f, DecoderReuseEvaluation reuse) {
        StringBuilder b = new StringBuilder();
        if (f.width > 0 && f.height > 0) b.append(f.width).append("×").append(f.height).append(' ');
        b.append(codec(f.sampleMimeType));
        if (f.codecs != null) b.append(" (").append(f.codecs).append(')');
        if (f.frameRate > 0) b.append(' ').append(Math.round(f.frameRate * 100) / 100f).append(" fps");
        add("formats", b.toString());
    }

    private static String codec(String mime) {
        if (mime == null) return "video";
        switch (mime) {
            case MimeTypes.VIDEO_H264: return "H.264";
            case MimeTypes.VIDEO_H265: return "HEVC";
            case MimeTypes.VIDEO_VP9: return "VP9";
            case MimeTypes.VIDEO_AV1: return "AV1";
            default: return mime;
        }
    }

    @Override public void onAudioUnderrun(EventTime t, int size, long sizeMs, long sinceMs) {
        soundGaps++;
    }

    /** The kind of error, never its message, which can hold an address. */
    @Override public void onPlayerError(EventTime t, PlaybackException e) {
        StringBuilder b = new StringBuilder(e.getErrorCodeName());
        int depth = 0;
        for (Throwable c = e.getCause(); c != null && depth < 5; c = c.getCause(), depth++) {
            if (c instanceof HttpDataSource.InvalidResponseCodeException) {
                b.append(", HTTP ").append(((HttpDataSource.InvalidResponseCodeException) c).responseCode);
            } else if (c instanceof MediaCodecDecoderException) {
                MediaCodecDecoderException d = (MediaCodecDecoderException) c;
                b.append(", ").append(d.codecInfo == null ? "decoder" : d.codecInfo.name);
                if (d.errorCode != 0) b.append(" code ").append(d.errorCode);
            } else if (depth == 0) {
                b.append(", ").append(c.getClass().getSimpleName());
            }
        }
        add("errors", b.toString());
    }
}
