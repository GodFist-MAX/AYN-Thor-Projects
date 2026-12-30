package dev.crossbeat.core;

import org.json.JSONObject;

/**
 * Something the user or the app can act on went wrong. {@link #code} is for the app to branch on, the
 * message is one plain English sentence to show. Neither ever holds a key, a token, or file contents.
 */
public final class MusicException extends Exception {
    /** The app's own storage couldn't be read or written. */
    public static final String STORAGE = "storage";
    /** A value the app passed in isn't usable, such as an unknown item or an empty search. */
    public static final String INVALID = "invalid";
    /** The user stopped it. */
    public static final String CANCELLED = "cancelled";
    /** No answer in time. */
    public static final String TIMEOUT = "timeout";
    /** YouTube or lyrics: no connection. */
    public static final String OFFLINE = "offline";
    /** Lyrics or an extension: too many requests for now. The message says when to try again if that's known. */
    public static final String RATE_LIMITED = "rate_limited";
    /** Lyrics: the user switched the online search off. */
    public static final String SWITCHED_OFF = "switched_off";

    /** Import: the file is neither a TikTok JSON file nor a ZIP with one, or it's the TXT format. */
    public static final String NOT_AN_EXPORT = "not_an_export";
    /** Import: the file breaks off or isn't valid. Nothing was stored. */
    public static final String DAMAGED = "damaged";
    /** Import: the file or something in it is larger than an export can sensibly be. Nothing was stored. */
    public static final String TOO_LARGE = "too_large";
    /** Import: a valid file without likes, favorites, or favorite sounds. */
    public static final String NOTHING_FOUND = "nothing_found";
    /** Shared text without a TikTok link in it. */
    public static final String NO_LINK = "no_link";

    /** YouTube: no API key yet. Show the setup steps. */
    public static final String NOT_CONFIGURED = "not_configured";
    /** YouTube: this needs a Google account, and none is signed in (any more). */
    public static final String SIGNED_OUT = "signed_out";
    /** YouTube: today's searches are used up. Cached results still work. */
    public static final String SEARCH_LIMIT = "search_limit";
    /** YouTube: today's quota for everything else is used up. */
    public static final String QUOTA = "quota";
    /** YouTube: Google refused the key or the request. The message says what to check. */
    public static final String REFUSED = "refused";

    /** Extension: not paired, or the user hasn't approved this app in the extension. */
    public static final String NOT_PAIRED = "not_paired";
    /** Extension: signed with another certificate than the one the user approved. */
    public static final String CHANGED = "changed";
    /** Extension: no longer installed, or it no longer offers the service. */
    public static final String NOT_INSTALLED = "not_installed";
    /** Extension: it doesn't offer this method. */
    public static final String UNSUPPORTED = "unsupported";
    /** Extension, YouTube, or lyrics: the reply breaks the contract or its limits. */
    public static final String BAD_RESPONSE = "bad_response";
    /** Extension: earlier calls are still waiting for it. */
    public static final String BUSY = "busy";

    /** One of the constants, or from an extension also invalid_request, not_found, or internal. */
    public final String code;

    public MusicException(String code, String message) {
        super(message);
        this.code = code;
    }

    public MusicException(String code, String message, Throwable cause) {
        super(message, cause);
        this.code = code;
    }

    /** {@code {"error":{"code":…,"message":…}}}, the same shape an extension answers with. */
    public JSONObject toJson() {
        JSONObject error = new JSONObject();
        Json.put(error, "code", code);
        Json.put(error, "message", getMessage());
        return Json.put(new JSONObject(), "error", error);
    }
}
