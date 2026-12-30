package android.content;

import java.util.HashMap;
import java.util.Map;

/** Settings that last as long as the test. */
public interface SharedPreferences {
    String getString(String key, String fallback);

    boolean getBoolean(String key, boolean fallback);

    Map<String, ?> getAll();

    Editor edit();

    interface Editor {
        Editor putString(String key, String value);

        Editor putBoolean(String key, boolean value);

        Editor remove(String key);

        void apply();
    }

    final class InMemory implements SharedPreferences, Editor {
        private final Map<String, Object> all = new HashMap<>();

        @Override
        public String getString(String key, String fallback) {
            return (String) all.getOrDefault(key, fallback);
        }

        @Override
        public boolean getBoolean(String key, boolean fallback) {
            return (Boolean) all.getOrDefault(key, fallback);
        }

        @Override
        public Map<String, ?> getAll() {
            return all;
        }

        @Override
        public Editor edit() {
            return this;
        }

        @Override
        public Editor putString(String key, String value) {
            all.put(key, value);
            return this;
        }

        @Override
        public Editor putBoolean(String key, boolean value) {
            all.put(key, value);
            return this;
        }

        @Override
        public Editor remove(String key) {
            all.remove(key);
            return this;
        }

        @Override
        public void apply() {}
    }
}
