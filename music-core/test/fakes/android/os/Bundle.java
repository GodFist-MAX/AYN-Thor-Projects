package android.os;

import java.util.HashMap;
import java.util.Map;

public final class Bundle {
    private final Map<String, Object> values = new HashMap<>();

    public Bundle() {
    }

    public Bundle(Bundle from) {
        values.putAll(from.values);
    }

    public void putString(String key, String value) {
        values.put(key, value);
    }

    /** As in Android, a value of another type counts as none. */
    public String getString(String key) {
        Object v = values.get(key);
        return v instanceof String ? (String) v : null;
    }

    public void putInt(String key, int value) {
        values.put(key, value);
    }
}
