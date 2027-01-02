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

    /** What installed it, such as "Play Store", or null if nobody knows. */
    static String installer(String id) {
        try {
            String by = apps().getInstallSourceInfo(id).getInstallingPackageName();
            return by == null ? null : Looks.plain(apps().getApplicationInfo(by, 0).loadLabel(apps()).toString());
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
