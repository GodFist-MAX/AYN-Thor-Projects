package dev.thorfiles.apk;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.fs.DeviceSource;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.Stop;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/** Compares what the reader of packages finds with what Android found in the same ones. Elsewhere there is nothing to compare with. */
public final class InstalledTest {
    private static final int WITH_PERMISSIONS = 0x1000;

    private static Object android() throws ReflectiveOperationException {
        if (!System.getProperty("java.vm.name", "").contains("Dalvik")) return null;
        Class<?> thread = Class.forName("android.app.ActivityThread");
        Object main = thread.getMethod("currentActivityThread").invoke(null);
        if (main == null) {
            Class<?> looper = Class.forName("android.os.Looper");
            if (looper.getMethod("myLooper").invoke(null) == null) looper.getMethod("prepare").invoke(null);
            main = thread.getMethod("systemMain").invoke(null);
        }
        Object context = thread.getMethod("getSystemContext").invoke(main);
        return context.getClass().getMethod("getPackageManager").invoke(context);
    }

    private static Object field(Object of, String name) throws ReflectiveOperationException {
        return of.getClass().getField(name).get(of);
    }

    private static Apk read(FileSource files, String path) throws IOException {
        try (ApkFile f = new ApkFile(files.open(path, Stop.NEVER), Stop.NEVER)) {
            return new Apk(f);
        }
    }

    @Test(seconds = 300)
    public void everyInstalledApp() throws Exception {
        Object apps = android();
        if (apps == null) return;
        int sdk = Class.forName("android.os.Build$VERSION").getField("SDK_INT").getInt(null), n = 0;
        List<String> wrong = new ArrayList<>();
        FileSource files = new DeviceSource("apps", "Apps", new File("/"), null);
        for (Object p : (List<?>) apps.getClass().getMethod("getInstalledPackages", int.class).invoke(apps, WITH_PERMISSIONS)) {
            Object app = field(p, "applicationInfo");
            String id = (String) field(p, "packageName"), path = (String) field(app, "sourceDir");
            if (!new File(path).canRead() || id.equals("android")) continue;
            Apk a = read(files, path);
            if (!a.id.equals(id)) continue;
            String[] asked = (String[]) field(p, "requestedPermissions");
            Map<String, String> mine = Wants.all(a, sdk, Wants.splits());
            TreeSet<String> missing = new TreeSet<>(Arrays.asList(asked == null ? new String[0] : asked)), more = new TreeSet<>(mine.keySet());
            more.removeAll(missing);
            missing.removeAll(mine.keySet());
            n++;
            if (!missing.isEmpty() || !more.isEmpty()) wrong.add(id + " for " + a.target + " misses " + missing + " and has " + more);
            if (a.target != (Integer) field(app, "targetSdkVersion")) wrong.add(id + " is for " + field(app, "targetSdkVersion") + ", not " + a.target);
        }
        Check.same("", String.join("\n", wrong));
        Check.that(n > 20, n + " apps");
    }
}
