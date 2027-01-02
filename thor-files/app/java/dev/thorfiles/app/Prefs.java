package dev.thorfiles.app;

import android.content.Context;
import android.content.SharedPreferences;

import java.io.Closeable;
import java.util.Collections;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * A part's settings and other small values, under its own name. Passwords and tokens belong into {@link Secrets}, and
 * nothing about files from a private source belongs here. From any thread.
 */
public final class Prefs {
    private static final Set<SharedPreferences> USED = ConcurrentHashMap.newKeySet();
    private static Context app;

    private final SharedPreferences store;

    private Prefs(SharedPreferences store) {
        this.store = store;
    }

    static void start(Context c) {
        app = c.getApplicationContext();
    }

    public static Prefs of(String part) {
        SharedPreferences s = app.getSharedPreferences(part, Context.MODE_PRIVATE);
        USED.add(s);
        return new Prefs(s);
    }

    public boolean is(String key, boolean normal) {
        return store.getBoolean(key, normal);
    }

    public long number(String key, long normal) {
        return store.getLong(key, normal);
    }

    public String text(String key, String normal) {
        return store.getString(key, normal);
    }

    public Set<String> texts(String key) {
        return new HashSet<>(store.getStringSet(key, Collections.emptySet()));
    }

    public boolean has(String key) {
        return store.contains(key);
    }

    public Set<String> keys() {
        return new HashSet<>(store.getAll().keySet());
    }

    public Map<String, ?> all() {
        return store.getAll();
    }

    public Prefs put(String key, boolean value) {
        store.edit().putBoolean(key, value).apply();
        return this;
    }

    public Prefs put(String key, long value) {
        store.edit().putLong(key, value).apply();
        return this;
    }

    public Prefs put(String key, String value) {
        store.edit().putString(key, value).apply();
        return this;
    }

    public Prefs put(String key, Set<String> value) {
        store.edit().putStringSet(key, new HashSet<>(value)).apply();
        return this;
    }

    public void remove(String key) {
        store.edit().remove(key).apply();
    }

    public void clear() {
        store.edit().clear().apply();
    }

    /** Waits until everything is on the disk. */
    static void settle() {
        for (SharedPreferences s : USED) s.edit().commit();
    }

    /** Hears on the main thread the key of each value that changes. */
    public Closeable onChange(Consumer<String> heard) {
        SharedPreferences.OnSharedPreferenceChangeListener l = (s, key) -> heard.accept(key);
        store.registerOnSharedPreferenceChangeListener(l);
        // The store itself keeps no hold of a listener, so the returned object has to.
        return () -> store.unregisterOnSharedPreferenceChangeListener(l);
    }
}
