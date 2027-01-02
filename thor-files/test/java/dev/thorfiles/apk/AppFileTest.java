package dev.thorfiles.apk;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Stop;

import java.io.File;
import java.io.IOException;
import java.nio.channels.SeekableByteChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** An installed app as one file, and whether everything in it can be found again. */
public final class AppFileTest {
    private static final String ID = "com.example.garden";
    private static final long TIME = 1_700_000_000_000L;
    private static final String[] SPLITS = {"config.arm64_v8a", "config.xxhdpi", "config.de", "levels"};
    private static final Device THOR = BundleTest.device(33, 420, "arm64-v8a,armeabi-v7a", "de-DE");

    private static File put(File folder, String name, byte[] b) throws IOException {
        File f = new File(folder, name);
        Files.write(f.toPath(), b);
        return f;
    }

    /** The files as Android keeps them. */
    private static List<File> parts(String... splits) throws IOException {
        File folder = Check.folder();
        List<File> all = new ArrayList<>();
        all.add(put(folder, "base.apk", BundleTest.part(ID, 1204, null)));
        for (String s : splits) all.add(put(folder, "split_" + s + ".apk", BundleTest.part(ID, 1204, s)));
        return all;
    }

    private static AppFile app(String label, String version, List<File> parts, File... large) {
        return new AppFile(ID, label, version, 1204, TIME, false, false, parts, Arrays.asList(large));
    }

    private static byte[] all(AppFile a) throws IOException {
        try (SeekableByteChannel c = a.open(Stop.NEVER)) {
            Check.same(a.size, c.size());
            return PackingTest.read(c, 1 << 16);
        }
    }

    private static void same(List<File> parts, Bundle b) throws IOException {
        Map<String, byte[]> wanted = new TreeMap<>(), got = new TreeMap<>();
        for (int i = 0; i < parts.size(); i++) wanted.put(i == 0 ? "" : parts.get(i).getName().replaceAll("^split_|\\.apk$", ""), Files.readAllBytes(parts.get(i).toPath()));
        for (Bundle.Part p : b.parts) {
            try (SeekableByteChannel c = p.spot.source.open(p.spot.path, Stop.NEVER)) {
                got.put(p.apk.part == null ? "" : p.apk.part, PackingTest.read(c, 1 << 16));
            }
        }
        Check.same(wanted.keySet(), got.keySet());
        for (String s : wanted.keySet()) Check.same(wanted.get(s), got.get(s), "the part “" + s + "”");
    }

    @Test
    public void oneFileStaysAsItIs() throws IOException {
        List<File> parts = parts();
        AppFile a = app("Pixel Garden", "1.2.4", parts);
        Check.same("Pixel Garden 1.2.4.apk", a.name(false));
        Check.same(parts.get(0), a.one());
        Check.same(Files.readAllBytes(parts.get(0).toPath()), all(a));
    }

    @Test
    public void allPartsInOneFile() throws IOException {
        List<File> parts = parts(SPLITS);
        AppFile a = app("Pixel Garden", "1.2.4", parts);
        Check.same("Pixel Garden 1.2.4.apks", a.name(false));
        Check.same(null, a.one());
        try (Bundle b = BundleTest.open(all(a), a.name(false), THOR)) {
            same(parts, b);
            Check.same(List.of(), b.notes);
            Fit f = new Fit(b, THOR);
            Check.same(List.of(), f.faults());
            Check.same("app config.arm64_v8a config.de config.xxhdpi levels", BundleTest.chosen(f));
        }
    }

    /** Large files that only lie beside the app. Its name has signs in it that mean something in the list of the files. */
    @Test
    public void largeFiles() throws IOException {
        List<File> parts = parts(SPLITS);
        File folder = Check.folder(), main = put(folder, "main.1204." + ID + ".obb", new byte[100_000]), odd = put(folder, "more levels für später.obb", new byte[] {1, 2, 3});
        AppFile a = app("Pixel \"Garden\" \\ 2\n\u0001", "1.2.4", parts, main, odd);
        Check.same("Pixel -Garden- - 2 1.2.4.xapk", a.name(false));
        try (Bundle b = BundleTest.open(all(a), "a.xapk", THOR)) {
            same(parts, b);
            Check.same(List.of(), b.notes);
            Check.same(2, b.extras.size());
            for (int i = 0; i < 2; i++) {
                Check.same("/Android/obb/" + ID + "/" + (i == 0 ? main : odd).getName(), b.extras.get(i).path);
                try (SeekableByteChannel c = b.extras.get(i).spot.source.open(b.extras.get(i).spot.path, Stop.NEVER)) {
                    Check.same(Files.readAllBytes((i == 0 ? main : odd).toPath()), PackingTest.read(c, 1 << 16));
                }
            }
        }
        // One part and large files: the single .apk isn't all.
        AppFile one = app("Pixel Garden", "1.2.4", parts(), main);
        Check.same("Pixel Garden 1.2.4.xapk", one.name(false));
        try (Bundle b = BundleTest.open(all(one), "a.xapk", THOR)) {
            Check.same(1, b.parts.size());
            Check.same(1, b.extras.size());
        }
    }

    /** Names come from the app, and have to be fine as the name of a file. */
    @Test
    public void names() throws IOException {
        List<File> parts = parts();
        Check.same("Notes- \u00e0 la carte 2-1 (com.example.garden).apk", app("Notes: à la carte", "2/1", parts).name(true));
        Check.same("com.example.garden 1.apk", app("", "1", parts).name(false));
        Check.same("config 1.apk", app("../..config", "1", parts).name(false).replaceAll("^[-. ]+", ""));
        for (String label : new String[] {"x".repeat(500), "ゲーム".repeat(100), "\uD83C\uDF31".repeat(200)}) {
            for (boolean id : new boolean[] {false, true}) {
                String n = app(label, "1.0", parts).name(id);
                int size = n.getBytes(StandardCharsets.UTF_8).length;
                Check.that(size > 180 && size < 220, size + " bytes");
                Check.that(n.endsWith(id ? " (com.example.garden).apk" : ".apk"), n);
                Check.same(n, new String(n.getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8), "no half letter");
            }
        }
        for (String label : new String[] {"/", "..", ".", "a/../b", ".hidden", "a\u0000b", "a\nb", "\u202Egpj.exe", "CON?*<>|"}) {
            String n = app(label, "", parts).name(false);
            Check.that(!n.startsWith(".") && !n.contains("/") && n.chars().allMatch(c -> c >= 32 && c != 0x202E && "\\:*?\"<>|".indexOf(c) < 0), "“" + label + "” is called “" + n + "”");
        }
    }

    /** Somebody can uninstall it while it is being copied. */
    @Test
    public void uninstalledInTheMeantime() throws IOException {
        List<File> parts = parts(SPLITS);
        AppFile a = app("Pixel Garden", "1.2.4", parts);
        Files.delete(parts.get(2).toPath());
        Check.fails(SourceException.Kind.NOT_FOUND, () -> all(a));
    }
}
