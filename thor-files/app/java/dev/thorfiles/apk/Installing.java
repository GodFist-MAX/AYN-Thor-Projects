package dev.thorfiles.apk;

import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.os.Environment;

import dev.thorfiles.app.Deck;
import dev.thorfiles.app.Jobs;
import dev.thorfiles.app.Registry;
import dev.thorfiles.app.Volumes;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.FileSink;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Sources;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.fs.StoppedException;
import dev.thorfiles.ui.Say;
import dev.thorfiles.ui.Work;

import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/** Puts an app on the device: its parts, and the large files that belong to it. Android asks the user once more. */
final class Installing implements Jobs.Job {
    private static final int PIECE = 1 << 20;
    /** What runs now. All others are left from before the app was ended, and only take up room. */
    private static final Set<Integer> OPEN = ConcurrentHashMap.newKeySet();

    /** How it went. */
    static final class Outcome {
        /** Whether the app is on the device now. */
        final boolean installed;
        /** What the user should know, or null. */
        final String why;
        /** What Android says about it, for developers, or null. */
        final String words;
        /** Whether only the large files are missing. */
        final boolean filesMissing;

        private Outcome(boolean installed, String why, String words, boolean filesMissing) {
            this.installed = installed;
            this.why = why;
            this.words = words;
            this.filesMissing = filesMissing;
        }
    }

    private final Bundle bundle;
    private final List<Bundle.Part> parts;
    private final List<Bundle.Extra> extras;
    private final Signature signature;
    private final Apk apk;
    private final String label;
    private final boolean hidden;
    private final Consumer<Outcome> then;
    private final int sdk;
    private long done, files;

    private Installing(Facts f, List<Bundle.Extra> extras, Consumer<Outcome> then) {
        bundle = f.bundle.hold();
        parts = f.fit.chosen();
        signature = f.signature;
        apk = f.apk;
        label = f.label;
        sdk = f.device.sdk;
        hidden = bundle.file.isPrivate();
        this.extras = extras;
        this.then = then;
    }

    /** @param then told on the main thread how it went, or null if the user stopped it */
    static void start(Facts f, List<Bundle.Extra> extras, Consumer<Outcome> then) {
        Installing i = new Installing(f, extras, then);
        Registry.get().jobs().start(i.hidden ? "Installing an app" : "Installing “" + f.label + "”", i);
    }

    @Override
    public void run(Jobs.Progress progress, Stop stop) throws IOException {
        Outcome[] o = {null};
        try {
            all(progress, o, stop);
        } catch (StoppedException e) {
            throw e;
        } catch (IOException e) {
            if (o[0] == null) o[0] = new Outcome(false, Say.why(e), null, false);
            throw e;
        } finally {
            Work.main(() -> then.accept(o[0]));
            bundle.close();
        }
    }

    private void all(Jobs.Progress progress, Outcome[] o, Stop stop) throws IOException {
        long bytes = 0;
        for (Bundle.Part p : parts) bytes += p.size;
        for (Bundle.Extra e : extras) bytes += e.size;
        progress.total(bytes, parts.size() + extras.size());
        Answer a = install(progress, stop);
        if (a.refused()) throw new StoppedException();
        if (!a.done()) {
            String why = Said.why(a.status, a.words);
            o[0] = new Outcome(false, why, a.words, false);
            throw new SourceException(SourceException.Kind.UNSUPPORTED, why);
        }
        o[0] = new Outcome(true, "It was stopped before its large files were in their place. It may not run without them.", null, true);
        try {
            String twin = extras.isEmpty() ? null : Phone.twin(apk.id);
            if (twin != null) throw new SourceException(SourceException.Kind.BAD_NAME, "They would end up in the folder of another app, “" + twin + "”.");
            for (Bundle.Extra e : extras) put(e, progress, stop);
        } catch (StoppedException e) {
            throw e;
        } catch (IOException e) {
            o[0] = new Outcome(true, "The app is installed, but its large files aren't in their place. " + Say.why(e), null, true);
            throw e;
        }
        o[0] = new Outcome(true, null, null, false);
        Intent open = Phone.start(apk.id);
        Work.main(() -> {
            String s = hidden ? "The app is installed." : "“" + label + "” is installed.";
            if (open == null) Say.it(s);
            else Say.it(s, "Open", () -> Deck.start(open, null));
        });
    }

    private Answer install(Jobs.Progress progress, Stop stop) throws IOException {
        PackageInstaller all = Phone.apps().getPackageInstaller();
        for (PackageInstaller.SessionInfo s : all.getMySessions()) if (!OPEN.contains(s.getSessionId())) abandon(all, s.getSessionId());
        PackageInstaller.SessionParams p = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        p.setAppPackageName(apk.id);
        if (!hidden) p.setAppLabel(label);
        long size = 0;
        for (Bundle.Part b : parts) size += b.size;
        p.setSize(size);
        p.setInstallReason(PackageManager.INSTALL_REASON_USER);
        p.setPackageSource(PackageInstaller.PACKAGE_SOURCE_LOCAL_FILE);
        int id = all.createSession(p);
        OPEN.add(id);
        boolean over = false;
        try (PackageInstaller.Session s = all.openSession(id)) {
            for (int i = 0; i < parts.size(); i++) put(parts.get(i), name(i), s, progress, stop);
            for (int i = 0; i < parts.size(); i++) compare(parts.get(i), name(i), s, stop);
            progress.now("Android asks you whether to install it");
            Answer a = Answer.wait(s::commit, stop);
            over = true;
            return a;
        } catch (SecurityException e) {
            throw new SourceException(SourceException.Kind.DENIED, "Android doesn't let this app install others. Please allow it in Android's settings.", e);
        } finally {
            OPEN.remove(id);
            if (!over) abandon(all, id);
        }
    }

    private static String name(int i) {
        return i + ".apk";
    }

    private static void abandon(PackageInstaller all, int id) {
        try {
            all.abandonSession(id);
        } catch (SecurityException e) {
            // It is gone already.
        }
    }

    private void put(Bundle.Part p, String name, PackageInstaller.Session to, Jobs.Progress progress, Stop stop) throws IOException {
        if (!hidden) progress.now(p.name);
        try (SeekableByteChannel in = p.spot.source.open(p.spot.path, stop); OutputStream out = to.openWrite(name, 0, p.size)) {
            byte[] b = new byte[PIECE];
            for (int n; (n = in.read(ByteBuffer.wrap(b))) >= 0; ) {
                stop.check();
                out.write(b, 0, n);
                done += n;
                progress.done(done, files);
            }
            to.fsync(out);
        }
        progress.done(done, ++files);
    }

    /** What the user agreed to has to be what Android gets, also if somebody changed the file in between. */
    private void compare(Bundle.Part p, String name, PackageInstaller.Session s, Stop stop) throws IOException {
        InputStream in = s.openRead(name);
        if (!(in instanceof FileInputStream)) {
            in.close();
            return;
        }
        try (ApkFile f = new ApkFile(((FileInputStream) in).getChannel(), stop)) {
            boolean same = new Apk(f).same(p.apk) && Signature.look(f, sdk).signers.equals(signature.signers);
            if (!same) throw new SourceException(SourceException.Kind.DAMAGED, "The file changed in the meantime. Please open it again.");
            // One part is enough to change what Android reads in the others.
            byte[] table = f.file(Looks.TABLE, Looks.LARGEST_TABLE);
            if (table != null && Table.system(table)) throw Apk.hides();
        }
    }

    // The large files.

    private void put(Bundle.Extra e, Jobs.Progress progress, Stop stop) throws IOException {
        if (!hidden) progress.now(FilePath.name(e.path));
        long before = done;
        try {
            put(e, Sources.hold(Volumes.INTERNAL), e.path, progress, stop);
        } catch (SourceException fault) {
            if (fault.kind != SourceException.Kind.DENIED && fault.kind != SourceException.Kind.NOT_FOUND) throw fault;
            // Android keeps the folder closed for this process. Somebody else may get at it.
            done = before;
            String real = Environment.getExternalStorageDirectory() + e.path;
            FileSource other = Registry.get().forPath(real);
            if (other != null) put(e, Sources.hold(other), real, progress, stop);
            else fill(e, Large.write(e.path, e.size), progress, stop);
        }
        progress.done(done, ++files);
    }

    private void put(Bundle.Extra e, FileSource to, String path, Jobs.Progress progress, Stop stop) throws IOException {
        try {
            for (String f : FilePath.chain(FilePath.parent(path))) if (to.stat(f, stop) == null) to.makeFolder(f, stop);
            fill(e, to.write(path, e.size, to.stat(path, stop) != null, stop), progress, stop);
        } finally {
            Sources.release(to);
        }
    }

    private void fill(Bundle.Extra e, FileSink to, Jobs.Progress progress, Stop stop) throws IOException {
        try (FileSink out = to; SeekableByteChannel in = e.spot.source.open(e.spot.path, stop)) {
            byte[] b = new byte[PIECE];
            for (int n; (n = in.read(ByteBuffer.wrap(b))) >= 0; ) {
                stop.check();
                out.write(b, 0, n);
                done += n;
                progress.done(done, files);
            }
            out.commit();
        }
    }
}
