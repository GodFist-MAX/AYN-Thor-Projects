package dev.thorfiles.vault;

import android.os.Process;
import android.os.SystemClock;

import dev.thorfiles.app.Deck;
import dev.thorfiles.app.Prefs;
import dev.thorfiles.app.Volumes;
import dev.thorfiles.fs.Events;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Sources;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.ui.Ask;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.ui.Say;
import dev.thorfiles.ui.Texts;
import dev.thorfiles.ui.Work;
import dev.thorfiles.vault.VaultList.Known;

import java.io.Closeable;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/** The vaults of the app, and what its screens do with them. */
final class Vaults {
    static final Prefs PREFS = Prefs.of("vault");
    private static final String MANUAL = "https://github.com/GodFist-MAX/AYN-Thor-Projects/blob/main/thor-files/VAULT.md";

    private final VaultList list = new VaultList(new File(Deck.context().getNoBackupFilesDir(), "vaults"));
    private final List<Runnable> listeners = new CopyOnWriteArrayList<>();
    private final Map<String, Long> lockedAt = new ConcurrentHashMap<>();
    /** What the last check of a vault found. It has names in it, so it goes when the vault is locked. */
    private final Map<String, Checkup.Result> checked = new ConcurrentHashMap<>();

    Vaults() {
        Events.listen(new Events.Listener() {
            @Override
            public void locked(String source) {
                if (!VaultSource.PREFIX.equals(Sources.prefix(source))) return;
                lockedAt.put(source, SystemClock.elapsedRealtime());
                checked.remove(source);
                tell();
            }
        });
        // A card that was pulled out comes back with somebody who may not know the password.
        Volumes.onChange(() -> {
            for (VaultSource v : open()) if (Volumes.spot(v.folder()) == null) v.lock();
            tell();
        });
    }

    /** Runs on the main thread when a vault was added, removed, locked or unlocked. */
    Closeable onChange(Runnable r) {
        listeners.add(r);
        return () -> listeners.remove(r);
    }

    private void tell() {
        Work.main(() -> {
            for (Runnable r : listeners) r.run();
        });
    }

    // Which ones there are

    List<Known> all() {
        List<Known> all = list.all();
        all.sort((a, b) -> a.folder.getName().compareToIgnoreCase(b.folder.getName()));
        return all;
    }

    Known get(String id) {
        return list.get(id);
    }

    Known at(File folder) {
        return list.at(folder);
    }

    FileSource make(String id) {
        Known k = list.get(id);
        return k == null ? null : new VaultSource(id, k.folder, v -> VaultPage.open(this, v).check());
    }

    /** Hands over the source of a vault, on the main thread. */
    void with(String id, Consumer<VaultSource> then) {
        Work.run(stop -> (VaultSource) Sources.get(id), then, Say::failed);
    }

    private static List<VaultSource> open() {
        List<VaultSource> all = new ArrayList<>();
        for (FileSource s : Sources.open()) if (s instanceof VaultSource) all.add((VaultSource) s);
        return all;
    }

    boolean isUnlocked(String id) {
        for (VaultSource v : open()) if (v.id().equals(id)) return v.isUnlocked();
        return false;
    }

    String says(String id) {
        return isUnlocked(id) ? "Unlocked" : "Locked";
    }

    /** Finds out which vault lies in a folder, and adds it if it is a new one. Returns its id. In the background. */
    String find(Spot folder) throws IOException {
        try {
            String id = list.find(real(folder)).id;
            settle();
            return id;
        } finally {
            tell();
        }
    }

    /** Everything that reads a vault needs plain files that it can read and change in any order. */
    static File real(Spot folder) throws SourceException {
        File f = folder.source.file(folder.path);
        if (f != null) return f;
        throw new SourceException(SourceException.Kind.UNSUPPORTED,
                "A vault has to lie on this device, on a card or on a USB drive. Copy its whole folder there first.");
    }

    /** The sources go along with what the list says now. */
    private void settle() {
        for (VaultSource v : open()) {
            Known k = list.get(v.id());
            if (k == null) Sources.drop(v.id());
            else v.folder(k.folder);
        }
    }

    /** Takes it off the list. The vault itself stays as it is. */
    void forget(String id) throws IOException {
        list.remove(id);
        settle();
        Finger.forget(id);
        tell();
    }

    // Making one

    /** In the background, and it takes a few seconds. The vault is unlocked then. */
    VaultSource create(Spot in, String name, char[] password) throws IOException {
        for (Known k : all()) {
            if (real(in).toPath().startsWith(k.folder.toPath())) {
                throw new SourceException(SourceException.Kind.DENIED, "This place is inside of the vault “" + k.folder.getName() + "”. Choose another one.");
            }
        }
        Spot at = new Spot(in.source, FilePath.join(in.path, name));
        at.source.makeFolder(at.path, Stop.NEVER);
        File folder = real(at);
        byte[] master = null;
        boolean done = false;
        try (Vault made = atOnce(() -> Vault.create(new FolderDisk(folder), password, SlowKey.measure(), readMe()))) {
            master = made.master();
            Known k = list.find(folder);
            VaultSource v = (VaultSource) Sources.get(k.id);
            v.unlock(master, k.key);
            done = true;
            return v;
        } finally {
            Crypto.wipe(master);
            if (!done) delete(folder);
            Events.changed(in.source.id(), in.path);
            tell();
        }
    }

    private static void delete(File f) {
        File[] in = f.listFiles();
        if (in != null) for (File i : in) delete(i);
        f.delete();
    }

    static String appName() {
        return Deck.context().getApplicationInfo().loadLabel(Deck.context().getPackageManager()).toString();
    }

    private static String readMe() {
        String app = appName();
        return "This folder is a vault of " + app + ", a file explorer for the AYN Thor.\n\n"
                + "Everything in it is encrypted. To open it, go to this folder in " + app + ", choose vault.key and type the password.\n"
                + "Nobody can open it without the password, not even the makers of the app.\n\n"
                + "Don't change, rename or delete single files in here, because each of them is a piece of the vault.\n"
                + "For a backup, copy the whole folder. The copy opens in the same way, also on another device.\n\n"
                + "How the files are encrypted, for anybody who wants to read them with another program:\n" + MANUAL + "\n";
    }

    /**
     * Runs a check of a password with the priority of something that the user waits for. Work in the background gets the
     * small cores. There it takes several times as long, and a new vault would get a weaker check because of that.
     */
    static <T> T atOnce(Vault.Work<T> work) throws IOException {
        int before = Process.getThreadPriority(Process.myTid());
        Process.setThreadPriority(Process.THREAD_PRIORITY_DEFAULT);
        try {
            return work.run();
        } finally {
            Process.setThreadPriority(before);
        }
    }

    // Unlocking. All of it in the background.

    /** False if it is the wrong password. */
    boolean unlock(VaultSource v, char[] password) throws IOException {
        Known k = now(v);
        if (!atOnce(() -> v.unlock(password, k.key))) return false;
        // Only a password proves that a key file is the right one, so this is when the app takes it over.
        list.put(k.with(v.keyFile()));
        opened(v);
        return true;
    }

    /** With the key that the fingerprint gave back. False if it takes the password this time. */
    boolean unlock(VaultSource v, byte[] master) throws IOException {
        if (!v.unlock(master, now(v).key)) return false;
        opened(v);
        return true;
    }

    /** The entry of a vault, also if its folder has got another name. */
    private Known now(VaultSource v) throws IOException {
        Known k = list.get(v.id());
        if (k == null) throw new SourceException(SourceException.Kind.NOT_FOUND, "This vault isn't in the app's list any more.");
        k = list.again(k);
        v.folder(k.folder);
        return k;
    }

    private void opened(VaultSource v) {
        tell();
        Work.run(v::tidy, back -> {
            if (back > 0) Say.it(Texts.count(back, "file is", "files are") + " back in “" + v.name() + "”. The app had ended before the last step.");
        }, e -> { });
    }

    /** A second time within a moment, a question for the password would only be in the way. */
    boolean wasJustLocked(String id) {
        Long at = lockedAt.get(id);
        return at != null && SystemClock.elapsedRealtime() - at < 1500;
    }

    // Settings of one vault. In the background.

    /** False if the first one isn't the password. After that the vault is unlocked, also if it wasn't before. */
    boolean changePassword(VaultSource v, char[] now, char[] next) throws IOException {
        if (v.isUnlocked() ? !atOnce(() -> v.knows(now)) : !unlock(v, now)) return false;
        atOnce(() -> {
            v.changePassword(next);
            return null;
        });
        list.put(list.get(v.id()).with(v.keyFile()));
        return true;
    }

    boolean hasFinger(String id) {
        Known k = list.get(id);
        return k != null && k.sealed != null;
    }

    /** Asks for the finger, and from then on it opens this vault. On the main thread, with the vault unlocked. Done runs in any case. */
    void useFinger(VaultSource v, Runnable done) {
        Consumer<Exception> failed = e -> {
            Say.failed(e);
            done.run();
        };
        Work.run(stop -> v.master(), master -> Finger.seal(v.id(), master, "Use the fingerprint for “" + v.name() + "”", sealed -> {
            Crypto.wipe(master);
            Work.run(stop -> {
                fingerprint(v.id(), sealed);
                return null;
            }, x -> done.run(), failed);
        }, (how, why) -> {
            Crypto.wipe(master);
            if (why != null) Say.it(why);
            done.run();
        }), failed);
    }

    /** In the background. */
    void withoutFinger(String id) {
        Finger.forget(id);
        try {
            fingerprint(id, null);
        } catch (IOException e) {
            // What stays in the list can't be opened by anything any more.
        }
    }

    private void fingerprint(String id, byte[] sealed) throws IOException {
        Known k = list.get(id);
        if (k != null) list.put(k.with(sealed));
        tell();
    }

    Checkup.Result check(VaultSource v, Checkup.Progress progress, Stop stop) throws IOException {
        Checkup.Result r = v.check(progress, stop);
        checked.put(v.id(), r);
        tell();
        return r;
    }

    /** What the last check found, or null. */
    Checkup.Result checked(String id) {
        return checked.get(id);
    }

    /** Deletes what the check couldn't read. In the background. What else it found can still be seen after that. */
    void deleteUnreadable(VaultSource v, Checkup.Result r) throws IOException {
        v.deleteUnreadable(r.unreadable);
        Work.main(() -> {
            r.unreadable.clear();
            if (r.whole()) checked.remove(v.id());
            tell();
        });
    }

    // Locking

    /** All of them, but each one only once nothing works with it any more. */
    static void lockAll() {
        for (VaultSource v : open()) v.lockSoon();
    }

    /** For the button. On the main thread. */
    static void lock(VaultSource v) {
        if (!v.isUsed()) {
            Work.run(v::lock);
            return;
        }
        new Ask("Lock “" + v.name() + "” now?").icon(Icons.LOCK)
                .text("Something still works with its files, such as a copy. If you lock the vault now, that stops until somebody types the password again.")
                .main("When it is done", v::lockSoon).button("Now", () -> Work.run(v::lock)).cancel("Leave it open").show();
    }
}
