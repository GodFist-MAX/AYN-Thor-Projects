package dev.crossbeat.core;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.List;
import java.util.Locale;

/** Something that {@link LyricsTranslator} downloads for one language, as it is at the moment. */
public final class LanguageModel {
    public enum State { MISSING, DOWNLOADING, READY }

    /** Unique among the models. A page sends it back to say which one it means. */
    public final String code;
    /** What to show, such as Japanese. */
    public final String name;
    /** What it takes to download. On the device it's about a quarter more. */
    public final long sizeBytes;
    public final State state;
    /** How much of it is there while it's downloading, or -1 when that's unknown. */
    public final long doneBytes;
    /** Why the last download or removal failed, or null. */
    public final MusicException problem;

    LanguageModel(String code, String name, long sizeBytes, State state, long doneBytes, MusicException problem) {
        this.code = code;
        this.name = name;
        this.sizeBytes = sizeBytes;
        this.state = state;
        this.doneBytes = doneBytes;
        this.problem = problem;
    }

    /** The same fields, with the state in lower case and the problem as {@code {"code":…,"message":…}} or null. */
    public JSONObject toJson() {
        JSONObject o = new JSONObject();
        Json.put(o, "code", code);
        Json.put(o, "name", name);
        Json.put(o, "sizeBytes", sizeBytes);
        Json.put(o, "state", state.name().toLowerCase(Locale.ROOT));
        Json.put(o, "doneBytes", doneBytes);
        Json.put(o, "problem", problem == null ? null : problem.toJson().opt("error"));
        return o;
    }

    public static JSONArray toJson(List<LanguageModel> models) {
        JSONArray a = new JSONArray();
        for (LanguageModel m : models) a.put(m.toJson());
        return a;
    }
}
