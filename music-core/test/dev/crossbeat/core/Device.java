package dev.crossbeat.core;

import android.app.Activity;
import android.app.DownloadManager;
import android.content.ContentProvider;
import android.content.ContentProviderClient;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ProviderInfo;
import android.content.pm.ResolveInfo;
import android.content.pm.ServiceInfo;
import android.content.pm.Signature;
import android.content.pm.SigningInfo;
import android.content.res.Resources;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.os.RemoteException;

import java.io.File;
import java.io.FileNotFoundException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;

/** A pretend device with apps on it that can see and call each other, as far as the extension contract needs it. */
final class Device {
    private final File dir;
    private final Map<String, App> apps = Collections.synchronizedMap(new LinkedHashMap<>());
    /** The media library: the columns of each song by its address. */
    private final Map<String, Map<String, Object>> songs = new HashMap<>();

    Device(File dir) {
        this.dir = dir;
    }

    /** Adds a song to the media library. It has these tags, or null for the ones that are missing. */
    void song(long id, File file, String title, String artist, String album, long durationMs) {
        Map<String, Object> row = new HashMap<>();
        row.put("_data", file.getPath());
        row.put("title", title);
        row.put("artist", artist);
        row.put("album", album);
        row.put("duration", durationMs);
        songs.put("content://media/external/audio/media/" + id, row);
    }

    /** @param certificates made-up signing certificates. Installing again replaces the app and keeps its data, as an update does. */
    App install(String packageName, String label, String... certificates) {
        App old = apps.get(packageName);
        App app = new App(packageName, label, certificates);
        if (old != null) app.preferences.putAll(old.preferences);
        apps.put(packageName, app);
        return app;
    }

    void remove(String packageName) {
        apps.remove(packageName);
    }

    /** An installed app, which is its own context. */
    final class App extends Activity {
        final String packageName, label;
        final Map<String, Map<String, String>> preferences = Collections.synchronizedMap(new HashMap<>());
        final List<Intent> started = new ArrayList<>();
        String[] certificates;
        /** What the service's meta-data says: empty when it says nothing, null when there is no such service. */
        String declared;
        /** The provider's authority. */
        String authority;
        ContentProvider provider;
        boolean providerExported = true, serviceExported = true, hasScreen = true;
        /** Whether the user lets it read the media library. */
        boolean mayReadSongs = true;
        Object accounts;
        DownloadManager downloads;
        Resources resources = new Resources();
        /** What startActivity throws, or null. */
        RuntimeException startActivityFails;
        /** Runs when the provider has answered, before the caller gets it. */
        Runnable onAnswer;
        /** How often another app called the provider. */
        int calls;

        private App(String packageName, String label, String... certificates) {
            this.packageName = packageName;
            this.label = label;
            this.certificates = certificates;
        }

        /** Gives it the provider and the service that the contract asks for. */
        App extension(String authority, ContentProvider provider) {
            this.declared = authority;
            this.authority = authority;
            this.provider = provider;
            provider.attach(this);
            return this;
        }

        /** Calls another app's provider directly, as any app can. */
        Bundle call(String authority, String method, String json) throws RemoteException {
            Bundle extras = new Bundle();
            if (json != null) extras.putString("json", json);
            try (ContentProviderClient client = getContentResolver().acquireUnstableContentProviderClient(authority)) {
                return client.call(method, null, extras);
            }
        }

        /** Opens a content address, as a media player in this app would. */
        ParcelFileDescriptor open(String address) throws FileNotFoundException {
            Uri uri = Uri.parse(address);
            return owner(uri.getAuthority()).provider.openFrom(packageName, uri);
        }

        @Override
        public ApplicationInfo getApplicationInfo() {
            ApplicationInfo info = new ApplicationInfo();
            info.nonLocalizedLabel = label;
            return info;
        }

        @Override
        public Context getApplicationContext() {
            return this;
        }

        @Override
        public String getPackageName() {
            return packageName;
        }

        @Override
        public File getFilesDir() {
            return new File(dir, packageName + "-files");
        }

        @Override
        public File getNoBackupFilesDir() {
            return new File(dir, packageName);
        }

        @Override
        public File getCacheDir() {
            return new File(dir, packageName + "-cache");
        }

        @Override
        public Object getSystemService(String name) {
            return name.equals("DownloadManager") ? downloads : accounts;
        }

        @Override
        public Resources getResources() {
            return resources;
        }

        @Override
        public void startActivity(Intent intent) {
            if (startActivityFails != null) throw startActivityFails;
            started.add(intent);
        }

        @Override
        public SharedPreferences getSharedPreferences(String name, int mode) {
            return new Preferences(preferences.computeIfAbsent(name, x -> new ConcurrentHashMap<>()));
        }

        @Override
        public PackageManager getPackageManager() {
            return new Packages();
        }

        @Override
        public ContentResolver getContentResolver() {
            return new ContentResolver() {
                @Override
                public ContentProviderClient acquireUnstableContentProviderClient(String authority) {
                    App owner = owner(authority);
                    return owner == null ? null : new Client(App.this, owner);
                }

                @Override
                public Cursor query(Uri uri, String[] columns, String where, String[] args, String order) {
                    if (!mayReadSongs) throw new SecurityException("no permission");
                    return new Row(songs.get(uri.toString()), columns);
                }
            };
        }
    }

    private App owner(String authority) {
        synchronized (apps) {
            for (App a : apps.values()) if (authority.equals(a.authority)) return a;
        }
        return null;
    }

    /** The answer to a question about one song. */
    private static final class Row implements Cursor {
        private final Map<String, Object> row;
        private final String[] columns;

        Row(Map<String, Object> row, String[] columns) {
            this.row = row;
            this.columns = columns;
        }

        @Override
        public boolean moveToFirst() {
            return row != null;
        }

        @Override
        public String getString(int column) {
            return (String) row.get(columns[column]);
        }

        @Override
        public long getLong(int column) {
            return (Long) row.get(columns[column]);
        }

        @Override
        public void close() {
        }
    }

    private static final class Client extends ContentProviderClient {
        private final App from, to;

        Client(App from, App to) {
            this.from = from;
            this.to = to;
        }

        /** Both sides get copies, as they would from Binder. */
        @Override
        public Bundle call(String method, String arg, Bundle extras) throws RemoteException {
            synchronized (to) {
                to.calls++;
            }
            Bundle reply = to.provider.callFrom(from.packageName, method, arg, extras == null ? null : new Bundle(extras));
            if (to.onAnswer != null) to.onAnswer.run();
            return reply == null ? null : new Bundle(reply);
        }

        @Override
        public void close() {
        }
    }

    private final class Packages extends PackageManager {
        private App app(String packageName) throws NameNotFoundException {
            App a = apps.get(packageName);
            if (a == null) throw new NameNotFoundException(packageName);
            return a;
        }

        @Override
        public PackageInfo getPackageInfo(String packageName, PackageInfoFlags flags) throws NameNotFoundException {
            App a = app(packageName);
            PackageInfo info = new PackageInfo();
            info.packageName = packageName;
            info.versionName = "1.2";
            if ((flags.value & GET_SIGNING_CERTIFICATES) == 0) return info;
            Signature[] signers = new Signature[a.certificates.length];
            for (int i = 0; i < signers.length; i++) signers[i] = new Signature(Test.utf8(a.certificates[i]));
            info.signingInfo = new SigningInfo(signers);
            return info;
        }

        @Override
        public List<ResolveInfo> queryIntentServices(Intent intent, ResolveInfoFlags flags) {
            List<ResolveInfo> out = new ArrayList<>();
            if (!"dev.crossbeat.action.MUSIC_PROVIDER".equals(intent.getAction())) return out;
            synchronized (apps) {
                for (App a : apps.values()) {
                    if (a.declared == null || intent.getPackage() != null && !intent.getPackage().equals(a.packageName)) continue;
                    ServiceInfo s = new ServiceInfo();
                    s.packageName = a.packageName;
                    s.exported = a.serviceExported;
                    s.applicationInfo = a.getApplicationInfo();
                    if ((flags.value & GET_META_DATA) != 0) {
                        s.metaData = new Bundle();
                        if (!a.declared.isEmpty()) s.metaData.putString("dev.crossbeat.MUSIC_PROVIDER_AUTHORITY", a.declared);
                    }
                    ResolveInfo r = new ResolveInfo();
                    r.serviceInfo = s;
                    out.add(r);
                }
            }
            return out;
        }

        @Override
        public ProviderInfo resolveContentProvider(String authority, ComponentInfoFlags flags) {
            App a = owner(authority);
            if (a == null) return null;
            ProviderInfo p = new ProviderInfo();
            p.packageName = a.packageName;
            p.authority = authority;
            p.exported = a.providerExported;
            return p;
        }

        @Override
        public Intent getLaunchIntentForPackage(String packageName) {
            App a = apps.get(packageName);
            return a == null || !a.hasScreen ? null : new Intent("android.intent.action.MAIN").setPackage(packageName);
        }
    }

    private static final class Preferences implements SharedPreferences {
        private final Map<String, String> values;

        Preferences(Map<String, String> values) {
            this.values = values;
        }

        @Override
        public String getString(String key, String fallback) {
            return values.getOrDefault(key, fallback);
        }

        @Override
        public Map<String, ?> getAll() {
            return new TreeMap<>(values);
        }

        @Override
        public Editor edit() {
            return new Editor() {
                private final Map<String, String> changes = new LinkedHashMap<>();

                @Override
                public Editor putString(String key, String value) {
                    changes.put(key, value);
                    return this;
                }

                @Override
                public Editor remove(String key) {
                    changes.put(key, null);
                    return this;
                }

                @Override
                public void apply() {
                    changes.forEach((key, value) -> {
                        if (value == null) values.remove(key);
                        else values.put(key, value);
                    });
                }
            };
        }
    }
}
