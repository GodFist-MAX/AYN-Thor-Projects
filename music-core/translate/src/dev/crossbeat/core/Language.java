package dev.crossbeat.core;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.List;

/** A language that lyrics can be translated into. */
public final class Language {
    /** The BCP 47 code, such as en. */
    public final String code;
    /** The name in English. */
    public final String name;

    Language(String code, String name) {
        this.code = code;
        this.name = name;
    }

    public JSONObject toJson() {
        return Json.put(Json.put(new JSONObject(), "code", code), "name", name);
    }

    public static JSONArray toJson(List<Language> languages) {
        JSONArray a = new JSONArray();
        for (Language l : languages) a.put(l.toJson());
        return a;
    }
}
