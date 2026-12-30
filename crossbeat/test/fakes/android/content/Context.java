package android.content;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** An app's context with the services that a test gives it. */
public abstract class Context {
    public File files;
    public ContentResolver resolver;
    public final Map<Class<?>, Object> services = new HashMap<>();
    /** The permissions that the user hasn't given. */
    public final Set<String> denied = new HashSet<>();
    /** What listens for {@link #broadcast}. */
    public final List<BroadcastReceiver> receivers = new ArrayList<>();
    /** How often it asked for a foreground service. */
    public int foregroundServices;
    /** What startForegroundService throws, or null. */
    public RuntimeException foregroundFails;

    private final Map<String, SharedPreferences> settings = new HashMap<>();

    public SharedPreferences getSharedPreferences(String name, int mode) {
        return settings.computeIfAbsent(name, n -> new SharedPreferences.InMemory());
    }

    public File getFilesDir() {
        return files;
    }

    public ContentResolver getContentResolver() {
        return resolver;
    }

    public final <T> T getSystemService(Class<T> service) {
        return service.cast(services.get(service));
    }

    public int checkSelfPermission(String permission) {
        return denied.contains(permission) ? -1 : 0;
    }

    public Intent registerReceiver(BroadcastReceiver r, IntentFilter filter) {
        receivers.add(r);
        return null;
    }

    public void unregisterReceiver(BroadcastReceiver r) {
        if (!receivers.remove(r)) throw new IllegalArgumentException("Receiver not registered");
    }

    public void broadcast(String action) {
        for (BroadcastReceiver r : new ArrayList<>(receivers)) r.onReceive(this, new Intent(action));
    }

    public ComponentName startForegroundService(Intent service) {
        if (foregroundFails != null) throw foregroundFails;
        foregroundServices++;
        return null;
    }
}
