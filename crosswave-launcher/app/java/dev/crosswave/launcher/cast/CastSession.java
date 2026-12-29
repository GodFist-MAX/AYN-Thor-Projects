package dev.crosswave.launcher.cast;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * One video on a Cast receiver, played by Google's Default Media Receiver (app CC1AD845) with the media messages of
 * the Cast reference: LOAD, PLAY, PAUSE, SEEK, EDIT_TRACKS_INFO, and MEDIA_STATUS back. Connecting and every command
 * run on the session's own thread; the listener hears on the main thread.
 */
public final class CastSession implements CastChannel.Listener {
    public static final String DEFAULT_RECEIVER = "CC1AD845";

    public interface Listener {
        /** The state, position or tracks changed (see state()). */
        void changed(CastSession s);

        /** The session is over. why is null when it was stopped from this app. */
        void ended(CastSession s, String why);
    }

    /** What to play, and how the TV shows it. */
    public static final class Media {
        public String url = "", type = "", title = "", subtitle = "", image = "";
        /** A second content type to try when the TV won't load the first (an MKV as video/webm, then video/mp4). */
        public String altType = "";
        public double startAt;
        /** Its length as known here, shown until the TV reports its own (0 when not known). */
        public double duration;
        public final List<Track> tracks = new ArrayList<>();
        /** The text track to show (its id), or 0 for none. */
        public int activeTrack;
        /** More MediaInformation fields, such as hlsSegmentFormat. */
        public JSONObject extra;
    }

    /** A WebVTT subtitle track. */
    public static final class Track {
        public final int id;
        public final String url, name, language;

        public Track(int id, String url, String name, String language) {
            this.id = id;
            this.url = url;
            this.name = name;
            this.language = language;
        }
    }

    private static final String TAG = "Cast";
    private static final long LAUNCH_MS = 25000, POLL_MS = 5000;

    public final CastDevice device;
    private final Listener listener;
    private final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private CastChannel ch;
    private String transport, appSession;
    private int mediaSession = -1, loadRequest = -1, newestSession = -1, staleUpTo = -1;
    private Media media;
    private volatile String state = "connecting", error = "";
    private volatile double time, length;
    private volatile float rate = 1;
    private volatile long timeAt;
    private volatile int shownTrack;
    private volatile boolean over;
    /** This load has played or paused on the TV, so an error now isn't the TV refusing it. */
    private boolean started;

    private CastSession(CastDevice device, Listener listener) {
        this.device = device;
        this.listener = listener;
    }

    /** Connects to the receiver, starts its player and plays m. */
    public static CastSession start(CastDevice d, Media m, Listener l) {
        CastSession s = new CastSession(d, l);
        s.media = m;
        s.time = m.startAt;
        s.run(s::connect);
        return s;
    }

    // ---- what the app asks for ----

    /** Plays another video in the same session (the next episode). */
    public void load(Media m) {
        run(() -> {
            media = m;
            if (transport != null) sendLoad();
        });
    }

    public void play() {
        command("PLAY", null);
    }

    public void pause() {
        command("PAUSE", null);
    }

    /** Also plays a video that ended again, from t: the receiver closes a finished one, so it's loaded anew. */
    public void seek(double t) {
        double to = Math.max(0, length > 1 ? Math.min(t, length - 1) : t);
        time = to;
        timeAt = SystemClock.elapsedRealtime();
        if ("finished".equals(state) || "idle".equals(state)) {
            run(() -> {
                Media m = media;
                if (m == null || transport == null) return;
                m.startAt = to;
                sendLoad();
            });
            return;
        }
        command("SEEK", obj("currentTime", to));
    }

    /** Shows a subtitle track by its id, or none for 0. */
    public void showTrack(int id) {
        shownTrack = id;
        JSONArray ids = new JSONArray();
        if (id > 0) ids.put(id);
        command("EDIT_TRACKS_INFO", obj("activeTrackIds", ids));
    }

    /** Stops the video and the player on the receiver, then disconnects. */
    public void end() {
        run(() -> {
            if (ch != null && appSession != null) {
                ch.send(CastChannel.RECEIVER, CastChannel.PLATFORM, obj("type", "STOP", "sessionId", appSession, "requestId", ch.nextId()));
            }
            finish(null);
        });
    }

    // ---- what the app reads ----

    /** connecting, loading, buffering, playing, paused, finished, idle or error. */
    public String state() {
        return state;
    }

    public String error() {
        return error;
    }

    public boolean playing() {
        return "playing".equals(state);
    }

    public boolean isOver() {
        return over;
    }

    public Media media() {
        return media;
    }

    public int shownTrack() {
        return shownTrack;
    }

    /** Where the video is, moving on between status messages while it plays. */
    public double position() {
        double t = time;
        if ("playing".equals(state) && timeAt > 0) t += (SystemClock.elapsedRealtime() - timeAt) / 1000.0 * rate;
        return length > 0 ? Math.min(t, length) : t;
    }

    public double duration() {
        Media m = media;
        return length > 0 || m == null ? length : m.duration;
    }

    // ---- the protocol ----

    private void connect() {
        try {
            ch = CastChannel.open(device.host, device.port, this);
        } catch (IOException e) {
            Log.w(TAG, "connect " + device.host + ": " + e);
            finish("Couldn't connect to " + device.name);
            return;
        }
        ch.send(CastChannel.CONNECTION, CastChannel.PLATFORM, hello());
        ch.send(CastChannel.RECEIVER, CastChannel.PLATFORM, obj("type", "LAUNCH", "appId", DEFAULT_RECEIVER, "requestId", ch.nextId()));
        worker.schedule(() -> {
            if (transport == null) finish(device.name + " didn't start its player");
        }, LAUNCH_MS, TimeUnit.MILLISECONDS);
        worker.scheduleWithFixedDelay(() -> {
            if (transport != null && ch != null) ch.send(CastChannel.MEDIA, transport, obj("type", "GET_STATUS", "requestId", ch.nextId()));
        }, POLL_MS, POLL_MS, TimeUnit.MILLISECONDS);
    }

    @Override public void message(String namespace, String source, JSONObject p) {
        run(() -> handle(namespace, source, p));
    }

    @Override public void closed(String why) {
        run(() -> finish(why));
    }

    private void handle(String namespace, String source, JSONObject p) {
        if (over) return;
        String type = p.optString("type");
        switch (namespace) {
            case CastChannel.RECEIVER:
                if ("RECEIVER_STATUS".equals(type)) receiverStatus(p.optJSONObject("status"));
                else if ("LAUNCH_ERROR".equals(type)) finish(device.name + " couldn't start its player");
                break;
            case CastChannel.MEDIA: {
                // An answer to an earlier LOAD (one that was retried or replaced) is old news.
                boolean current = !p.has("requestId") || p.optInt("requestId") == loadRequest;
                if ("MEDIA_STATUS".equals(type)) mediaStatus(p.optJSONArray("status"));
                else if ("LOAD_FAILED".equals(type) && current) loadFailed();
                else if ("LOAD_CANCELLED".equals(type) && current) failed("The TV couldn't play this video");
                else if ("ERROR".equals(type) && !started && current) loadFailed();
                else if ("INVALID_REQUEST".equals(type) || "ERROR".equals(type) || "INVALID_PLAYER_STATE".equals(type)) Log.w(TAG, type + ": " + p);
                break;
            }
            case CastChannel.CONNECTION:
                if ("CLOSE".equals(type) && source.equals(transport)) finish("The player on " + device.name + " closed");
                break;
            default:
        }
    }

    private void receiverStatus(JSONObject st) {
        JSONArray apps = st == null ? null : st.optJSONArray("applications");
        JSONObject mine = null;
        for (int i = 0; apps != null && i < apps.length(); i++) {
            JSONObject a = apps.optJSONObject(i);
            if (a != null && DEFAULT_RECEIVER.equals(a.optString("appId"))) mine = a;
        }
        if (mine == null) {
            // Something else took over the TV, or the player was closed there.
            if (transport != null) finish("Stopped on " + device.name);
            return;
        }
        String t = mine.optString("transportId");
        if (t.isEmpty() || t.equals(transport)) return;
        transport = t;
        appSession = mine.optString("sessionId");
        newestSession = staleUpTo = -1;
        ch.send(CastChannel.CONNECTION, transport, hello());
        sendLoad();
    }

    private static JSONObject hello() {
        return obj("type", "CONNECT", "origin", new JSONObject());
    }

    private void sendLoad() {
        Media m = media;
        if (m == null || ch == null) return;
        state = "loading";
        started = false;
        error = "";
        mediaSession = -1;
        time = m.startAt;
        timeAt = 0;
        length = 0;
        shownTrack = m.activeTrack;
        JSONObject meta = obj("metadataType", 0, "title", m.title, "subtitle", m.subtitle);
        if (!m.image.isEmpty()) put(meta, "images", new JSONArray().put(obj("url", m.image)));
        JSONObject info = obj("contentId", m.url, "contentUrl", m.url, "contentType", m.type, "streamType", "BUFFERED", "metadata", meta);
        if (m.extra != null) for (java.util.Iterator<String> it = m.extra.keys(); it.hasNext(); ) {
            String k = it.next();
            put(info, k, m.extra.opt(k));
        }
        if (!m.tracks.isEmpty()) {
            JSONArray ts = new JSONArray();
            for (Track t : m.tracks) {
                JSONObject o = obj("trackId", t.id, "type", "TEXT", "subtype", "SUBTITLES", "trackContentId", t.url,
                        "trackContentType", "text/vtt", "name", t.name);
                if (t.language != null && !t.language.isEmpty() && !"und".equals(t.language)) put(o, "language", t.language);
                ts.put(o);
            }
            put(info, "tracks", ts);
            put(info, "textTrackStyle", obj("foregroundColor", "#FFFFFFFF", "backgroundColor", "#00000000",
                    "edgeType", "OUTLINE", "edgeColor", "#000000FF", "fontScale", 1.0));
        }
        loadRequest = ch.nextId();
        JSONObject req = obj("type", "LOAD", "requestId", loadRequest, "media", info, "autoplay", true, "currentTime", m.startAt);
        if (m.activeTrack > 0) put(req, "activeTrackIds", new JSONArray().put(m.activeTrack));
        ch.send(CastChannel.MEDIA, transport, req);
        changed();
    }

    private void mediaStatus(JSONArray list) {
        JSONObject s = list == null ? null : list.optJSONObject(0);
        if (s == null) return;
        String player = s.optString("playerState"), idle = s.optString("idleReason");
        // A video replaced by a new LOAD reports INTERRUPTED; the new one follows.
        if ("IDLE".equals(player) && "INTERRUPTED".equals(idle)) return;
        int id = s.optInt("mediaSessionId", -1);
        // The receiver numbers each load; a late report on the attempt that failed and was retried is dropped.
        if (id >= 0 && id <= staleUpTo) return;
        if (id > newestSession) newestSession = id;
        if (id >= 0) mediaSession = id;
        if (s.has("currentTime")) {
            time = s.optDouble("currentTime", time);
            timeAt = SystemClock.elapsedRealtime();
        }
        rate = (float) s.optDouble("playbackRate", rate);
        JSONObject m = s.optJSONObject("media");
        if (m != null && m.optDouble("duration", 0) > 0) length = m.optDouble("duration");
        JSONArray active = s.optJSONArray("activeTrackIds");
        if (active != null) shownTrack = active.length() > 0 ? active.optInt(0) : 0;
        switch (player) {
            case "PLAYING": state = "playing"; started = true; break;
            case "PAUSED": state = "paused"; started = true; break;
            case "BUFFERING": state = "buffering"; break;
            case "LOADING": state = "loading"; break;
            case "IDLE":
                if ("FINISHED".equals(idle)) state = "finished";
                else if ("ERROR".equals(idle)) {
                    if (!started) loadFailed();
                    else failed("The TV couldn't play this video");
                    return;
                } else if (!"loading".equals(state)) state = "idle";
                break;
            default:
        }
        changed();
    }

    /** The TV wouldn't load the video: once more with the other content type, if there is one. */
    private void loadFailed() {
        Media m = media;
        if ("error".equals(state)) return;
        if (m != null && !m.altType.isEmpty() && !m.altType.equals(m.type)) {
            Log.i(TAG, "load failed as " + m.type + ", trying " + m.altType);
            m.type = m.altType;
            m.altType = "";
            staleUpTo = newestSession;
            sendLoad();
            return;
        }
        failed("The TV couldn't play this video");
    }

    private void failed(String why) {
        state = "error";
        error = why;
        changed();
    }

    private void command(String type, JSONObject extra) {
        run(() -> {
            if (ch == null || transport == null || mediaSession < 0) return;
            JSONObject req = obj("type", type, "requestId", ch.nextId(), "mediaSessionId", mediaSession);
            if (extra != null) for (java.util.Iterator<String> it = extra.keys(); it.hasNext(); ) {
                String k = it.next();
                put(req, k, extra.opt(k));
            }
            ch.send(CastChannel.MEDIA, transport, req);
        });
    }

    private void finish(String why) {
        if (over) return;
        time = position();
        timeAt = SystemClock.elapsedRealtime();
        over = true;
        if (why != null) {
            state = "error";
            error = why;
        } else {
            state = "stopped";
        }
        if (ch != null) ch.close(null);
        main.post(() -> listener.ended(this, why));
        worker.shutdown();
    }

    private void changed() {
        main.post(() -> {
            if (!over) listener.changed(this);
        });
    }

    private void run(Runnable r) {
        try {
            worker.execute(r);
        } catch (RejectedExecutionException ignored) {
            // the session is over
        }
    }

    static JSONObject obj(Object... kv) {
        JSONObject o = new JSONObject();
        for (int i = 0; i + 1 < kv.length; i += 2) put(o, (String) kv[i], kv[i + 1]);
        return o;
    }

    private static void put(JSONObject o, String k, Object v) {
        try {
            o.put(k, v);
        } catch (JSONException ignored) {
        }
    }
}
