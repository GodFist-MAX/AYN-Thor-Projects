package org.json;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

public class JSONArray {
    private final List<Object> values = new ArrayList<>();

    public JSONArray() {
    }

    public JSONArray(Collection<?> items) {
        if (items != null) for (Object o : items) values.add(JSONObject.wrap(o));
    }

    public JSONArray(String json) throws JSONException {
        Object v = new JSONTokener(json).nextValue();
        if (!(v instanceof JSONArray)) throw new JSONException("not an array");
        values.addAll(((JSONArray) v).values);
    }

    public int length() {
        return values.size();
    }

    public JSONArray put(Object value) {
        values.add(value);
        return this;
    }

    public JSONArray put(int value) {
        return put((Object) value);
    }

    public JSONArray put(long value) {
        return put((Object) value);
    }

    public JSONArray put(boolean value) {
        return put((Object) value);
    }

    public Object opt(int index) {
        return index < 0 || index >= values.size() ? null : values.get(index);
    }

    public Object get(int index) throws JSONException {
        Object v = opt(index);
        if (v == null) throw new JSONException("no value at " + index);
        return v;
    }

    public JSONObject optJSONObject(int index) {
        Object v = opt(index);
        return v instanceof JSONObject ? (JSONObject) v : null;
    }

    public JSONObject getJSONObject(int index) throws JSONException {
        Object v = get(index);
        if (!(v instanceof JSONObject)) throw new JSONException("no object at " + index);
        return (JSONObject) v;
    }

    public JSONArray optJSONArray(int index) {
        Object v = opt(index);
        return v instanceof JSONArray ? (JSONArray) v : null;
    }

    public int optInt(int index, int fallback) {
        Object v = opt(index);
        return v instanceof Number ? ((Number) v).intValue() : fallback;
    }

    public String getString(int index) throws JSONException {
        return get(index).toString();
    }

    @Override
    public String toString() {
        StringBuilder b = new StringBuilder();
        JSONObject.write(b, this);
        return b.toString();
    }
}
