package dev.thorfiles.app;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Environment;
import android.os.FileObserver;
import android.os.storage.StorageManager;
import android.os.storage.StorageVolume;

import dev.thorfiles.fs.DeviceSource;
import dev.thorfiles.fs.LocalTimes;
import dev.thorfiles.fs.Sources;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.fs.Watches;

import java.io.Closeable;
import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/** The storage of the device itself: what is built in, and the SD card. Each volume is a source of its own. */
public final class Volumes {
    /** The source of the internal storage. */
    public static final String INTERNAL = "device";

    private static final String CARD = "card";
    private static final int GONE = FileObserver.DELETE_SELF | FileObserver.MOVE_SELF;
    private static final int CHANGES = FileObserver.CREATE | FileObserver.DELETE | FileObserver.MOVED_FROM
            | FileObserver.MOVED_TO | FileObserver.CLOSE_WRITE | FileObserver.ATTRIB;

    private static final Watches WATCHES = new Watches(Volumes::watch);
    private static final List<Runnable> LISTENERS = new CopyOnWriteArrayList<>();
    private static volatile List<DeviceSource> all = Collections.emptyList();
    private static Context app;

    private Volumes() {
    }

    static void start(Context c) {
        app = c.getApplicationContext();
        IntentFilter f = new IntentFilter();
        for (String a : new String[] {Intent.ACTION_MEDIA_MOUNTED, Intent.ACTION_MEDIA_UNMOUNTED, Intent.ACTION_MEDIA_EJECT,
                Intent.ACTION_MEDIA_REMOVED, Intent.ACTION_MEDIA_BAD_REMOVAL}) {
            f.addAction(a);
        }
        f.addDataScheme("file");
        // A tab on a card that isn't in the device keeps its place, and its source answers that the card is missing.
        Sources.maker(CARD, id -> card(id, new File("/storage", id.substring(CARD.length() + 1))));
        app.registerReceiver(new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                look();
            }
        }, f);
        look();
        LocalTimes.start(new File(app.getFilesDir(), "offsets"));
        app.registerReceiver(new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                LocalTimes.note();
            }
        }, new IntentFilter(Intent.ACTION_TIMEZONE_CHANGED));
    }

    /** The volumes that are there now. The internal storage comes first. */
    public static List<DeviceSource> all() {
        return all;
    }

    /** Runs on the main thread when a card comes or goes. */
    public static Closeable onChange(Runnable changed) {
        LISTENERS.add(changed);
        return () -> LISTENERS.remove(changed);
    }

    /** Where a real path lies, or null if it is outside of all volumes. */
    public static Spot spot(File file) {
        Spot best = null;
        for (DeviceSource s : all) {
            String path = s.pathOf(file);
            if (path != null && (best == null || path.length() < best.path.length())) best = new Spot(s, path);
        }
        return best;
    }

    static void look() {
        List<DeviceSource> now = new ArrayList<>();
        for (StorageVolume v : app.getSystemService(StorageManager.class).getStorageVolumes()) {
            File root = v.getDirectory();
            boolean mounted = Environment.MEDIA_MOUNTED.equals(v.getState()) || Environment.MEDIA_MOUNTED_READ_ONLY.equals(v.getState());
            if (root == null || !mounted || !v.isPrimary() && root.list() == null) continue;
            DeviceSource s = (DeviceSource) Sources.put(v.isPrimary()
                    ? new DeviceSource(INTERNAL, "Internal storage", root, WATCHES) : card(CARD + "-" + root.getName(), root));
            if (v.isPrimary()) now.add(0, s);
            else now.add(s);
        }
        List<DeviceSource> before = all;
        all = Collections.unmodifiableList(now);
        if (!before.equals(now)) {
            for (Runnable r : LISTENERS) r.run();
        }
    }

    private static DeviceSource card(String id, File root) {
        return new DeviceSource(id, "SD card", root, WATCHES);
    }

    private static Closeable watch(File folder, Runnable changed, Runnable gone) {
        FileObserver o = new FileObserver(folder, CHANGES | GONE) {
            @Override
            public void onEvent(int event, String path) {
                if ((event & GONE) != 0) gone.run();
                else if ((event & CHANGES) != 0) changed.run();
            }
        };
        o.startWatching();
        return o::stopWatching;
    }
}
