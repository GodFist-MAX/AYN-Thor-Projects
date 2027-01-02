package dev.thorfiles.apk;

import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.graphics.Bitmap;
import android.util.DisplayMetrics;

import dev.thorfiles.fs.Can;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.fs.Stop;

import java.io.Closeable;
import java.io.IOException;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.DoubleConsumer;

/** All that the page about an app shows. Reading it takes a moment, so that happens once and away from the screen. */
final class Facts implements Closeable {
    private static final int VERSION = 0x0101021c, ICON = 96, PLAIN = 4 << 20;
    /** Not worth a question before they are read over a network. */
    private static final long NEAR = 8_000_000;

    /** How it stands to the app with the same name on this device. */
    enum State { NEW, UPDATE, SAME, OLDER }

    final Bundle bundle;
    final Device device;
    final Fit fit;
    final Apk apk;
    final String label, version;
    /** Null if it has none that can be drawn. */
    final Bitmap icon;
    /** Who says to have signed it. Nothing is checked yet. */
    final Signature signature;
    /** The same app as it is on this device now, or null. */
    PackageInfo installed;
    List<X509Certificate> owners;
    Grants grants;
    State state;
    /** What the app needs and this device doesn't have, such as "android.hardware.camera". */
    final List<String> lacks = new ArrayList<>();
    private final Map<Bundle.Part, Signature> checked = new HashMap<>();
    /** The permissions that Android itself finds in the package, if it can read it where it is. */
    private final String[] seen;
    /** Whether the parts are those of an installed app. */
    private final boolean real;

    private Facts(Bundle b, Device d, ApplicationInfo real, Stop stop) throws IOException {
        bundle = b;
        device = d;
        apk = b.base().apk;
        fit = new Fit(b, d);
        List<ApkFile> files = new ArrayList<>();
        try {
            files.add(b.base().open(stop));
            signature = Signature.look(files.get(0), d.sdk);
            for (Fit.Line l : fit.lines) {
                if (l.on && l.of.isEmpty() && (l.kind == Fit.Kind.DENSITY || l.kind == Fit.Kind.LANGUAGE)) files.add(l.part.open(stop));
            }
            Looks looks = new Looks(files, d.want());
            // Android's own reader sees the same as this one, and maybe more. It is made for good packages, so it gets only what could be read here.
            seen = real == null && looks.whole && files.get(0).length(Apk.MANIFEST) <= PLAIN ? Phone.asked(b.base().spot.source.file(b.base().spot.path)) : new String[0];
            String name = real != null ? Phone.name(real) : looks.text(apk.label), v = apk.version.isEmpty() ? looks.text(apk.manifest.android(VERSION)) : Looks.plain(apk.version);
            label = name.isEmpty() ? apk.id : name;
            version = v.isEmpty() ? Long.toString(apk.code) : v;
            int size = Math.round(ICON * d.density / (float) DisplayMetrics.DENSITY_DEFAULT);
            icon = real != null ? Phone.icon(real, size) : Drawing.icon(looks, apk.icon, size);
        } finally {
            for (ApkFile f : files) f.close();
        }
        for (String f : apk.features) if (!Phone.apps().hasSystemFeature(f)) lacks.add(Looks.plain(f));
        String twin = b.extras.isEmpty() ? null : Phone.twin(apk.id);
        if (twin != null) {
            b.extras.clear();
            b.notes.add("Its large files are left out. They would end up in the folder of another app, “" + twin + "”: the names differ only in large and small letters, and the storage takes them for the same.");
        }
        boolean unclear = false;
        for (Bundle.Part p : b.parts) unclear |= p.apk != null && p.apk.unclear;
        if (unclear && b.parts.size() > 1) b.notes.add("It tells Android in an unusual way who may use some of its services. So this page may not show everything that it can become in Android's settings.");
        this.real = real != null;
        again();
    }

    static Facts read(Spot file, List<FileItem> around, Stop stop) throws IOException {
        Device d = Phone.device();
        return of(Bundle.open(file, around, d, stop), d, null, stop);
    }

    /**
     * Takes the bundle over, also if this fails.
     *
     * @param real what Android knows about it if the parts are those of an installed app, or null
     */
    static Facts of(Bundle b, Device d, ApplicationInfo real, Stop stop) throws IOException {
        try {
            return new Facts(b, d, real, stop);
        } catch (IOException | RuntimeException | Error e) {
            b.close();
            throw e;
        }
    }

    /** Everybody who signed it or had a key before the ones who did, as far as that is known by now. */
    private List<X509Certificate> makers() {
        Signature s = signed();
        List<X509Certificate> all = new ArrayList<>(signature.signers);
        all.addAll(s.signers);
        all.addAll(s.earlier);
        return all;
    }

    /** Whether the check has shown a key with which Android may allow more. */
    boolean stale() {
        return !grants.makers.containsAll(makers());
    }

    /** Asks Android again what is installed now. */
    void again() {
        installed = Phone.installed(apk.id);
        owners = installed == null ? new ArrayList<>() : Phone.signers(installed);
        Set<String> guards = new HashSet<>();
        for (Bundle.Part p : bundle.parts) if (p.apk != null) guards.addAll(p.apk.guards);
        boolean known = real && installed != null && installed.requestedPermissions != null;
        grants = new Grants(apk, guards, makers(), installed, known ? installed.requestedPermissions : seen, device.sdk);
        long code = installed == null ? 0 : installed.getLongVersionCode();
        state = installed == null ? State.NEW : apk.code > code ? State.UPDATE : apk.code == code ? State.SAME : State.OLDER;
    }

    /** Whether the version on the device came with Android. Such an app can be updated, but never goes away. */
    boolean system() {
        return installed != null && Phone.isSystem(installed.applicationInfo);
    }

    /** Whether the check is done without asking. Over a network all of the file would have to come first. */
    boolean near() {
        return !bundle.base().spot.source.can().contains(Can.FAR) || fit.size() < NEAR;
    }

    // The signature.

    /** What is known about the parts that are chosen now. Not {@link Signature#checked} as long as one of them wasn't read. */
    synchronized Signature signed() {
        Signature base = checked.get(bundle.base());
        if (base == null) return signature;
        if (base.fault != null) return base;
        boolean all = true;
        for (Bundle.Part p : fit.chosen()) {
            Signature s = checked.get(p);
            all &= s != null;
            if (s == null || p == bundle.base()) continue;
            if (s.fault != null) return Signature.wrong("“" + p.name + "”: " + s.fault, s.detail);
            if (!s.signers.equals(base.signers)) return Signature.wrong("Its parts were signed by different people. Android won't install it.", p.name);
        }
        return all ? base : signature;
    }

    /** Reads what is chosen and not checked yet. */
    void check(DoubleConsumer way, Stop stop) throws IOException {
        List<Bundle.Part> parts = new ArrayList<>();
        long all = 0;
        synchronized (this) {
            for (Bundle.Part p : fit.chosen()) {
                if (checked.containsKey(p)) continue;
                parts.add(p);
                all += p.size;
            }
        }
        long done = 0;
        for (Bundle.Part p : parts) {
            long before = done, sum = Math.max(1, all);
            Signature s;
            try (ApkFile f = p.open(stop)) {
                s = Signature.check(f, device.sdk, n -> way.accept((before + Math.min(n, p.size)) / (double) sum));
            } catch (SourceException e) {
                if (e.kind != SourceException.Kind.DAMAGED) throw e;
                s = Signature.wrong("It is damaged. Android won't install it.", e.getMessage());
            }
            synchronized (this) {
                checked.put(p, s);
            }
            done += p.size;
        }
    }

    /** Whether it comes from the same people as the one on the device. Only then can it take its place. */
    boolean related() {
        return installed == null || signed().follows(owners);
    }

    @Override
    public void close() throws IOException {
        bundle.close();
    }

    static boolean canInstall() {
        return Phone.apps().canRequestPackageInstalls();
    }

    static String version(PackageInfo p) {
        return p.versionName == null || p.versionName.isEmpty() ? Long.toString(p.getLongVersionCode()) : Looks.plain(p.versionName);
    }
}
