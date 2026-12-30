package dev.crossbeat.core;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Collections;
import java.util.List;
import java.util.Locale;

/** An installed app that offers a music extension, or one that was paired and is gone. */
public final class Extension {
    public enum State {
        /** Not paired with this app. */
        AVAILABLE,
        /** The user approved it here. It still waits for the user's approval in the extension. */
        WAITING,
        PAIRED,
        /** Its certificate or package isn't the approved one any more. Nothing is asked of it until it's revoked. */
        CHANGED,
        /** Paired, but not installed any more, or no longer an extension. */
        MISSING
    }

    public final String packageName;
    /** The app's name as Android shows it. Any app can choose any name: show the package name with it. */
    public final String label;
    /** The authority of its ContentProvider, or null when it's missing. */
    public final String authority;
    /**
     * The SHA-256 of its signing certificate as {@code AB:CD:…}, or several joined by commas when it's signed with
     * several. Show it before the user approves, and pass it to {@link Extensions#pair}.
     */
    public final String fingerprint;
    public final State state;

    Extension(String packageName, String label, String authority, String fingerprint, State state) {
        this.packageName = packageName;
        this.label = label;
        this.authority = authority;
        this.fingerprint = fingerprint;
        this.state = state;
    }

    /** The same fields, with the state as available, waiting, paired, changed, or missing. */
    public JSONObject toJson() {
        JSONObject o = new JSONObject();
        Json.put(o, "packageName", packageName);
        Json.put(o, "label", label);
        Json.put(o, "authority", authority);
        Json.put(o, "fingerprint", fingerprint);
        Json.put(o, "state", state.name().toLowerCase(Locale.ROOT));
        return o;
    }

    public static JSONArray toJson(List<Extension> extensions) {
        JSONArray a = new JSONArray();
        for (Extension e : extensions) a.put(e.toJson());
        return a;
    }

    /** What an extension says about itself. */
    public static final class Info {
        /** The contract's version, 1. */
        public final int version;
        public final String name;
        /** The methods it offers, such as library or identify. Empty when it doesn't say. */
        public final List<String> capabilities;

        Info(int version, String name, List<String> capabilities) {
            this.version = version;
            this.name = name;
            this.capabilities = Collections.unmodifiableList(capabilities);
        }

        /** Whether it's worth asking. Even then a call may answer {@link MusicException#UNSUPPORTED}. */
        public boolean supports(String method) {
            return capabilities.isEmpty() || capabilities.contains(method);
        }

        public JSONObject toJson() {
            JSONObject o = new JSONObject();
            Json.put(o, "v", version);
            Json.put(o, "name", name);
            Json.put(o, "capabilities", new JSONArray(capabilities));
            return o;
        }
    }
}
