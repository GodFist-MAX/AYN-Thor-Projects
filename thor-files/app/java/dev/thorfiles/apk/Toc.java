package dev.thorfiles.apk;

import dev.thorfiles.fs.SourceException;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** The list in an .apks file that says for which devices each set of parts was made. Google's bundletool writes it. */
final class Toc {
    private static final String[] PROCESSORS = {"", "armeabi", "armeabi-v7a", "arm64-v8a", "x86", "x86_64", "mips", "mips64", "riscv64"};
    private static final int[] DENSITIES = {0, 0xFFFF, 120, 160, 213, 240, 320, 480, 640};
    private static final String[] DELIVERIES = {null, "install-time", "on-demand", "fast-follow"};

    /** A set of parts that makes a whole app. */
    private static final class Variant {
        int min = 1, density;
        final List<String> processors = new ArrayList<>();
        /** It needs a part of Android that few devices have. */
        boolean special;
        final Map<String, String> parts = new LinkedHashMap<>();
    }

    private final List<Variant> variants = new ArrayList<>();
    private final Map<String, String> assets = new LinkedHashMap<>();
    /** How many parts it lists. */
    final int all;

    Toc(byte[] file) throws SourceException {
        Proto top = new Proto(new Raw(file));
        int count = 0;
        for (Proto v : top.all(1)) {
            Variant a = new Variant();
            Proto t = v.one(1);
            a.min = Math.max(1, min(t.one(1)));
            for (Proto p : t.one(2).all(1)) a.processors.add(PROCESSORS[known(p.number(1), PROCESSORS.length)]);
            for (Proto p : t.one(3).all(1)) a.density = p.has(2) ? (int) p.number(2) : DENSITIES[known(p.number(1), DENSITIES.length)];
            a.special = t.one(6).number(1) != 0;
            for (Proto set : v.all(2)) {
                String delivery = DELIVERIES[known(set.one(1).number(6), DELIVERIES.length)];
                for (Proto p : set.all(2)) {
                    // Field 3 is for parts, 4 for an app in one piece. The others are for trying out and for the makers of devices.
                    if (p.has(3) || p.has(4)) a.parts.put(p.text(2), delivery);
                    count++;
                }
            }
            if (!a.parts.isEmpty()) variants.add(a);
        }
        for (Proto set : top.all(3)) {
            String delivery = DELIVERIES[known(set.one(1).number(4), DELIVERIES.length)];
            for (Proto p : set.all(2)) {
                assets.put(p.text(2), delivery);
                count++;
            }
        }
        all = count;
    }

    private static int known(long n, int end) {
        return n < 0 || n >= end ? 0 : (int) n;
    }

    private static int min(Proto versions) throws SourceException {
        int least = 0;
        for (Proto v : versions.all(1)) least = Math.max(least, (int) v.one(1).number(1));
        return least;
    }

    /** The paths of the parts for this device and when each one is wanted, or null if there are none. */
    Map<String, String> parts(Device d) {
        Variant best = null;
        for (Variant v : variants) if (rank(v, d) >= 0 && (best == null || beats(v, best, d))) best = v;
        if (best == null) return null;
        Map<String, String> all = new LinkedHashMap<>(best.parts);
        all.putAll(assets);
        return all;
    }

    /** The place of its processor in the device's list, or -1 if it isn't for the device. */
    private static int rank(Variant v, Device d) {
        if (v.min > d.sdk) return -1;
        if (v.processors.isEmpty()) return 0;
        for (String p : v.processors) if (d.processors.contains(p)) return d.processors.indexOf(p);
        return -1;
    }

    private static boolean beats(Variant a, Variant b, Device d) {
        if (a.special != b.special) return b.special;
        if (a.min != b.min) return a.min > b.min;
        int x = rank(a, d), y = rank(b, d);
        return x != y ? x < y : a.density != b.density && Config.density(a.density, b.density, d.density);
    }
}
