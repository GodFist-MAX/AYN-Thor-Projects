package dev.thorfiles.apk;

import android.app.ActivityManager;
import android.app.AppOpsManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.SigningInfo;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Build;
import android.os.LocaleList;
import android.provider.Settings;
import android.util.DisplayMetrics;

import dev.thorfiles.app.Deck;

import java.io.ByteArrayInputStream;
import java.io.Closeable;
import java.io.File;
import java.security.cert.CertificateException;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

/** What Android knows about this device and the apps on it. */
final class Phone {
    private Phone() {
    }

    static PackageManager apps() {
        return Deck.context().getPackageManager();
    }

    static Device device() {
        List<String> languages = new ArrayList<>();
        LocaleList l = Resources.getSystem().getConfiguration().getLocales();
        for (int i = 0; i < l.size(); i++) languages.add(l.get(i).toLanguageTag());
        int gl = Deck.context().getSystemService(ActivityManager.class).getDeviceConfigurationInfo().reqGlEsVersion;
        Set<String> textures = new HashSet<>();
        textures.add("etc1_rgb8");
        // Each of these versions has to know the format.
        if (gl >= 0x30000) textures.add("etc2");
        if (gl >= 0x30002 || apps().hasSystemFeature(PackageManager.FEATURE_OPENGLES_EXTENSION_PACK)) textures.add("astc");
        return new Device(Build.VERSION.SDK_INT, Arrays.asList(Build.SUPPORTED_ABIS), DisplayMetrics.DENSITY_DEVICE_STABLE, languages, textures);
    }

    /** What this app itself is called. */
    static String us() {
        return Deck.context().getApplicationInfo().loadLabel(apps()).toString();
    }

    /** Tells when an app comes, goes or changes, and which one. On the main thread. */
    static Closeable onChange(Consumer<String> changed) {
        Context c = Deck.context();
        BroadcastReceiver r = new BroadcastReceiver() {
            @Override
            public void onReceive(Context c, Intent i) {
                if (i.getData() != null) changed.accept(i.getData().getSchemeSpecificPart());
            }
        };
        IntentFilter f = new IntentFilter(Intent.ACTION_PACKAGE_ADDED);
        f.addAction(Intent.ACTION_PACKAGE_REMOVED);
        f.addAction(Intent.ACTION_PACKAGE_REPLACED);
        f.addAction(Intent.ACTION_PACKAGE_CHANGED);
        f.addDataScheme("package");
        c.registerReceiver(r, f, Context.RECEIVER_NOT_EXPORTED);
        return () -> c.unregisterReceiver(r);
    }

    /** Null if there is no app with this name. */
    static PackageInfo installed(String id) {
        try {
            return apps().getPackageInfo(id, PackageManager.PackageInfoFlags.of(
                    PackageManager.GET_PERMISSIONS | PackageManager.GET_SIGNING_CERTIFICATES | PackageManager.GET_SERVICES | PackageManager.GET_RECEIVERS));
        } catch (PackageManager.NameNotFoundException e) {
            return null;
        }
    }

    static List<X509Certificate> signers(PackageInfo p) {
        List<X509Certificate> all = new ArrayList<>();
        SigningInfo s = p.signingInfo;
        if (s == null || s.getApkContentsSigners() == null) return all;
        try {
            CertificateFactory f = CertificateFactory.getInstance("X.509");
            for (android.content.pm.Signature c : s.getApkContentsSigners()) all.add((X509Certificate) f.generateCertificate(new ByteArrayInputStream(c.toByteArray())));
        } catch (CertificateException e) {
            all.clear();
        }
        return all;
    }

    /** Whether one of these has signed that app. Android then trusts both in the same way. */
    static boolean signedBy(String id, List<X509Certificate> signers) {
        try {
            for (X509Certificate c : signers) if (apps().hasSigningCertificate(id, c.getEncoded(), PackageManager.CERT_INPUT_RAW_X509)) return true;
        } catch (CertificateException e) {
            // Then it can't be one that Android knows.
        }
        return false;
    }

    /** The permissions that Android's own reader finds in this package. Empty if it can't read it. */
    static String[] asked(File apk) {
        PackageInfo p = null;
        try {
            p = apk == null ? null : apps().getPackageArchiveInfo(apk.getPath(), PackageManager.PackageInfoFlags.of(PackageManager.GET_PERMISSIONS));
        } catch (RuntimeException | OutOfMemoryError e) {
            // Then nobody can compare.
        }
        return p == null || p.requestedPermissions == null ? new String[0] : p.requestedPermissions;
    }

    /** The installed apps that share all that they may do under one of these names. */
    static List<PackageInfo> sharing(Set<String> names) {
        List<PackageInfo> some = new ArrayList<>();
        if (names.isEmpty()) return some;
        for (PackageInfo p : apps().getInstalledPackages(PackageManager.PackageInfoFlags.of(PackageManager.GET_PERMISSIONS))) {
            if (p.applicationInfo != null && names.contains(p.sharedUserId)) some.add(p);
        }
        return some;
    }

    /** An installed app whose name differs from this one only in large and small letters, or null. The storage can't tell their folders apart. */
    static String twin(String id) {
        for (ApplicationInfo a : apps().getInstalledApplications(PackageManager.ApplicationInfoFlags.of(0))) {
            if (a.packageName.equalsIgnoreCase(id) && !a.packageName.equals(id)) return a.packageName;
        }
        return null;
    }

    static boolean isSystem(ApplicationInfo a) {
        return (a.flags & ApplicationInfo.FLAG_SYSTEM) != 0;
    }

    /** Whether an app that came with the device was updated since. */
    static boolean isUpdated(ApplicationInfo a) {
        return (a.flags & ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0;
    }

    static Bitmap icon(ApplicationInfo a, int size) {
        return Drawing.draw(a.loadUnbadgedIcon(apps()), size);
    }

    static String name(ApplicationInfo a) {
        return Looks.plain(a.loadLabel(apps()).toString());
    }

    /** What an app is called, or what Android knows it by if it isn't there. */
    static String name(String id) {
        try {
            return name(apps().getApplicationInfo(id, 0));
        } catch (PackageManager.NameNotFoundException e) {
            return id;
        }
    }

    /** What installed it, such as "Play Store", or null if nobody knows. */
    static String installer(String id) {
        try {
            String by = apps().getInstallSourceInfo(id).getInstallingPackageName();
            return by == null ? null : name(apps().getApplicationInfo(by, 0));
        } catch (PackageManager.NameNotFoundException e) {
            return null;
        }
    }

    /** Whether the app has this permission now. Some of them are switches in Android's settings. */
    static boolean has(PackageInfo p, String permission, boolean granted) {
        String op = AppOpsManager.permissionToOp(permission);
        if (op == null) return granted;
        int mode = Deck.context().getSystemService(AppOpsManager.class).unsafeCheckOpNoThrow(op, p.applicationInfo.uid, p.packageName);
        return mode == AppOpsManager.MODE_DEFAULT ? granted : mode == AppOpsManager.MODE_ALLOWED || mode == AppOpsManager.MODE_FOREGROUND;
    }

    /** What starts it, or null if it has no icon. */
    static Intent start(String id) {
        return apps().getLaunchIntentForPackage(id);
    }

    /** Android's page about an app. */
    static Intent page(String id) {
        return new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + id));
    }
}
