package dev.crossbeat.core;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.List;

/** What {@link LyricsTranslator#translate} adds to one line of lyrics. */
public final class LineExtra {
    /** Or null when the line is already in the target language, says nothing else there, or its model is missing. */
    public final String translation;
    /** The line's sound in Latin letters, or null where that adds nothing or isn't possible. */
    public final String romanization;

    LineExtra(String translation, String romanization) {
        this.translation = translation;
        this.romanization = romanization;
    }

    public JSONObject toJson() {
        return Json.put(Json.put(new JSONObject(), "translation", translation), "romanization", romanization);
    }

    /** As many as there are lines, in their order. */
    public static JSONArray toJson(List<LineExtra> extras) {
        JSONArray a = new JSONArray();
        for (LineExtra e : extras) a.put(e.toJson());
        return a;
    }
}
