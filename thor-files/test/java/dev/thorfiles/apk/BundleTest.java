package dev.thorfiles.apk;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.archive.MadeZip;
import dev.thorfiles.archive.MemorySource;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Sources;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.fs.Stop;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/** Apps that come as several files, and which of those fit a device. */
public final class BundleTest {
    private static final String ID = "com.example.garden", OBB = "Android/obb/" + ID + "/main.1204." + ID + ".obb";
    private static final String[] SPLITS = {"config.arm64_v8a", "config.armeabi_v7a", "config.x86_64", "config.de", "config.ja", "config.mdpi", "config.xhdpi", "config.xxhdpi", "levels", "levels.config.de",
            "levels.config.xhdpi"};

    static Device device(int sdk, int density, String processors, String... languages) {
        return new Device(sdk, Arrays.asList(processors.split(",")), density, Arrays.asList(languages), Set.of("astc", "etc2", "etc1_rgb8"));
    }

    private static final Device THOR = device(33, 420, "arm64-v8a,armeabi-v7a,armeabi", "de-DE", "en-US");

    static byte[] part(String id, int code, String split) {
        MadeApk.Tag m = MadeApk.manifest(id, code, split).add(MadeApk.sdk(24, 34));
        if (split != null && !split.contains("config.")) m = MadeApk.manifest(id, code, split, "android:isFeatureSplit", true).add(MadeApk.sdk(24, 34));
        if (split != null && split.contains(".config.")) m = MadeApk.manifest(id, code, split, "configForSplit", split.substring(0, split.indexOf('.'))).add(MadeApk.sdk(24, 34));
        return MadeApk.apk(m, "res/made-for-" + split);
    }

    /** All of the app's parts, under the names that the kind of file has for them. */
    private static MadeZip all(String before, String main) {
        MadeZip z = new MadeZip().file(main, part(ID, 1204, null));
        for (String s : SPLITS) z.file(before + s + ".apk", part(ID, 1204, s));
        return z;
    }

    static Bundle open(byte[] file, String name, Device d) throws IOException {
        MemorySource s = new MemorySource();
        s.files.put("/" + name, file);
        return Bundle.open(spot(s, "/" + name), List.of(), d, Stop.NEVER);
    }

    /** Whoever holds a source has to find it. */
    private static Spot spot(MemorySource s, String path) {
        Sources.put(s);
        return new Spot(s, path);
    }

    static String chosen(Fit f) {
        Set<String> all = new TreeSet<>();
        for (Bundle.Part p : f.chosen()) all.add(p.apk.part == null ? "app" : p.apk.part);
        return String.join(" ", all);
    }

    private static String notes(Bundle b) {
        return String.join(" | ", b.notes);
    }

    @Test
    public void apksAsGoogleMakesThem() throws IOException {
        byte[] list = ApkTest.sample("garden.toc");
        Toc toc = new Toc(list);
        // Everything that the list can ask for, so that the choice is up to the list.
        Set<String> paths = new TreeSet<>();
        for (int sdk : new int[] {21, 24, 29, 32, 33, 36}) for (int dpi : new int[] {120, 320, 640}) {
            var parts = toc.parts(device(sdk, dpi, "arm64-v8a", "en"));
            if (parts != null) paths.addAll(parts.keySet());
        }
        Check.same(toc.all, paths.size());
        MadeZip z = new MadeZip().file("toc.pb", list);
        for (String p : paths) {
            String name = p.substring(p.indexOf('/') + 1, p.length() - 4).replaceAll("_[23]$", ""), module = name.substring(0, name.indexOf('-')), what = name.substring(module.length() + 1);
            String split = what.equals("master") ? module.equals("base") ? null : module : (module.equals("base") ? "" : module + ".") + "config." + what;
            z.file(p, part(ID, 1204, split));
        }
        try (Bundle b = open(z.bytes(), "garden.apks", device(33, 320, "arm64-v8a,armeabi-v7a", "en-US", "ja-JP"))) {
            Check.same("splits/base-master_2.apk", b.base().spot.path.substring(1));
            Check.same("app config.arm64_v8a config.ja config.xhdpi levels", chosen(new Fit(b, device(33, 320, "arm64-v8a,armeabi-v7a", "en-US", "ja-JP"))));
            Check.same("", notes(b));
            Check.that(b.others() > 10 && b.parts.size() + b.others() == toc.all, b.others() + " files for other versions of Android");
            for (Bundle.Part p : b.parts) if ("levels".equals(p.apk.part)) Check.same("on-demand", p.delivery);
        }
        try (Bundle b = open(z.bytes(), "garden.apks", device(26, 320, "arm64-v8a", "en-US"))) {
            Check.same("splits/base-master.apk", b.base().spot.path.substring(1));
        }
        // The list can name files that aren't there, and be damaged.
        try (Bundle b = open(new MadeZip().file("toc.pb", list).file("splits/base-master_2.apk", part(ID, 1204, null)).bytes(), "garden.apks", device(33, 320, "arm64-v8a", "en-US"))) {
            Check.that(notes(b).contains("parts that should be in this file are missing"), notes(b));
        }
        try (Bundle b = open(all("", "base.apk").file("toc.pb", new byte[] {10, 120, 1}).bytes(), "garden.apks", THOR)) {
            Check.that(notes(b).contains("is damaged"), notes(b));
            Check.same(1 + SPLITS.length, b.parts.size());
        }
    }

    @Test
    public void xapk() throws IOException {
        String json = "{\"xapk_version\":2,\"package_name\":\"com.example.other\",\"name\":\"Something else\",\"expansions\":[{\"file\":\"" + OBB + "\",\"install_location\":\"EXTERNAL_STORAGE\",\"install_path\":\""
                + OBB + "\"},{\"file\":\"patch\",\"install_path\":\"Android/obb/" + ID + "/patch.obb\"},{\"file\":\"gone\",\"install_path\":\"Android/obb/" + ID + "/gone.obb\"}]}";
        byte[] file = all("", ID + ".apk").file("manifest.json", json).file("icon.png", "x").file(OBB, "levels").file("patch", "more").bytes();
        try (Bundle b = open(file, "Garden.xapk", THOR)) {
            Check.same(ID, b.base().apk.id);
            Check.same("app config.arm64_v8a config.de config.xxhdpi levels levels.config.de levels.config.xhdpi", chosen(new Fit(b, THOR)));
            Check.same(2, b.extras.size());
            Check.same("/" + OBB, b.extras.get(0).path);
            Check.same("/Android/obb/" + ID + "/patch.obb", b.extras.get(1).path);
            Check.same(6L, b.extras.get(0).size);
            Check.same("A file that belongs to this app is missing.", notes(b));
        }
    }

    /** Files that would go into the folder of another app, or out of Android's folders altogether. */
    @Test
    public void xapkThatReachesForOtherApps() throws IOException {
        StringBuilder json = new StringBuilder("{\"expansions\":[");
        String[] to = {"Android/obb/com.example.bank/main.obb", "Android/obb/" + ID + "/../com.example.bank/a", "Android/data/com.example.bank/files/a", "Download/a.apk", "/Android/obb/" + ID + "x/a",
                "../../data/local/tmp/a", "Android/obb/" + ID, "Android/obb/" + ID + "/"};
        for (String s : to) json.append("{\"file\":\"x\",\"install_path\":\"").append(s).append("\"},");
        byte[] file = all("", "base.apk").file("manifest.json", json.append("{\"file\":\"x\",\"install_path\":\"Android/obb/" + ID + "/fine.obb\"}]}").toString()).file("x", "x")
                .file("Android/obb/com.example.bank/b.obb", "x").file("Android/media/a", "x").bytes();
        try (Bundle b = open(file, "a.xapk", THOR)) {
            List<String> paths = new ArrayList<>();
            for (Bundle.Extra e : b.extras) paths.add(e.path);
            Check.same(List.of("/Android/obb/" + ID + "/fine.obb"), paths);
            Check.that(notes(b).contains("left out"), notes(b));
        }
    }

    @Test
    public void apkm() throws IOException {
        byte[] file = all("split_", "base.apk").file("info.json", "{\"apkm_version\":5}").file("icon.png", "x").bytes();
        try (Bundle b = open(file, "garden.apkm", THOR)) {
            Check.same("app config.arm64_v8a config.de config.xxhdpi levels levels.config.de levels.config.xhdpi", chosen(new Fit(b, THOR)));
            Check.same("", notes(b));
        }
        // Until 2021 they were encrypted for one single app.
        try {
            open("made for one app only, and nobody else can read it".getBytes("US-ASCII"), "old.apkm", THOR).close();
            Check.that(false, "an old one can't be read");
        } catch (SourceException e) {
            Check.that(e.getMessage().contains("APKMirror"), e.getMessage());
        }
    }

    @Test
    public void partsInAFolder() throws IOException {
        MemorySource s = new MemorySource();
        s.files.put("/base.apk", part(ID, 1204, null));
        for (String split : SPLITS) s.files.put("/split_" + split + ".apk", part(ID, 1204, split));
        s.files.put("/split_config.de (1).apk", part(ID, 1204, "config.de"));
        s.files.put("/split_config.fr.apk", part(ID, 1100, "config.fr"));
        s.files.put("/other.apk", part("com.example.other", 1204, null));
        s.files.put("/broken.apk", new byte[100]);
        s.files.put("/notes.txt", new byte[100]);
        List<FileItem> around = new ArrayList<>();
        s.list("/", around::add, Stop.NEVER);
        try (Bundle b = Bundle.open(spot(s, "/split_config.de.apk"), around, THOR, Stop.NEVER)) {
            Check.same("/base.apk", b.base().spot.path);
            Check.same(1 + SPLITS.length, b.parts.size());
            Check.same("app config.arm64_v8a config.de config.xxhdpi levels levels.config.de levels.config.xhdpi", chosen(new Fit(b, THOR)));
        }
        // Without a list of what lies beside it, it looks for itself.
        try (Bundle b = Bundle.open(spot(s, "/base.apk"), null, THOR, Stop.NEVER)) {
            Check.same(1 + SPLITS.length, b.parts.size());
        }
        // Any other app doesn't look around as long as it doesn't say that it needs more.
        s.files.put("/garden.apk", part(ID, 1204, null));
        try (Bundle b = Bundle.open(spot(s, "/garden.apk"), null, THOR, Stop.NEVER)) {
            Check.same(1, b.parts.size());
        }
        s.files.put("/garden.apk", MadeApk.apk(MadeApk.manifest(ID, 1204, null, "android:requiredSplitTypes", "base__abi").add(MadeApk.sdk(24, 34))));
        try (Bundle b = Bundle.open(spot(s, "/garden.apk"), around, THOR, Stop.NEVER)) {
            Check.same("/garden.apk", b.base().spot.path);
            Check.same(1 + SPLITS.length, b.parts.size());
        }
        s.files.remove("/garden.apk");
        s.files.remove("/base.apk");
        around.clear();
        s.list("/", around::add, Stop.NEVER);
        try (Bundle b = Bundle.open(spot(s, "/split_config.de.apk"), around, THOR, Stop.NEVER)) {
            Check.that(new Fit(b, THOR).faults().get(0).contains("only a part of an app"), new Fit(b, THOR).faults().toString());
        }
        Check.same(0, s.open.get());
    }

    @Test
    public void partsThatDoNotBelongTogether() throws IOException {
        byte[] file = all("", "base.apk").file("config.fr.apk", part(ID, 1100, "config.fr")).file("config.es.apk", part("com.example.other", 1204, "config.es")).file("second.apk", part(ID, 1000, null))
                .file("damaged.apk", "PK\3\4 and nothing else").bytes();
        try (Bundle b = open(file, "a.apks", THOR)) {
            Check.same(1204L, b.base().apk.code);
            Fit f = new Fit(b, THOR);
            StringBuilder why = new StringBuilder();
            for (Fit.Line l : f.lines) if (l.kind == Fit.Kind.UNUSABLE) why.append(l.part.name).append(": ").append(l.why).append('\n');
            Check.same("config.fr.apk: Belongs to another version, 1100\nconfig.es.apk: Belongs to another app, com.example.other\nsecond.apk: A second main part. An app has only one\n"
                    + "damaged.apk: This isn't an app package, or only the start of one.\n", why.toString());
            Check.that(!chosen(f).contains("fr") && !chosen(f).contains("es"), chosen(f));
            Check.same(List.of(), f.faults());
        }
        Check.fails(SourceException.Kind.UNSUPPORTED, () -> open(new MadeZip().file("readme.txt", "x").bytes(), "a.xapk", THOR).close());
        Check.fails(SourceException.Kind.DAMAGED, () -> open(new MadeZip().file("a.apk", new byte[50]).bytes(), "a.xapk", THOR).close());
        Check.fails(SourceException.Kind.DAMAGED, () -> open(new byte[0], "a.apk", THOR).close());
    }

    /** An .apk that is packed inside of another one's extra files isn't a part of it, and an .apk isn't opened as if it held several. */
    @Test
    public void oneApkStaysOne() throws IOException {
        byte[] inner = part("com.example.inner", 1, null);
        try (Bundle b = open(new MadeZip().file("AndroidManifest.xml", MadeApk.xml(MadeApk.manifest(ID, 5, null))).file("assets/inner.apk", inner).bytes(), "a.apk", THOR)) {
            Check.same(ID, b.base().apk.id);
            Check.same(1, b.parts.size());
            Check.that(!b.packed(), "one file");
        }
        try (Bundle b = open(all("", "base.apk").file("Android/obb/" + ID + "/inner.apk", inner).bytes(), "a.xapk", THOR)) {
            Check.same(1 + SPLITS.length, b.parts.size());
            Check.same(1, b.extras.size());
        }
    }

    @Test
    public void whatFits() throws IOException {
        byte[] file = all("", "base.apk").bytes();
        String[][] wanted = {
                {"arm64-v8a,armeabi-v7a", "160", "en-US", "app config.arm64_v8a config.mdpi levels levels.config.xhdpi"},
                {"armeabi-v7a", "320", "ja-JP,de-DE", "app config.armeabi_v7a config.de config.ja config.xhdpi levels levels.config.de levels.config.xhdpi"},
                {"x86_64,arm64-v8a", "200", "de", "app config.de config.x86_64 config.xhdpi levels levels.config.de levels.config.xhdpi"},
                {"x86", "640", "en", "app config.xxhdpi levels levels.config.xhdpi"},
        };
        for (String[] w : wanted) {
            Device d = device(33, Integer.parseInt(w[1]), w[0], w[2].split(","));
            try (Bundle b = open(file, "a.apks", d)) {
                Fit f = new Fit(b, d);
                Check.same(w[3], chosen(f));
                Check.same(w[0].equals("x86") ? "[It has no code for this device's processor (x86).]" : "[]", f.faults().toString());
                f.languages(true);
                Check.that(chosen(f).contains("config.ja") && chosen(f).contains("levels.config.de"), chosen(f));
                f.languages(false);
                Check.same(w[3], chosen(f));
            }
        }
    }

    /** What the user changes by hand can go wrong, and then it says how. */
    @Test
    public void faults() throws IOException {
        byte[] file = all("", "base.apk").bytes();
        try (Bundle b = open(file, "a.apks", THOR)) {
            Fit f = new Fit(b, THOR);
            for (String other : new String[] {"x86_64", "none"}) {
                for (Fit.Line l : f.lines) if (l.kind == Fit.Kind.PROCESSOR) l.on = l.what.equals(other);
                Check.same(List.of("It doesn't run without the part for this device's processor, and that isn't chosen."), f.faults());
            }
        }
        // The same with a file that has parts for the pictures and none for any processor.
        MadeApk.Tag both = MadeApk.manifest(ID, 1204, null, "android:requiredSplitTypes", "base__abi,base__density").add(MadeApk.sdk(24, 34));
        MadeApk.Tag pictures = MadeApk.manifest(ID, 1204, "config.xxhdpi", "android:splitTypes", "base__density").add(MadeApk.sdk(24, 34));
        byte[] none = new MadeZip().file("base.apk", MadeApk.apk(both)).file("split_config.xxhdpi.apk", MadeApk.apk(pictures)).file("split_config.de.apk", part(ID, 1204, "config.de")).bytes();
        try (Bundle b = open(none, "a.apkm", THOR)) {
            Fit f = new Fit(b, THOR);
            Check.same(List.of("It doesn't run without the part for its processor, and that isn't here."), f.faults());
            for (Fit.Line l : f.lines) if (l.kind == Fit.Kind.DENSITY) l.on = false;
            Check.that(f.faults().get(0).endsWith("isn't chosen."), f.faults().toString());
        }
        String[][] wrong = {
                {"34", "34", "", "It needs Android 14. This device has Android 13."},
                {"24", "34", "test", "This is a test version. Android only takes those from a computer."},
                {"24", "34", "needs", "This is only its main part. It doesn't run without the others, and they aren't here."},
                {"24", "34", "types", "It doesn't run without the part for its processor and the part with its pictures, and that isn't here."},
        };
        for (String[] w : wrong) {
            MadeApk.Tag m = w[2].equals("types") ? MadeApk.manifest(ID, 1, null, "android:requiredSplitTypes", "base__abi,base__density") : MadeApk.manifest(ID, 1, null);
            m.add(MadeApk.sdk(Integer.parseInt(w[0]), Integer.parseInt(w[1])));
            m.add(w[2].equals("test") ? new MadeApk.Tag("application", "android:testOnly", true) : w[2].equals("needs") ? new MadeApk.Tag("application", "android:isSplitRequired", true) : new MadeApk.Tag("application"));
            try (Bundle b = open(MadeApk.apk(m), "a.apk", THOR)) {
                Check.same(List.of(w[3]), new Fit(b, THOR).faults());
            }
        }
        Device newest = device(36, 420, "arm64-v8a", "en");
        try (Bundle b = open(MadeApk.apk(MadeApk.manifest(ID, 1, null).add(MadeApk.sdk(14, 22))), "a.apk", newest)) {
            Check.that(new Fit(b, newest).faults().get(0).contains("doesn't install apps this old"), "an old app on a new Android");
            Check.same(List.of(), new Fit(b, THOR).faults());
        }
        try (Bundle b = open(MadeApk.apk(MadeApk.manifest(ID, 1, null).add(MadeApk.sdk(24, 34)), "lib/x86/a.so"), "a.apk", THOR)) {
            Check.same(List.of("It has no code for this device's processor (arm64-v8a)."), new Fit(b, THOR).faults());
        }
    }

    /** The feature that needs another one. */
    @Test
    public void featuresThatNeedOthers() throws IOException {
        MadeApk.Tag needs = MadeApk.manifest(ID, 1204, "bonus", "android:isFeatureSplit", true).add(MadeApk.sdk(24, 34), new MadeApk.Tag("uses-split", "android:name", "levels"));
        try (Bundle b = open(all("", "base.apk").file("bonus.apk", MadeApk.apk(needs)).bytes(), "a.apks", THOR)) {
            Fit f = new Fit(b, THOR);
            Check.same(List.of(), f.faults());
            for (Fit.Line l : f.lines) if (l.what.equals("levels")) l.on = false;
            Check.same(List.of("“bonus” needs “levels” too."), f.faults());
        }
    }

    /** What is wrong with the archive is said too, because it can be the reason for what is wrong with the app. */
    @Test
    public void cutOff() throws IOException {
        byte[] file = all("", "base.apk").file("manifest.json", "{\"expansions\":[{\"file\":\"" + OBB + "\",\"install_path\":\"" + OBB + "\"}]}").file(OBB, new byte[50_000]).bytes();
        try (Bundle b = open(Arrays.copyOf(file, file.length - 30_000), "a.xapk", THOR)) {
            Check.same(1 + SPLITS.length, b.parts.size());
            Check.that(notes(b).contains("The end of this archive is missing"), notes(b));
        }
    }

    @Test
    public void serverThatGoesAway() throws IOException {
        MemorySource s = new MemorySource();
        s.files.put("/a.apks", all("", "base.apk").file(OBB, new byte[20 << 20]).file("last.txt", "x").bytes());
        Bundle b = Bundle.open(spot(s, "/a.apks"), List.of(), THOR, Stop.NEVER);
        s.offline = true;
        Check.fails(SourceException.Kind.OFFLINE, () -> middle(b.extras.get(0)));
        Check.fails(SourceException.Kind.OFFLINE, () -> Bundle.open(spot(s, "/a.apks"), List.of(), THOR, Stop.NEVER).close());
        s.offline = false;
        Check.same(1000, middle(b.extras.get(0)));
        b.close();
        Check.same(0, s.open.get());
    }

    private static int middle(Bundle.Extra e) throws IOException {
        try (SeekableByteChannel c = e.spot.source.open(e.spot.path, Stop.NEVER)) {
            return c.position(e.size / 2).read(ByteBuffer.allocate(1000));
        }
    }
}
