package android.util;

import java.util.LinkedHashMap;
import java.util.Map;

/** Never throws anything out. */
public class LruCache<K, V> {
    private final Map<K, V> all = new LinkedHashMap<>();

    public LruCache(int max) {}

    protected int sizeOf(K key, V value) {
        return 1;
    }

    public final V get(K key) {
        return all.get(key);
    }

    public final V put(K key, V value) {
        return all.put(key, value);
    }

    public final Map<K, V> snapshot() {
        return new LinkedHashMap<>(all);
    }
}
