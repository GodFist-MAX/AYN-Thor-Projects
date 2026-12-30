package dev.crossbeat.core;

import android.content.Context;
import android.content.Intent;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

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
 * <p>Before each call the installed app is checked against the pins. Whatever an extension returns is cut to
 * sane limits, and its addresses are checked. A call that takes too long throws {@link MusicException#TIMEOUT},
 * and an extension's error arrives as a {@link MusicException} with its code.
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

    private final Context context;

    /** Make one for the whole app. */
    public Extensions(Context context) {
        this.context = context.getApplicationContext();
    }

    /** Installed extensions and paired ones that are gone, by name. */
    public List<Extension> list() {
        return new ArrayList<>();
    }

    /**
     * The user approved this extension: pins it, and asks it to pair with this app.
     *
     * @param fingerprint {@link Extension#fingerprint} as the user saw it. Pairing fails with
     *                    {@link MusicException#CHANGED} when the installed app has another one.
     * @return the extension, {@link Extension.State#PAIRED} or {@link Extension.State#WAITING}
     */
    public Extension pair(String packageName, String fingerprint) throws MusicException {
        throw new MusicException(MusicException.NOT_INSTALLED, "Not built yet.");
    }

    /** Asks a waiting extension whether the user has approved this app there by now. Returns its new state. */
    public Extension check(String packageName) throws MusicException {
        throw new MusicException(MusicException.NOT_INSTALLED, "Not built yet.");
    }

    /**
     * Forgets an extension: nothing is asked of it until the user pairs it again. The approval in the extension is
     * separate, and the user can take it back there.
     */
    public void revoke(String packageName) throws MusicException {
        throw new MusicException(MusicException.NOT_INSTALLED, "Not built yet.");
    }

    /** Opens the extension's own screen, or null when it has none. */
    public Intent openIntent(String packageName) {
        return null;
    }

    public Extension.Info info(String packageName) throws MusicException {
        throw new MusicException(MusicException.NOT_PAIRED, "Not built yet.");
    }

    /** One page of the user's playlists, liked or saved tracks, or uploads. */
    public Page library(String packageName, Section section, String pageToken) throws MusicException {
        throw new MusicException(MusicException.NOT_PAIRED, "Not built yet.");
    }

    /** One page of a playlist's tracks. */
    public Page playlist(String packageName, String playlistId, String pageToken) throws MusicException {
        throw new MusicException(MusicException.NOT_PAIRED, "Not built yet.");
    }

    /** What the extension can tell about a video, for {@link TikTokStore#setIdentification}. */
    public Identification identify(String packageName, String videoUrl) throws MusicException {
        throw new MusicException(MusicException.NOT_PAIRED, "Not built yet.");
    }

    /** Tracks that go well with this one. */
    public List<Track> related(String packageName, Track track) throws MusicException {
        throw new MusicException(MusicException.NOT_PAIRED, "Not built yet.");
    }

    public Lyrics lyrics(String packageName, Track track) throws MusicException {
        throw new MusicException(MusicException.NOT_PAIRED, "Not built yet.");
    }
}
