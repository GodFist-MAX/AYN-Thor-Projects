package dev.thorfiles.vault;

import android.os.Process;
import android.os.SystemClock;

import dev.thorfiles.app.Deck;
import dev.thorfiles.app.Life;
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
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/** The vaults of the app, and what its screens do with them. */
final class Vaults implements Life {
    static final Prefs PREFS = Prefs.of("vault");
    private static final String MANUAL = "https://github.com/GodFist-MAX/AYN-Thor-Projects/blob/main/thor-files/VAULT.md";

    private final VaultList list = new VaultList(new File(Deck.context().getNoBackupFilesDir(), "vaults"), f -> Volumes.spot(f) != null);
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

            /** Where a vault was deleted, nothing else says so. */
            @Override
            public void changed(String source, String folder) {
                File f = file(source, folder);
                if (f != null && list.hasNews(f)) Work.run(Vaults.this::look);
            }

            @Override
            public void moved(String source, String from, String toSource, String to) {
                File a = file(source, from), b = file(toSource, to);
                if (a == null || b == null || !list.moved(a, b)) return;
                settle();
                tell();
            }
        });
        Volumes.onChange(() -> Work.run(this::look));
    }

    /** What the app has moved lies in a source that is still open. */
    private static File file(String source, String path) {
        for (FileSource s : Sources.open()) if (s.id().equals(source)) return s.file(path);
        return null;
    }

    /** Looks which vaults are in their folders. In the background, and first when the app starts. */
    void look() {
        // A card that was pulled out comes back with somebody who may not know the password.
        for (VaultSource v : sources()) if (Volumes.spot(v.folder()) == null) v.lock();
        list.refresh(Vaults::isOnTheWay);
        settle();
        tell();
    }

    private static boolean isOnTheWay(Known k) {
        VaultSource v = source(k.id);
        return v != null && v.isHeld();
    }

    /** Another app can have moved or deleted their folders in the meantime. */
    @Override
    public void front() {
        Work.run(this::look);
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
        all.sort(Comparator.comparing((Known k) -> k.folder.getName(), String.CASE_INSENSITIVE_ORDER).thenComparing(k -> k.id));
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
        if (k == null) return null;
        VaultSource made = new VaultSource(id, k.folder, v -> VaultPage.open(this, v).check());
        made.onLost(why -> {
            Say.it(why);
            Work.run(this::look);
        });
        made.onFree(() -> Work.run(this::look));
        return made;
    }

    /** Hands over the source of a vault, on the main thread. */
    void with(String id, Consumer<VaultSource> then) {
        Work.run(stop -> (VaultSource) Sources.get(id), then, Say::failed);
    }

    private static List<VaultSource> sources() {
        List<VaultSource> all = new ArrayList<>();
        for (FileSource s : Sources.open()) if (s instanceof VaultSource) all.add((VaultSource) s);
        return all;
    }

    boolean isUnlocked(String id) {
        VaultSource v = source(id);
        return v != null && v.isUnlocked();
    }

    private static VaultSource source(String id) {
        for (VaultSource v : sources()) if (v.id().equals(id)) return v;
        return null;
    }

    /** What is with a vault, in a few words for the second line under its name. */
    String says(Known k) {
        String trouble = trouble(k);
        if (trouble != null) return trouble;
        VaultSource v = source(k.id);
        String s = v == null || !v.isUnlocked() ? "Locked" : v.onlyReading() == null ? "Unlocked" : "Unlocked, only for reading";
        Spot at = Volumes.spot(k.folder);
        if (at != null && !at.source.id().equals(Volumes.INTERNAL)) s += ", " + at.source.name();
        // Both have the same name and the same place then, but not the same key file.
        return list.isShared(k) ? s + ", key file " + Vault.ownKey(k.key.vault) : s;
    }

    boolean isShared(Known k) {
        return list.isShared(k);
    }

    /** Why a vault can't be opened where the app knows it, or null. */
    static String trouble(Known k) {
        if (Volumes.spot(k.folder) == null) return "Its card isn't in the device";
        return k.gone ? "It isn't in its folder any more" : null;
    }

    /** Finds out which vault lies in a folder, and adds it if it is a new one. Returns its id. In the background. */
    String find(Spot folder) throws IOException {
        File f = real(folder);
        if (VaultList.isInTrash(f)) throw new SourceException(SourceException.Kind.NOT_FOUND, "This vault is in the trash. Bring it back first.");
        try {
            return list.find(f).id;
        } finally {
            settle();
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

    /**
     * The sources go along with what the list says now. Each vault has one all the time, because whoever moves its folder
     * has to find it there, to keep it locked until that is done.
     */
    private void settle() {
        for (VaultSource v : sources()) if (list.get(v.id()) == null) Sources.drop(v.id());
        for (Known k : list.all()) {
            try {
                VaultSource v = (VaultSource) Sources.get(k.id);
                if (k.gone) v.lock();
                v.folder(k.folder);
            } catch (IOException e) {
                // The user has just taken it off the list.
            }
        }
    }

    /** Takes it off the list. The vault itself stays as it is. */
    void forget(String id) throws IOException {
        list.remove(id);
        settle();
        // The same vault gets the same id when somebody adds it again.
        Finger.forget(id);
        lockedAt.remove(id);
        checked.remove(id);
        tell();
    }

    // Making one

    /** In the background, and it takes a few seconds. The vault is unlocked then. */
    VaultSource create(Spot in, String name, char[] password) throws IOException {
        if (VaultList.isInTrash(new File(real(in), name))) throw new SourceException(SourceException.Kind.DENIED, "This place is in the trash. Choose another one.");
        for (Known k : list.all()) {
            if (!k.gone && VaultList.isIn(k.folder, real(in))) {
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
            settle();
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

    private static String readMe() {
        String app = Deck.name();
        return "This folder is a vault of " + app + ", a file explorer for the AYN Thor.\n\n"
                + "Everything in it is encrypted. To open it, go to this folder in " + app + ", choose vault.key and type the password.\n"
                + "Nobody can open it without the password, not even the makers of the app.\n\n"
                + "Don't change, rename or delete single files in here, because each of them is a piece of the vault.\n"
                + "For a backup, copy the whole folder. The copy opens in the same way, also on another device.\n"
                + "The next time, replace that copy or keep both. Never merge the two folders, because that mixes old pieces with new ones.\n\n"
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

    /** False if it is the wrong password. Anyway is for a vault that is {@link Vault.Unsure}, once the user has read why. */
    boolean unlock(VaultSource v, char[] password, boolean anyway) throws IOException {
        Known k = now(v);
        try {
            if (!atOnce(() -> v.unlock(password, list.keys(k), anyway, key -> {
                Known now = list.opened(k.id, key);
                if (now == null || now.id.equals(k.id)) return;
                throw new SourceException(SourceException.Kind.DENIED, "Two vaults share this folder, and this password opens the other one. You find both in the list of vaults now.");
            }))) return false;
        } catch (IOException e) {
            settle();
            tell();
            throw e;
        }
        opened(v);
        return true;
    }

    /** With the key that the fingerprint gave back. False if it takes the password this time. */
    boolean unlock(VaultSource v, byte[] master) throws IOException {
        if (!v.unlock(master, now(v).key)) return false;
        opened(v);
        return true;
    }

    /** Why it was the wrong password, in words for the user. */
    String wrong(VaultSource v) throws IOException {
        Known k = now(v);
        return VaultSource.wrong(k.folder, k.key);
    }

    /** The entry of a vault, also if its folder has got another name. Throws if it isn't there, and says what helps. */
    Known now(VaultSource v) throws IOException {
        Known k = list.get(v.id());
        if (k == null) throw new SourceException(SourceException.Kind.NOT_FOUND, "This vault isn't in the app's list any more.");
        k = list.again(k);
        if (k == null) {
            tell();
            throw new SourceException(SourceException.Kind.NOT_FOUND, "This vault isn't in its folder any more. If it was renamed or moved, go to its new place and open the file “"
                    + Vault.KEY + "” there. The app knows it again then, and it goes on as before. If it was deleted, look in the trash.");
        }
        v.folder(k.folder);
        return k;
    }

    private void opened(VaultSource v) {
        tell();
        Work.run(v::tidy, back -> {
            if (back > 0) Say.it(Texts.count(back, "file is", "files are") + " back in “" + v.name() + "” that had lost " + (back == 1 ? "its" : "their") + " place.");
        }, e -> { });
    }

    /** A second time within a moment, a question for the password would only be in the way. */
    boolean wasJustLocked(String id) {
        Long at = lockedAt.get(id);
        return at != null && SystemClock.elapsedRealtime() - at < 1500;
    }

    // Settings of one vault. In the background.

    /** Whether this is the password. The vault is unlocked after that, also if it wasn't before. */
    boolean isPassword(VaultSource v, char[] typed) throws IOException {
        try {
            return v.isUnlocked() ? atOnce(() -> v.knows(typed)) : unlock(v, typed, false);
        } catch (Vault.Unsure e) {
            throw new SourceException(e.kind, e.getMessage() + " Unlock the vault before you go on here.", e);
        }
    }

    /** False if the first one isn't the password. */
    boolean changePassword(VaultSource v, char[] now, char[] next) throws IOException {
        if (!isPassword(v, now)) return false;
        atOnce(() -> {
            v.changePassword(next);
            return null;
        });
        list.opened(v.id(), v.keyFile());
        return true;
    }

    boolean hasFinger(String id) {
        Known k = list.get(id);
        return k != null && k.sealed != null;
    }

    /**
     * Asks for the finger, and from then on it opens this vault. On the main thread, with the vault unlocked. Done runs in
     * any case. Whoever calls this has just asked for the password: with an unlocked device alone, nobody gets a way in
     * that lasts.
     */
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
        list.seal(id, sealed);
        tell();
    }

    Checkup.Result check(VaultSource v, Checkup.Progress progress, Stop stop) throws IOException {
        Checkup.Result r = v.check(progress, stop);
        checked.put(v.id(), r);
        // A lock can have waited for the end of the check.
        if (!v.isUnlocked()) checked.remove(v.id());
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
        for (VaultSource v : sources()) v.lockSoon();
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
