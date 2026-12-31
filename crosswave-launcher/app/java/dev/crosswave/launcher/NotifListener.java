package dev.crosswave.launcher;

import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.Icon;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.Bundle;
import android.os.SystemClock;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Other apps' notifications for the quick menu, Friends and bottom-screen banners (each app can be
 * switched off in Settings › Notification Settings, or from Friends › Notification Controls), their
 * media sessions ("now playing", for the stick lights and so the theme music steps aside), and
 * LibreTorrent's finished downloads (Organizer).
 */
public class NotifListener extends NotificationListenerService {
    static volatile NotifListener I;
    /** Active notifications by key, oldest first. */
    private static final LinkedHashMap<String, JSONObject> active = new LinkedHashMap<>();
    /** Recent messages from social apps, kept after they're dismissed, for Friends. */
    private static final LinkedHashMap<String, JSONObject> social = new LinkedHashMap<>();
    static final Set<String> SOCIAL = new HashSet<>(Arrays.asList(
            "com.twitter.android", "com.discord", "com.valvesoftware.android.steam.community",
            "com.valvesoftware.steamlink", "com.google.android.youtube", "com.google.android.apps.youtube.music",
            "com.google.android.videos", "com.tiktok.lite.go", "com.zhiliaoapp.musically", "com.reddit.frontpage",
            "org.telegram.messenger", "com.whatsapp", "com.instagram.android", "com.facebook.orca",
            "com.facebook.katana", "com.snapchat.android", "com.bsky.app", "tv.twitch.android.app",
            "com.google.android.apps.messaging", "com.google.android.gm", "com.threads.android"));

    private final List<MediaController> watched = new ArrayList<>();
    private final Set<String> othersPlaying = new HashSet<>();
    private final MediaSessionManager.OnActiveSessionsChangedListener sessionsChanged = this::watch;
    private final MediaController.Callback sessionCallback = new MediaController.Callback() {
        @Override public void onPlaybackStateChanged(PlaybackState state) { mediaChanged(); }
        @Override public void onMetadataChanged(MediaMetadata metadata) { mediaChanged(); }
        @Override public void onSessionDestroyed() { mediaChanged(); }
    };
    private static final Runnable changed = () -> App.I.notifsChanged(null);
    /** What each notification last said, so an update with the same text (or marked alert-once) doesn't pop up again. */
    private final Map<String, String> said = new HashMap<>();

    @Override
    public void onListenerConnected() {
        I = this;
        try {
            StatusBarNotification[] list = getActiveNotifications();
            synchronized (active) {
                active.clear();
            }
            if (list != null) for (StatusBarNotification sbn : list) {
                add(sbn, false);
                // Downloads that finished while Crosswave wasn't listening, as long as LibreTorrent's notice is still up.
                Organizer.notification(sbn);
            }
        } catch (Exception ignored) {
        }
        listChanged();
        try {
            MediaSessionManager m = getSystemService(MediaSessionManager.class);
            ComponentName me = new ComponentName(this, NotifListener.class);
            m.addOnActiveSessionsChangedListener(sessionsChanged, me, App.I.main);
            watch(m.getActiveSessions(me));
        } catch (Exception e) {
            Log.w(App.TAG, "can't watch media sessions: " + e);
        }
    }

    @Override
    public void onListenerDisconnected() {
        I = null;
        try {
            getSystemService(MediaSessionManager.class).removeOnActiveSessionsChangedListener(sessionsChanged);
        } catch (Exception ignored) {
        }
        watch(null);
    }

    /** Follows every active media session, for the joystick lights, the theme music and music playing alongside a game. */
    private void watch(List<MediaController> list) {
        for (MediaController mc : watched) mc.unregisterCallback(sessionCallback);
        watched.clear();
        if (list != null) {
            for (MediaController mc : list) {
                mc.registerCallback(sessionCallback, App.I.main);
                watched.add(mc);
            }
        }
        mediaChanged();
    }

    private void mediaChanged() {
        Set<String> now = new HashSet<>();
        boolean any = false;
        for (MediaController mc : watched) {
            PlaybackState st = mc.getPlaybackState();
            String pkg = mc.getPackageName();
            if (st == null || st.getState() != PlaybackState.STATE_PLAYING || pkg.equals(getPackageName())) continue;
            App.I.mediaHistory.playing(pkg, mc.getMetadata());
            any = true;
            if (!App.I.apps.isGame(pkg)) now.add(pkg);
        }
        boolean started = !othersPlaying.containsAll(now);
        othersPlaying.clear();
        othersPlaying.addAll(now);
        if (started) MusicService.otherMediaStarted();
        App.I.themeMusic.othersPlaying(any);
        App.I.lights.refresh();
    }

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        JSONObject o = add(sbn, true);
        if (o != null && o.optBoolean("fresh") && App.I.store.notifAllowed(o.optString("pkg"))) App.I.notifsChanged(o.toString());
        else if (o != null) listChanged();
        Organizer.notification(sbn);
    }

    /**
     * Whether a posted notification would alert the user (Android's own rules, roughly): its channel isn't silent,
     * Do Not Disturb lets it through, and it's new or says something new without asking to alert only once.
     */
    private boolean alerts(StatusBarNotification sbn, String text) {
        String before = said.put(sbn.getKey(), text);
        if (before != null && (before.equals(text) || (sbn.getNotification().flags & Notification.FLAG_ONLY_ALERT_ONCE) != 0)) return false;
        Ranking r = new Ranking();
        try {
            if (getCurrentRanking().getRanking(sbn.getKey(), r)) {
                return r.getImportance() >= NotificationManager.IMPORTANCE_DEFAULT && r.matchesInterruptionFilter() && !r.isSuspended();
            }
        } catch (Exception ignored) {
        }
        return true;
    }

    @Override
    public void onNotificationRemoved(StatusBarNotification sbn) {
        said.remove(sbn.getKey());
        synchronized (active) {
            if (active.remove(sbn.getKey()) == null) return;
        }
        synchronized (social) {
            JSONObject o = social.get(sbn.getKey());
            if (o != null) Util.put(o, "active", false);
        }
        listChanged();
    }

    /** Several removals come at once (Clear All); tell the pages once. */
    private static void listChanged() {
        App.I.main.removeCallbacks(changed);
        App.I.main.postDelayed(changed, 250);
    }

    private JSONObject add(StatusBarNotification sbn, boolean fresh) {
        String pkg = sbn.getPackageName();
        if (pkg.equals(getPackageName()) || pkg.equals("android")) return null;
        Notification n = sbn.getNotification();
        if ((n.flags & Notification.FLAG_GROUP_SUMMARY) != 0) return null;
        // Ongoing ones (a download running, an app's background service) aren't messages.
        boolean call = Notification.CATEGORY_CALL.equals(n.category);
        if (!call && (sbn.isOngoing() || (n.flags & Notification.FLAG_FOREGROUND_SERVICE) != 0)) return null;
        Bundle ex = n.extras;
        CharSequence title = ex.getCharSequence(Notification.EXTRA_TITLE);
        CharSequence text = ex.getCharSequence(Notification.EXTRA_BIG_TEXT);
        if (text == null) text = ex.getCharSequence(Notification.EXTRA_TEXT);
        if (title == null && text == null) return null;
        JSONArray actions = new JSONArray();
        if (n.actions != null) {
            for (int i = 0; i < n.actions.length && actions.length() < 3; i++) {
                Notification.Action a = n.actions[i];
                // Replies need a text field the notification draws itself; leave those to the app.
                if (a == null || a.title == null || a.getRemoteInputs() != null && a.getRemoteInputs().length > 0) continue;
                actions.put(Util.obj("i", i, "title", a.title.toString()));
            }
        }
        boolean isSocial = SOCIAL.contains(pkg) || Notification.CATEGORY_MESSAGE.equals(n.category)
                || Notification.CATEGORY_SOCIAL.equals(n.category) || Notification.CATEGORY_EMAIL.equals(n.category);
        String t = title == null ? "" : title.toString(), x = text == null ? "" : text.toString();
        boolean alert = false;
        if (fresh) alert = alerts(sbn, t + "\n" + x);
        else said.put(sbn.getKey(), t + "\n" + x);
        JSONObject o = Util.obj("key", sbn.getKey(), "pkg", pkg, "app", App.I.apps.label(pkg),
                "title", t, "text", x,
                "time", sbn.getPostTime(), "clearable", sbn.isClearable(), "social", isSocial,
                "category", n.category == null ? "" : n.category, "actions", actions, "active", true,
                "fresh", alert);
        synchronized (active) {
            active.remove(sbn.getKey());
            active.put(sbn.getKey(), o);
            trim(active, 120);
        }
        if (isSocial) {
            synchronized (social) {
                social.remove(sbn.getKey());
                social.put(sbn.getKey(), Util.copy(o));
                trim(social, 80);
            }
        }
        return o;
    }

    private static void trim(LinkedHashMap<String, JSONObject> m, int max) {
        Iterator<String> it = m.keySet().iterator();
        while (m.size() > max && it.hasNext()) {
            it.next();
            it.remove();
        }
    }

    /** Active notifications the user allows, newest first. */
    static JSONArray list() {
        List<JSONObject> l;
        synchronized (active) {
            l = new ArrayList<>(active.values());
        }
        l.sort((a, b) -> Long.compare(b.optLong("time"), a.optLong("time")));
        JSONArray arr = new JSONArray();
        for (JSONObject o : l) if (App.I.store.notifAllowed(o.optString("pkg"))) arr.put(o);
        return arr;
    }

    /** Recent social messages the user allows (newest first), dismissed ones included. */
    static JSONArray feed() {
        List<JSONObject> l;
        synchronized (social) {
            l = new ArrayList<>(social.values());
        }
        l.sort((a, b) -> Long.compare(b.optLong("time"), a.optLong("time")));
        JSONArray arr = new JSONArray();
        for (JSONObject o : l) if (App.I.store.notifAllowed(o.optString("pkg"))) arr.put(o);
        return arr;
    }

    static int count() {
        return list().length();
    }

    /** Every app that has posted something, for Settings › Notification Settings. */
    static Set<String> posters() {
        Set<String> s = new HashSet<>();
        synchronized (active) {
            for (JSONObject o : active.values()) s.add(o.optString("pkg"));
        }
        synchronized (social) {
            for (JSONObject o : social.values()) s.add(o.optString("pkg"));
        }
        return s;
    }

    static boolean granted(Context c) {
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        return nm != null && nm.isNotificationListenerAccessGranted(new ComponentName(c, NotifListener.class));
    }

    private static StatusBarNotification find(String key) {
        NotifListener l = I;
        if (l == null) return null;
        try {
            StatusBarNotification[] a = l.getActiveNotifications(new String[]{key});
            return a != null && a.length > 0 ? a[0] : null;
        } catch (Exception e) {
            return null;
        }
    }

    /** Opens what the notification points at, on the top screen. A dismissed message only has its app left to open. */
    static String open(String key) {
        if (I == null) return "Notification access is off";
        StatusBarNotification sbn = find(key);
        String pkg;
        if (sbn != null) pkg = sbn.getPackageName();
        else synchronized (social) {
            JSONObject o = social.get(key);
            if (o == null) return "That notification is no longer available";
            pkg = o.optString("pkg");
        }
        PendingIntent pi = sbn == null ? null : sbn.getNotification().contentIntent;
        try {
            App.I.opening(true, App.I.apps.isGame(pkg));
            if (pi != null) {
                pi.send(App.I, 0, null, null, null, null, Screens.top());
            } else if (!App.I.apps.launch(pkg)) {
                App.I.back(true);
                return "Couldn't open that";
            }
            if (sbn != null && (sbn.getNotification().flags & Notification.FLAG_AUTO_CANCEL) != 0) cancel(key);
            return null;
        } catch (Exception e) {
            App.I.back(true);
            return "Couldn't open that";
        }
    }

    static String action(String key, int index) {
        StatusBarNotification sbn = find(key);
        Notification.Action[] a = sbn == null ? null : sbn.getNotification().actions;
        if (a == null || index < 0 || index >= a.length || a[index].actionIntent == null) return "That button is no longer available";
        try {
            a[index].actionIntent.send(App.I, 0, null, null, null, null, Screens.top());
            return null;
        } catch (Exception e) {
            return "Couldn't do that";
        }
    }

    static void cancel(String key) {
        NotifListener l = I;
        if (l != null) {
            try {
                l.cancelNotification(key);
            } catch (Exception ignored) {
            }
        }
    }

    /** Clears every dismissable notification from the apps the user allows. */
    static void cancelAll() {
        NotifListener l = I;
        if (l == null) return;
        List<String> keys = new ArrayList<>();
        synchronized (active) {
            for (Map.Entry<String, JSONObject> e : active.entrySet()) {
                JSONObject o = e.getValue();
                if (o.optBoolean("clearable") && App.I.store.notifAllowed(o.optString("pkg"))) keys.add(e.getKey());
            }
        }
        try {
            l.cancelNotifications(keys.toArray(new String[0]));
        } catch (Exception ignored) {
        }
    }

    /** The notification's own picture (large icon), for the quick menu. */
    static Bitmap icon(String key) {
        StatusBarNotification sbn = find(key);
        if (sbn == null) return null;
        Notification n = sbn.getNotification();
        try {
            Icon ic = n.getLargeIcon();
            Drawable d = ic != null ? ic.loadDrawable(App.I) : null;
            if (d == null) return null;
            return Util.toBitmap(d, 96);
        } catch (Exception e) {
            return null;
        }
    }

    // ---------- media sessions ----------

    static List<MediaController> sessions(Context c) {
        try {
            MediaSessionManager m = c.getSystemService(MediaSessionManager.class);
            List<MediaController> l = m.getActiveSessions(new ComponentName(c, NotifListener.class));
            return l != null ? l : Collections.emptyList();
        } catch (Exception e) {
            return Collections.emptyList();
        }
    }

    private static MediaController current(Context c) {
        MediaController paused = null;
        for (MediaController mc : sessions(c)) {
            if (mc.getPackageName().equals(c.getPackageName())) continue;
            PlaybackState st = mc.getPlaybackState();
            if (mc.getMetadata() == null) continue;
            if (st != null && st.getState() == PlaybackState.STATE_PLAYING) return mc;
            if (paused == null) paused = mc;
        }
        return paused;
    }

    static JSONObject nowPlaying(Context c) {
        return info(c, current(c));
    }

    /** One app's session, playing or not, for a screen that follows that app. */
    static JSONObject nowPlaying(Context c, String pkg) {
        return info(c, session(c, pkg));
    }

    private static JSONObject info(Context c, MediaController mc) {
        if (mc == null || mc.getMetadata() == null) return Util.obj("active", false);
        MediaMetadata md = mc.getMetadata();
        PlaybackState st = mc.getPlaybackState();
        String label = mc.getPackageName();
        try {
            PackageManager pm = c.getPackageManager();
            label = String.valueOf(pm.getApplicationLabel(pm.getApplicationInfo(label, 0)));
        } catch (Exception ignored) {
        }
        String title = md.getString(MediaMetadata.METADATA_KEY_TITLE);
        if (title == null) title = md.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE);
        String artist = md.getString(MediaMetadata.METADATA_KEY_ARTIST);
        if (artist == null) artist = md.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE);
        long duration = md.getLong(MediaMetadata.METADATA_KEY_DURATION);
        long actions = st == null ? 0 : st.getActions();
        String kind = App.I.apps.kind(mc.getPackageName());
        return Util.obj("active", true, "pkg", mc.getPackageName(), "app", label,
                "title", title == null ? "" : title, "artist", artist == null ? "" : artist,
                "playing", st != null && st.getState() == PlaybackState.STATE_PLAYING,
                "position", positionOf(mc.getPackageName(), st, duration), "duration", duration,
                "speed", st == null ? 0 : st.getPlaybackSpeed(),
                "kind", kind, "video", "video".equals(kind),
                "canSeek", (actions & PlaybackState.ACTION_SEEK_TO) != 0,
                "canPrev", (actions & PlaybackState.ACTION_SKIP_TO_PREVIOUS) != 0,
                "canNext", (actions & PlaybackState.ACTION_SKIP_TO_NEXT) != 0,
                "canShow", canShow(c, mc));
    }

    /** PlaybackState holds the position at its last update; while playing it has moved on since, at the playback speed. */
    static long position(PlaybackState st, long duration) {
        if (st == null) return 0;
        long p = st.getPosition();
        if (st.getState() == PlaybackState.STATE_PLAYING && st.getLastPositionUpdateTime() > 0) {
            p += (long) ((SystemClock.elapsedRealtime() - st.getLastPositionUpdateTime()) * st.getPlaybackSpeed());
        }
        if (duration > 0) p = Math.min(p, duration);
        return Math.max(0, p);
    }

    static Bitmap art(Context c) {
        return art(current(c));
    }

    static Bitmap art(Context c, String pkg) {
        return art(session(c, pkg));
    }

    private static Bitmap art(MediaController mc) {
        if (mc == null || mc.getMetadata() == null) return null;
        MediaMetadata md = mc.getMetadata();
        Bitmap b = md.getBitmap(MediaMetadata.METADATA_KEY_ART);
        if (b == null) b = md.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART);
        if (b == null) b = md.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON);
        return b;
    }

    /** An app's session: the playing one if it has several, else one with something loaded. */
    private static MediaController session(Context c, String pkg) {
        MediaController best = null;
        for (MediaController mc : sessions(c)) {
            if (!mc.getPackageName().equals(pkg)) continue;
            PlaybackState st = mc.getPlaybackState();
            if (mc.getMetadata() != null && st != null && st.getState() == PlaybackState.STATE_PLAYING) return mc;
            if (best == null || best.getMetadata() == null && mc.getMetadata() != null) best = mc;
        }
        return best;
    }

    static String control(Context c, String pkg, String cmd) {
        MediaController mc = session(c, pkg);
        if (mc == null) return "Nothing is playing";
        MediaController.TransportControls t = mc.getTransportControls();
        PlaybackState st = mc.getPlaybackState();
        switch (cmd) {
            case "toggle":
                if (st != null && st.getState() == PlaybackState.STATE_PLAYING) t.pause();
                else t.play();
                break;
            case "next": t.skipToNext(); break;
            case "prev": t.skipToPrevious(); break;
            case "pause": t.pause(); break;
            case "play": t.play(); break;
            case "back10":
            case "fwd10":
                MediaMetadata md = mc.getMetadata();
                long duration = md == null ? 0 : md.getLong(MediaMetadata.METADATA_KEY_DURATION);
                long to = Math.max(0, positionOf(mc.getPackageName(), st, duration) + ("fwd10".equals(cmd) ? 10_000 : -10_000));
                if (duration > 0) to = Math.min(duration, to);
                t.seekTo(to);
                seekPkg = mc.getPackageName();
                seekTarget = to;
                seekAt = SystemClock.elapsedRealtime();
                break;
            default: break;
        }
        return null;
    }

    /**
     * The last ±10 s jump. Apps report where it went only once they've loaded it, which can take
     * seconds, and a second tap before then goes on from the jump, not from the old position.
     */
    private static String seekPkg;
    private static long seekTarget, seekAt;

    /** Where an app's playback is: until it reports the last jump, where the jump went. */
    private static long positionOf(String pkg, PlaybackState st, long duration) {
        long reported = position(st, duration);
        long since = SystemClock.elapsedRealtime() - seekAt;
        if (since >= 15000 || !pkg.equals(seekPkg)) return reported;
        long p = seekTarget + (st != null && st.getState() == PlaybackState.STATE_PLAYING ? (long) (since * st.getPlaybackSpeed()) : 0);
        if (duration > 0) p = Math.min(duration, p);
        return Math.abs(reported - p) < 1500 ? reported : p;
    }

    /** Whether the app behind a session can be brought up on another screen: it has a screen of its own to open, and no game's lower screen would hide it. */
    private static boolean canShow(Context c, MediaController mc) {
        BottomActivity b = App.I.bottom;
        if (b != null && b.raised()) return false;
        PendingIntent pi = mc.getSessionActivity();
        return pi != null && pi.isActivity() || c.getPackageManager().getLaunchIntentForPackage(mc.getPackageName()) != null;
    }

    /**
     * Opens the app behind a media session on a screen: the screen its session names (YouTube's is the
     * watch page), else its launcher activity. A running app moves there with its task, so its video
     * carries on where it was.
     */
    static boolean show(Context c, String pkg, int displayId) {
        MediaController mc = session(c, pkg);
        PendingIntent pi = mc == null ? null : mc.getSessionActivity();
        if (pi != null && pi.isActivity()) {
            try {
                pi.send(c, 0, null, null, null, null, Screens.on(displayId));
                return true;
            } catch (PendingIntent.CanceledException e) {
                Log.w(App.TAG, "session activity of " + pkg + " is gone: " + e);
            }
        }
        return App.I.apps.launch(pkg, displayId);
    }
}
