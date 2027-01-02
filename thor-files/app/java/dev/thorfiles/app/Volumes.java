package dev.thorfiles.app;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.hardware.usb.UsbManager;
import android.os.Environment;
import android.os.FileObserver;
import android.os.StatFs;
import android.os.storage.StorageManager;
import android.os.storage.StorageVolume;
import android.provider.Settings;

import dev.thorfiles.fs.DeviceSource;
import dev.thorfiles.fs.LocalTimes;
import dev.thorfiles.fs.Sources;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.fs.Watches;
import dev.thorfiles.ui.Ask;
import dev.thorfiles.ui.Icon;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.ui.Say;
import dev.thorfiles.ui.Texts;
import dev.thorfiles.ui.Work;

import java.io.Closeable;
import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/** The storage of the device itself: what is built in, SD cards and USB drives. Each volume is a source of its own. */
public final class Volumes {
    /** The source of the internal storage. */
    public static final String INTERNAL = "device";

    private static final String CARD = "card", DRIVE = "usb";
    private static final File CARDS = new File("/storage");
    /** Android shows USB drives only here, and only to apps that have started with access to all files. */
    private static final File DRIVES = new File("/mnt/media_rw");
    /** The volume of a folder is gone. {@link FileObserver} tells that without having a name for it. */
    private static final int UNMOUNTED = 0x2000;
    private static final int GONE = FileObserver.DELETE_SELF | FileObserver.MOVE_SELF | UNMOUNTED;
    private static final int CHANGES = FileObserver.CREATE | FileObserver.DELETE | FileObserver.MOVED_FROM
            | FileObserver.MOVED_TO | FileObserver.CLOSE_WRITE | FileObserver.ATTRIB;
    /** Android tells apps that something was plugged in, but not when a drive is ready. Checking a big one takes a while. */
    private static final long[] AFTER_PLUG = {300, 700, 1000, 1000, 2000, 2000, 3000, 5000, 5000, 10000};

    private static final Watches WATCHES = new Watches(Volumes::watch);
    private static final List<Runnable> LISTENERS = new CopyOnWriteArrayList<>();
    private static final Runnable NEXT = Volumes::lookNext;
    private static volatile List<DeviceSource> all = Collections.emptyList();
    private static List<Volume> plugged = Collections.emptyList();
    private static int looks;
    private static boolean allowedAtStart;
    private static Context app;

    /** One that is there. Without a source it can't be opened. */
    private static final class Volume {
        final String id, label, state;
        final boolean drive;
        final DeviceSource source;

        Volume(String id, String label, String state, boolean drive, DeviceSource source) {
            this.id = id;
            this.label = label;
            this.state = state;
            this.drive = drive;
            this.source = source;
        }

        String name() {
            return source != null ? source.name() : drive ? "USB drive" : "SD card";
        }

        Icon icon() {
            return id.equals(INTERNAL) ? Icons.STORAGE : drive ? Icons.USB : Icons.CARD;
        }

        Place place() {
            Place p = new Place(id, name(), icon());
            if (!id.equals(INTERNAL)) p.menu(m -> m.add(Icons.EJECT, "Take it out safely", Volumes::settings));
            if (source == null) return p.warning(unreadable() ? "Android can't read it" : "Start " + Deck.name() + " again to open it").run(this::explain);
            p.at(id, "/");
            try {
                StatFs f = new StatFs(source.file("/").getPath());
                // If it takes two lines, the second one begins with "of".
                String free = Texts.size(f.getAvailableBytes()) + " free of\u00a0" + Texts.size(f.getTotalBytes()).replace(' ', '\u00a0');
                p.note(id.equals(INTERNAL) || label == null || label.equalsIgnoreCase(name()) ? free : label + ", " + free);
                p.used(1 - f.getAvailableBytes() / (double) f.getTotalBytes());
            } catch (IllegalArgumentException e) {
                p.warning("Not there");
            }
            return p;
        }

        boolean unreadable() {
            return Environment.MEDIA_UNMOUNTABLE.equals(state) || Environment.MEDIA_NOFS.equals(state);
        }

        void explain() {
            Ask a = new Ask(name()).icon(icon());
            if (unreadable()) {
                a.text("Android can't read it. It knows FAT32 and exFAT. Anything else, such as NTFS, has to be formatted first, and that deletes all that is on it.")
                        .button("Android's storage page", Volumes::settings).cancel("Close").show();
            } else {
                a.text("Android opens USB drives only for apps that had the access to all files when they started. " + Deck.name() + " got it later.")
                        .main("Start again", Access::startAgain).cancel("Not now").show();
            }
        }
    }

    private Volumes() {
    }

    static void start(Context c) {
        app = c.getApplicationContext();
        allowedAtStart = Access.has();
        // A tab on a card that isn't in the device keeps its place, and its source answers that the card is missing.
        Sources.maker(CARD, id -> new DeviceSource(id, "SD card", new File(CARDS, id.substring(CARD.length() + 1)), WATCHES));
        Sources.maker(DRIVE, id -> new DeviceSource(id, "USB drive", new File(DRIVES, id.substring(DRIVE.length() + 1)), WATCHES));
        BroadcastReceiver news = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                lookOften();
            }
        };
        IntentFilter cards = new IntentFilter();
        for (String a : new String[] {Intent.ACTION_MEDIA_MOUNTED, Intent.ACTION_MEDIA_UNMOUNTED, Intent.ACTION_MEDIA_EJECT,
                Intent.ACTION_MEDIA_REMOVED, Intent.ACTION_MEDIA_BAD_REMOVAL, Intent.ACTION_MEDIA_UNMOUNTABLE, Intent.ACTION_MEDIA_NOFS}) {
            cards.addAction(a);
        }
        cards.addDataScheme("file");
        app.registerReceiver(news, cards);
        IntentFilter usb = new IntentFilter(UsbManager.ACTION_USB_DEVICE_ATTACHED);
        usb.addAction(UsbManager.ACTION_USB_DEVICE_DETACHED);
        app.registerReceiver(news, usb);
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

    /** Runs on the main thread when a card or a drive comes or goes. */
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

    /** All of them for the list of places, also those that can't be opened. */
    static List<Place> places() {
        List<Place> places = new ArrayList<>();
        for (Volume v : plugged) places.add(v.place());
        return places;
    }

    private static void settings() {
        Deck.start(new Intent(Settings.ACTION_INTERNAL_STORAGE_SETTINGS), null);
    }

    private static void lookOften() {
        looks = 0;
        lookNext();
    }

    private static void lookNext() {
        for (DeviceSource s : look()) Say.it(s.name() + " is ready", "Open", () -> Deck.show(new Spot(s, "/")));
        Work.never(NEXT);
        if (looks < AFTER_PLUG.length) Work.later(AFTER_PLUG[looks++], NEXT);
    }

    /** Returns the cards and drives that are new. */
    static List<DeviceSource> look() {
        List<Volume> now = new ArrayList<>(), before = plugged;
        List<DeviceSource> sources = new ArrayList<>();
        StringBuilder seen = new StringBuilder(), had = new StringBuilder();
        for (StorageVolume v : app.getSystemService(StorageManager.class).getStorageVolumes()) {
            Volume one = volume(v);
            if (one != null) now.add(v.isPrimary() ? 0 : now.size(), one);
        }
        for (Volume v : now) {
            seen.append(v.id).append(v.source != null).append(v.state).append('\n');
            if (v.source != null) sources.add(v.source);
        }
        for (Volume v : before) had.append(v.id).append(v.source != null).append(v.state).append('\n');
        if (seen.toString().contentEquals(had)) return Collections.emptyList();
        List<DeviceSource> gone = new ArrayList<>(all), came = new ArrayList<>(sources);
        gone.removeAll(sources);
        came.removeAll(all);
        plugged = now;
        all = Collections.unmodifiableList(sources);
        // Android ends an app that keeps a file open on something that is being taken out.
        for (DeviceSource s : gone) Show.locked(s.id());
        for (Runnable r : LISTENERS) r.run();
        return came;
    }

    private static Volume volume(StorageVolume v) {
        String label = v.getDescription(app), state = v.getState();
        if (v.isPrimary()) {
            DeviceSource s = v.getDirectory() == null ? null : source(INTERNAL, "Internal storage", v.getDirectory());
            return s == null ? null : new Volume(INTERNAL, label, state, false, s);
        }
        boolean usb = label != null && label.contains("USB");
        if (Environment.MEDIA_UNMOUNTABLE.equals(state) || Environment.MEDIA_NOFS.equals(state)) {
            return new Volume((usb ? DRIVE : CARD) + "-" + v.getUuid(), label, state, usb, null);
        }
        File root = v.getDirectory();
        if (root == null || !Access.has()) return null;
        boolean hidden = DRIVES.equals(root.getParentFile()), open = root.list() != null;
        // Without a file system that Android lets apps into, starting again would not help either.
        if (!open && (!hidden || allowedAtStart)) return null;
        String id = (hidden ? DRIVE : CARD) + "-" + root.getName();
        return new Volume(id, label, state, hidden || usb, open ? source(id, hidden || usb ? "USB drive" : "SD card", root) : null);
    }

    private static DeviceSource source(String id, String name, File root) {
        return (DeviceSource) Sources.put(new DeviceSource(id, name, root, WATCHES));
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
