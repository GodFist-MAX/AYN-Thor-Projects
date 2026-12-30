package dev.crossbeat.core;

import android.content.ContentProviderClient;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ProviderInfo;
import android.content.pm.ResolveInfo;
import android.content.pm.ServiceInfo;
import android.os.Bundle;
import android.os.RemoteException;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Pattern;

/**
 * Finds, pairs, and asks music extensions: optional apps that add sources behind one contract. Nothing in the
 * apps depends on one being there. The contract is in EXTENSIONS.md in the core's folder.
 *
 * <p>Pairing takes the user's approval on both sides:
 * <ol>
 * <li>Show {@link #list()}. When the user picks one, show its name, package, and fingerprint, and ask.
 * <li>On yes, call {@link #pair}. It pins the package and its certificate, and asks the extension to pair.
 * <li>While the state is {@link Extension.State#WAITING}, offer {@link #openIntent} so the user can approve this
 *     app there, and call {@link #check} when they come back.
 * </ol>
 *
 * <p>Before and after each call the installed app is checked against the pins. Whatever an extension returns is
 * cut to sane limits. Its addresses are https, or content of its own provider: the app opens them with its own
 * rights, so any other could make it read its private files or the user's. A call that takes too long throws
 * {@link MusicException#TIMEOUT}, and an extension's error arrives as a {@link MusicException} with its code.
 *
 * <p>Every method is safe to call from any thread. Those that throw {@link MusicException} wait for the other app:
 * call them off the main thread.
 *
 * <p>The app's manifest needs this to see extensions:
 * <pre>{@code
 * <queries>
 *     <intent><action android:name="dev.crossbeat.action.MUSIC_PROVIDER" /></intent>
 * </queries>
 * }</pre>
 */
public final class Extensions {
    /** The service action that marks an extension. */
    public static final String ACTION = "dev.crossbeat.action.MUSIC_PROVIDER";
    /** The service's meta-data with the authority of the extension's ContentProvider. */
    public static final String META_AUTHORITY = "dev.crossbeat.MUSIC_PROVIDER_AUTHORITY";
    /** The Bundle key of every request and response. */
    public static final String KEY_JSON = "json";

    /** The contract's method names. */
    public static final String INFO = "info";
    public static final String REQUEST_PAIRING = "requestPairing";
    public static final String LIBRARY = "library";
    public static final String PLAYLIST = "playlist";
    public static final String IDENTIFY = "identify";
    public static final String RELATED = "related";
    public static final String LYRICS = "lyrics";

    /** A part of the user's library in an extension. */
    public enum Section {
        PLAYLISTS, LIKED, SAVED, UPLOADS;

        /** The name in the contract: playlists, liked, saved, or uploads. */
        public String json() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    /** The contract's error codes. Any other counts as internal. */
    private static final List<String> ERRORS = Arrays.asList(MusicException.NOT_PAIRED, MusicException.UNSUPPORTED,
            "invalid_request", "not_found", "rate_limited", "internal");
    private static final Pattern AUTHORITY = Pattern.compile("[A-Za-z0-9._\\-]{1,200}");
    private static final long TIMEOUT_MS = 20_000;
    static final int MAX_CALLS = 8, MAX_REPLY = 500_000, MAX_ITEMS = 500, MAX_TOKEN = 2048;

    /** An extension as the user approved it. */
    private static final class Pin {
        final String packageName, fingerprint, label;
        /** Whether the user approved this app there, too, as far as the extension last said. */
        final boolean approved;

        Pin(String packageName, String fingerprint, String label, boolean approved) {
            this.packageName = packageName;
            this.fingerprint = fingerprint;
            this.label = label;
            this.approved = approved;
        }
    }

    private static final class Reply {
        final JSONObject json;
        final String authority;

        Reply(JSONObject json, String authority) {
            this.json = json;
            this.authority = authority;
        }
    }

    private final Context context;
    private final PackageManager packages;
    private final File file;
    private final long timeoutMs;
    private final ExecutorService threads = Executors.newCachedThreadPool(work -> {
        Thread t = new Thread(work, "music-extension");
        t.setDaemon(true);
        return t;
    });
    /** How many calls each package hasn't answered yet. */
    private final Map<String, Integer> waiting = new HashMap<>();
    private Map<String, Pin> pins;

    /** Make one for the whole app. */
    public Extensions(Context context) {
        this(context, TIMEOUT_MS);
    }

    Extensions(Context context, long timeoutMs) {
        this.context = context.getApplicationContext();
        this.packages = context.getPackageManager();
        // Not in a backup: on another device, the user decides again.
        this.file = new File(context.getNoBackupFilesDir(), "extensions.json");
        this.timeoutMs = timeoutMs;
    }

    /** Installed extensions and paired ones that are gone, by name. */
    public List<Extension> list() {
        Map<String, Pin> gone = pins();
        List<Extension> out = new ArrayList<>();
        for (Extension e : installed(null)) out.add(withState(e, gone.remove(e.packageName)));
        for (Pin p : gone.values()) out.add(new Extension(p.packageName, p.label, null, p.fingerprint, Extension.State.MISSING));
        out.sort(Comparator.comparing((Extension e) -> e.label.toLowerCase(Locale.ROOT)).thenComparing(e -> e.packageName));
        return out;
    }

    /**
     * The user approved this extension: pins it, and asks it to pair with this app.
     *
     * @param fingerprint {@link Extension#fingerprint} as the user saw it. Pairing fails with
     *                    {@link MusicException#CHANGED} when the installed app has another one.
     * @return the extension, {@link Extension.State#PAIRED} or {@link Extension.State#WAITING}
     */
    public Extension pair(String packageName, String fingerprint) throws MusicException {
        Extension e = find(packageName);
        Pin old = pins().get(packageName);
        if (!e.fingerprint.equals(fingerprint) || old != null && !old.fingerprint.equals(e.fingerprint)) throw changed();
        if (old == null) set(packageName, new Pin(packageName, e.fingerprint, e.label, false));
        return check(packageName);
    }

    /** Asks a waiting extension whether the user has approved this app there by now. Returns its new state. */
    public Extension check(String packageName) throws MusicException {
        JSONObject o = ask(packageName, REQUEST_PAIRING, new JSONObject()).json;
        String status = Json.text(o, "status", 20);
        if (!status.equals("approved") && !status.equals("pending")) throw broken();
        setApproved(packageName, status.equals("approved"));
        return withState(find(packageName), pins().get(packageName));
    }

    /**
     * Forgets an extension: nothing is asked of it until the user pairs it again. The approval in the extension is
     * separate, and the user can take it back there.
     */
    public void revoke(String packageName) throws MusicException {
        set(packageName, null);
    }

    /** Opens the extension's own screen, or null when it has none. */
    public Intent openIntent(String packageName) {
        return installed(packageName).isEmpty() ? null : packages.getLaunchIntentForPackage(packageName);
    }

    public Extension.Info info(String packageName) throws MusicException {
        JSONObject o = ask(packageName, INFO, new JSONObject()).json;
        return new Extension.Info((int) Json.number(o, "v", 1, 1000, 1), Json.text(o, "name", 100), Json.texts(o.optJSONArray("capabilities"), 50, 50));
    }

    /** One page of the user's playlists, liked or saved tracks, or uploads. */
    public Page library(String packageName, Section section, String pageToken) throws MusicException {
        return page(packageName, LIBRARY, Json.put(new JSONObject(), "section", section.json()), pageToken);
    }

    /** One page of a playlist's tracks. */
    public Page playlist(String packageName, String playlistId, String pageToken) throws MusicException {
        return page(packageName, PLAYLIST, Json.put(new JSONObject(), "id", playlistId), pageToken);
    }

    private Page page(String packageName, String method, JSONObject request, String pageToken) throws MusicException {
        if (pageToken != null) Json.put(request, "pageToken", pageToken);
        Reply r = ask(packageName, method, request);
        List<Playlist> playlists = new ArrayList<>();
        for (Playlist p : Playlist.listFromJson(r.json.optJSONArray("playlists"), MAX_ITEMS))
            playlists.add(new Playlist(p.id, p.title, p.trackCount, allowed(p.artworkUrl, r.authority)));
        // The token goes back exactly as it came. One that's too long to keep ends the list.
        Object next = r.json.opt("nextPageToken");
        return new Page(playlists, tracks(r), next instanceof String && ((String) next).length() <= MAX_TOKEN ? (String) next : null);
    }

    private static List<Track> tracks(Reply r) {
        List<Track> out = new ArrayList<>();
        for (Track t : Track.listFromJson(r.json.optJSONArray("tracks"), MAX_ITEMS)) {
            Track safe = withAllowed(t, r.authority);
            // Without an address of its own, its ID could be taken for a song in the device's library.
            if (!Track.LOCAL.equals(safe.source) || safe.uri != null) out.add(safe);
        }
        return out;
    }

    /** What the extension can tell about a video, for {@link TikTokStore#setIdentification}. */
    public Identification identify(String packageName, String videoUrl) throws MusicException {
        if (videoUrl == null || !videoUrl.startsWith("https://") || Track.address(videoUrl) == null)
            throw new MusicException(MusicException.INVALID, "This video has no address to look up.");
        return Identification.fromJson(ask(packageName, IDENTIFY, Json.put(new JSONObject(), "videoUrl", videoUrl)).json);
    }

    /** Tracks that go well with this one. */
    public List<Track> related(String packageName, Track track) throws MusicException {
        return tracks(ask(packageName, RELATED, about(packageName, track)));
    }

    public Lyrics lyrics(String packageName, Track track) throws MusicException {
        return Lyrics.fromJson(ask(packageName, LYRICS, about(packageName, track)).json);
    }

    /** A request about a track. The extension can't open other apps' content, so it doesn't learn where that is. */
    private JSONObject about(String packageName, Track track) throws MusicException {
        return Json.put(new JSONObject(), "track", withAllowed(track, find(packageName).authority).toJson());
    }

    private static Track withAllowed(Track t, String authority) {
        return new Track(t.id, t.title, t.artist, t.album, t.durationMs, t.isrc, allowed(t.artworkUrl, authority), t.source,
                allowed(t.uri, authority), t.youtubeVideoId);
    }

    /** The address when it's https or content of the extension's own provider, else null. */
    private static String allowed(String address, String authority) {
        String a = Track.address(address);
        return a == null || !a.startsWith("content:") || a.startsWith("content://" + authority + "/") ? a : null;
    }

    /** Asks a paired extension, and checks before and after that it's still the one the user approved. */
    private Reply ask(String packageName, String method, JSONObject request) throws MusicException {
        Pin pin = pinned(packageName, method);
        String authority = unchanged(pin).authority;
        String text = send(packageName, authority, method, request.toString());
        unchanged(pinned(packageName, method));
        JSONObject json = text.length() > MAX_REPLY ? null : Json.parse(text);
        if (json == null) throw broken();
        if (!json.has("error") || json.isNull("error")) return new Reply(json, authority);
        JSONObject error = json.optJSONObject("error");
        String code = error == null ? "" : Json.text(error, "code", 50), message = error == null ? "" : Json.text(error, "message", 300);
        // Another code could pass for something that this app says about itself.
        if (!ERRORS.contains(code)) code = "internal";
        if (code.equals(MusicException.NOT_PAIRED)) {
            setApproved(packageName, false);
            throw notApproved();
        }
        throw new MusicException(code, message.isEmpty() ? "The extension couldn't do this." : message);
    }

    private Pin pinned(String packageName, String method) throws MusicException {
        Pin pin = pins().get(packageName);
        if (pin == null) throw new MusicException(MusicException.NOT_PAIRED, "This extension isn't paired with this app.");
        if (!pin.approved && !method.equals(REQUEST_PAIRING)) throw notApproved();
        return pin;
    }

    private Extension unchanged(Pin pin) throws MusicException {
        Extension e = find(pin.packageName);
        if (!e.fingerprint.equals(pin.fingerprint)) throw changed();
        return e;
    }

    private String send(String packageName, String authority, String method, String request) throws MusicException {
        synchronized (waiting) {
            int calls = waiting.getOrDefault(packageName, 0);
            if (calls == MAX_CALLS) throw new MusicException(MusicException.BUSY, "The extension is still busy with earlier requests. Try again later.");
            waiting.put(packageName, calls + 1);
        }
        // Nothing can stop a call to another app. When it hangs, only this thread waits for it.
        Future<String> reply = threads.submit(() -> {
            try {
                return call(authority, method, request);
            } finally {
                synchronized (waiting) {
                    waiting.merge(packageName, -1, Integer::sum);
                }
            }
        });
        try {
            return reply.get(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            throw new MusicException(MusicException.TIMEOUT, "The extension took too long to answer. Try again later.");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new MusicException(MusicException.CANCELLED, "The request to the extension was stopped.");
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof MusicException) throw (MusicException) cause;
            if (cause instanceof SecurityException) throw notApproved();
            if (cause instanceof UnsupportedOperationException) throw unsupported();
            throw new MusicException(MusicException.BAD_RESPONSE, "The extension stopped while it was working on this. Try again.", cause);
        }
    }

    private String call(String authority, String method, String request) throws RemoteException, MusicException {
        Bundle extras = new Bundle();
        extras.putString(KEY_JSON, request);
        // The unstable kind: with the other one, Android closes this app when the extension crashes.
        try (ContentProviderClient client = context.getContentResolver().acquireUnstableContentProviderClient(authority)) {
            if (client == null) throw notInstalled();
            Bundle reply = client.call(method, null, extras);
            if (reply == null) throw unsupported();
            String json = reply.getString(KEY_JSON);
            if (json == null) throw broken();
            return json;
        }
    }

    private Extension find(String packageName) throws MusicException {
        List<Extension> found = packageName == null ? new ArrayList<>() : installed(packageName);
        if (found.isEmpty()) throw notInstalled();
        return found.get(0);
    }

    /** @param packageName or null for all */
    private List<Extension> installed(String packageName) {
        Map<String, Extension> out = new LinkedHashMap<>();
        Intent intent = new Intent(ACTION).setPackage(packageName);
        for (ResolveInfo r : packages.queryIntentServices(intent, PackageManager.ResolveInfoFlags.of(PackageManager.GET_META_DATA))) {
            ServiceInfo s = r.serviceInfo;
            if (s == null || !s.exported || s.packageName.equals(context.getPackageName()) || out.containsKey(s.packageName)) continue;
            String authority = s.metaData == null ? null : s.metaData.getString(META_AUTHORITY);
            if (authority == null || !AUTHORITY.matcher(authority).matches()) continue;
            // Anyone can write down someone else's authority.
            ProviderInfo p = packages.resolveContentProvider(authority, PackageManager.ComponentInfoFlags.of(0));
            if (p == null || !p.exported || !p.packageName.equals(s.packageName)) continue;
            try {
                String label = Json.line(String.valueOf(s.applicationInfo.loadLabel(packages)), 100);
                out.put(s.packageName, new Extension(s.packageName, label.isEmpty() ? s.packageName : label, authority,
                        Signers.fingerprint(packages, s.packageName, "SHA-256"), Extension.State.AVAILABLE));
            } catch (PackageManager.NameNotFoundException e) {
                // Removed at this very moment.
            }
        }
        return new ArrayList<>(out.values());
    }

    private static Extension withState(Extension e, Pin pin) {
        Extension.State state = pin == null ? Extension.State.AVAILABLE : !pin.fingerprint.equals(e.fingerprint) ? Extension.State.CHANGED
                : pin.approved ? Extension.State.PAIRED : Extension.State.WAITING;
        return new Extension(e.packageName, e.label, e.authority, e.fingerprint, state);
    }

    /** A copy of what's saved. */
    private synchronized Map<String, Pin> pins() {
        if (pins == null) {
            pins = new LinkedHashMap<>();
            try {
                byte[] data = Disk.read(file, 1 << 20);
                JSONObject o = data == null ? null : Json.parse(new String(data, StandardCharsets.UTF_8));
                JSONArray a = o == null ? null : o.optJSONArray("paired");
                for (int i = 0; a != null && i < a.length(); i++) {
                    JSONObject p = a.optJSONObject(i);
                    String name = p == null ? null : Json.textOrNull(p, "package", 300), print = p == null ? null : Json.textOrNull(p, "sha256", 10_000);
                    if (name != null && print != null) pins.put(name, new Pin(name, print, Json.text(p, "label", 100), Boolean.TRUE.equals(Json.flag(p, "approved"))));
                }
            } catch (IOException e) {
                // Then nothing is paired, and the user can pair again.
            }
        }
        return new LinkedHashMap<>(pins);
    }

    /** @param pin or null to remove it */
    private synchronized void set(String packageName, Pin pin) throws MusicException {
        Map<String, Pin> next = pins();
        if (pin == null) next.remove(packageName);
        else next.put(packageName, pin);
        JSONArray a = new JSONArray();
        for (Pin p : next.values())
            a.put(Json.put(Json.put(Json.put(Json.put(new JSONObject(), "package", p.packageName), "sha256", p.fingerprint), "label", p.label), "approved", p.approved));
        try {
            Disk.write(file, Json.put(new JSONObject(), "paired", a).toString().getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new MusicException(MusicException.STORAGE, "The list of paired extensions couldn't be saved.", e);
        }
        pins = next;
    }

    /** Unless the user revoked it in the meantime. */
    private synchronized void setApproved(String packageName, boolean approved) throws MusicException {
        Pin p = pins().get(packageName);
        if (p != null && p.approved != approved) set(packageName, new Pin(p.packageName, p.fingerprint, p.label, approved));
    }

    private static MusicException notInstalled() {
        return new MusicException(MusicException.NOT_INSTALLED, "This extension isn't installed any more.");
    }

    private static MusicException notApproved() {
        return new MusicException(MusicException.NOT_PAIRED, "This app isn't approved in the extension. Open the extension and allow it there.");
    }

    private static MusicException changed() {
        return new MusicException(MusicException.CHANGED, "This extension isn't signed like the one you approved. Remove it here, and pair it again only if you trust it.");
    }

    private static MusicException unsupported() {
        return new MusicException(MusicException.UNSUPPORTED, "This extension doesn't offer that.");
    }

    private static MusicException broken() {
        return new MusicException(MusicException.BAD_RESPONSE, "The extension's answer couldn't be read.");
    }
}
