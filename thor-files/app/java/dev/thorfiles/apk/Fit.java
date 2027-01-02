package dev.thorfiles.apk;

import dev.thorfiles.ui.Texts;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Chooses the parts of an app that fit a device, says why, and what would be wrong with another choice. */
final class Fit {
    enum Kind { MAIN, FEATURE, ASSETS, PROCESSOR, DENSITY, TEXTURES, LANGUAGE, OTHER, UNUSABLE }

    private static final int MOST_FAULTS = 100;
    private static final List<String> PROCESSORS = Arrays.asList("arm64-v8a", "armeabi-v7a", "armeabi", "x86_64", "x86", "mips64", "mips", "riscv64");
    private static final List<String> TEXTURES = Arrays.asList("astc", "etc2", "etc1_rgb8", "s3tc", "dxt1", "atc", "pvrtc", "latc", "paletted", "3dc");
    private static final Map<String, Integer> DENSITIES = new HashMap<>();

    static {
        DENSITIES.put("ldpi", 120);
        DENSITIES.put("mdpi", 160);
        DENSITIES.put("tvdpi", 213);
        DENSITIES.put("hdpi", 240);
        DENSITIES.put("xhdpi", 320);
        DENSITIES.put("xxhdpi", 480);
        DENSITIES.put("xxxhdpi", 640);
        DENSITIES.put("nodpi", Config.NO_DENSITY);
        DENSITIES.put("anydpi", Config.ANY_DENSITY);
    }

    /** A part and what it is for. */
    static final class Line {
        final Bundle.Part part;
        final Kind kind;
        /** What sets it apart from others of its kind: "arm64-v8a", "xhdpi", "de", the name of a feature. */
        final String what;
        /** The feature that it belongs to, or "" for the app itself. */
        final String of;
        boolean on;
        /** Whether it was chosen at first. */
        boolean fits;
        /** Why it is chosen, or why it isn't. */
        String why;

        private Line(Bundle.Part part, Kind kind, String what, String of) {
            this.part = part;
            this.kind = kind;
            this.what = what;
            this.of = of;
        }

        /** Whether the user can change the choice. */
        boolean free() {
            return kind != Kind.MAIN && kind != Kind.UNUSABLE;
        }
    }

    final List<Line> lines = new ArrayList<>();
    private final Map<String, Line> modules = new HashMap<>();
    private final Device device;
    private final Apk base;

    Fit(Bundle b, Device d) {
        device = d;
        base = b.base().apk;
        for (Bundle.Part p : b.parts) lines.add(line(p, p == b.base()));
        for (Line l : lines) if (l.kind == Kind.FEATURE || l.kind == Kind.ASSETS) modules.putIfAbsent(l.what, l);
        for (Line l : lines) {
            if (l.kind == Kind.FEATURE || l.kind == Kind.ASSETS) module(l);
            else if (l.kind == Kind.OTHER) other(l);
        }
        processors();
        Set<String> owners = new LinkedHashSet<>();
        for (Line l : lines) owners.add(l.of);
        for (String m : owners) {
            densities(m);
            textures(m);
        }
        languages();
        // What belongs to a feature that stays out isn't needed either.
        for (Line l : lines) {
            Line owner = l.of.isEmpty() || l.kind == Kind.FEATURE || l.kind == Kind.ASSETS ? null : module(l.of);
            if (owner != null && !owner.on && l.on) {
                l.on = false;
                l.why = "Belongs to “" + l.of + "”, which isn't chosen";
            }
            l.fits = l.on;
        }
    }

    private Line line(Bundle.Part p, boolean main) {
        Apk a = p.apk;
        if (main) {
            Line l = new Line(p, Kind.MAIN, "", "");
            l.on = true;
            l.why = a.part == null ? "Always needed" : "A part without its app";
            return l;
        }
        String wrong = a == null ? p.fault : !a.id.equals(base.id) ? "Belongs to another app, " + a.id : a.part == null ? "A second main part. An app has only one"
                : a.code != base.code ? "Belongs to another version, " + (a.version.isEmpty() ? a.code : a.version) : a.min > device.sdk ? "Needs " + Device.android(a.min) : null;
        if (wrong != null) {
            Line l = new Line(p, Kind.UNUSABLE, a == null || a.part == null ? "" : a.part, "");
            l.why = wrong;
            return l;
        }
        int i = a.part.startsWith("config.") ? 0 : a.part.lastIndexOf(".config.") + 1;
        boolean config = i > 0 || a.part.startsWith("config.");
        if (!config) return new Line(p, a.assets ? Kind.ASSETS : Kind.FEATURE, a.part, a.part);
        String of = a.partOf != null ? a.partOf : i > 0 ? a.part.substring(0, i - 1) : "", what = a.part.substring(i + 7);
        String low = what.toLowerCase(Locale.ROOT), processor = low.startsWith("x86") ? low : low.replace('_', '-');
        if (PROCESSORS.contains(processor)) return new Line(p, Kind.PROCESSOR, processor, of);
        if (DENSITIES.containsKey(low)) return new Line(p, Kind.DENSITY, low, of);
        if (TEXTURES.contains(low)) return new Line(p, Kind.TEXTURES, low, of);
        String language = Languages.tag(what);
        return language != null ? new Line(p, Kind.LANGUAGE, language, of) : new Line(p, Kind.OTHER, what, of);
    }

    private Line module(String name) {
        return modules.get(name);
    }

    private static void module(Line l) {
        boolean later = "on-demand".equals(l.part.delivery) || "fast-follow".equals(l.part.delivery);
        boolean assets = l.kind == Kind.ASSETS;
        // An app finds files that it loads later only in the place where its store puts them.
        l.on = !(assets && later);
        l.why = !assets ? later ? "An extra that the app's store would load when it's needed" : "A piece of the app"
                : later ? "Files that the app only takes from its store" : "Files for the app";
    }

    private static void other(Line l) {
        l.on = true;
        l.why = "This app doesn't know what it is for. It does no harm";
    }

    /** All pieces with code of their own have to be for the same processor. */
    private void processors() {
        Map<String, Set<String>> by = new HashMap<>();
        Set<String> here = new LinkedHashSet<>();
        for (Line l : lines) {
            if (l.kind != Kind.PROCESSOR) continue;
            by.computeIfAbsent(l.of, k -> new LinkedHashSet<>()).add(l.what);
            here.add(l.what);
        }
        String best = null, some = null;
        for (String p : device.processors) {
            boolean all = true, any = false;
            for (Set<String> has : by.values()) {
                all &= has.contains(p);
                any |= has.contains(p);
            }
            if (all && any && best == null) best = p;
            if (any && some == null) some = p;
        }
        if (best == null) best = some;
        for (Line l : lines) {
            if (l.kind != Kind.PROCESSOR) continue;
            l.on = l.what.equals(best);
            l.why = l.on ? "For this device's processor" : !device.processors.contains(l.what) ? "For another processor" : "For this processor too, but " + best + " is better";
        }
    }

    private void densities(String module) {
        Line best = null;
        for (Line l : lines) {
            if (l.kind != Kind.DENSITY || !l.of.equals(module)) continue;
            if (best == null || Config.density(DENSITIES.get(l.what), DENSITIES.get(best.what), device.density)) best = l;
        }
        for (Line l : lines) {
            if (l.kind != Kind.DENSITY || !l.of.equals(module)) continue;
            l.on = l == best;
            l.why = l.on ? "Pictures that fit this screen best" : DENSITIES.get(l.what) > device.density ? "Pictures for a finer screen" : "Pictures for a coarser screen";
        }
    }

    private void textures(String module) {
        Line best = null;
        for (Line l : lines) {
            if (l.kind != Kind.TEXTURES || !l.of.equals(module) || !device.textures.contains(l.what)) continue;
            if (best == null || TEXTURES.indexOf(l.what) < TEXTURES.indexOf(best.what)) best = l;
        }
        for (Line l : lines) {
            if (l.kind != Kind.TEXTURES || !l.of.equals(module)) continue;
            l.on = l == best;
            l.why = l.on ? "For this device's graphics" : device.textures.contains(l.what) ? "For these graphics too, but " + best.what.toUpperCase(Locale.ROOT) + " is better" : "For other graphics";
        }
    }

    private void languages() {
        for (Line l : lines) {
            if (l.kind != Kind.LANGUAGE) continue;
            String code = Locale.forLanguageTag(l.what).getLanguage();
            for (String mine : device.languages) l.on |= Languages.same(code, Locale.forLanguageTag(mine).getLanguage());
            l.why = l.on ? "One of this device's languages" : "Another language";
        }
    }

    /** Turns all languages on, or only those of the device. */
    void languages(boolean all) {
        for (Line l : lines) if (l.kind == Kind.LANGUAGE) l.on = false;
        languages();
        for (Line l : lines) if (l.kind == Kind.LANGUAGE) l.on |= all;
    }

    List<Bundle.Part> chosen() {
        List<Bundle.Part> some = new ArrayList<>();
        for (Line l : lines) if (l.on) some.add(l.part);
        return some;
    }

    long size() {
        long n = 0;
        for (Bundle.Part p : chosen()) n += p.size;
        return n;
    }

    /** Why Android wouldn't install what is chosen now. Empty if nothing is wrong. */
    List<String> faults() {
        List<String> wrong = new ArrayList<>();
        if (base.part != null) wrong.add("This is only a part of an app. Its main part is missing, and it can't be installed without that.");
        if (base.min > device.sdk) wrong.add("It needs " + Device.android(base.min) + ". This device has " + Device.android(device.sdk) + ".");
        if (base.target < device.oldestTarget()) {
            wrong.add("It was made for " + Device.android(base.target) + ". Android doesn't install apps this old any more, because they get around its protection.");
        }
        if (base.test) wrong.add("This is a test version. Android only takes those from a computer.");
        Set<String> code = new LinkedHashSet<>(), has = new LinkedHashSet<>(), needs = new LinkedHashSet<>();
        int on = 0;
        for (Line l : lines) {
            if (!l.on || l.part.apk == null) continue;
            on++;
            code.addAll(l.part.apk.processors);
            if (l.kind == Kind.PROCESSOR) code.add(l.what);
            has.addAll(l.part.apk.types);
            needs.addAll(l.part.apk.neededTypes);
        }
        Set<String> runs = new LinkedHashSet<>(code);
        runs.retainAll(device.processors);
        boolean separate = false, here = false;
        for (Line l : lines) {
            separate |= l.kind == Kind.PROCESSOR;
            here |= l.kind == Kind.PROCESSOR && device.processors.contains(l.what);
        }
        needs.removeAll(has);
        boolean there = false;
        for (Line l : lines) there |= !l.on && l.part.apk != null && !Collections.disjoint(needs, l.part.apk.types);
        if (runs.isEmpty() && (separate || !code.isEmpty())) {
            wrong.add(here ? "It doesn't run without the part for this device's processor, and that isn't chosen."
                    : "It has no code for this device's processor (" + device.processors.get(0) + ").");
        } else if (!needs.isEmpty()) {
            wrong.add("It doesn't run without " + names(needs) + ", and that isn't " + (there ? "chosen." : "here."));
        } else if (base.needsParts && on == 1 && base.neededTypes.isEmpty()) {
            wrong.add("This is only its main part. It doesn't run without the others, and they aren't " + (lines.size() > on ? "chosen." : "here."));
        }
        for (Line l : lines) {
            if (!l.on || l.part.apk == null) continue;
            for (String name : l.part.apk.needs) {
                Line other = module(name);
                if ((other == null || !other.on) && wrong.size() < MOST_FAULTS) wrong.add("“" + l.what + "” needs “" + Looks.plain(name) + "” too.");
            }
        }
        return wrong;
    }

    /** "base__abi" and the like, in words. */
    private static String names(Set<String> types) {
        Set<String> all = new LinkedHashSet<>();
        for (String t : types) {
            String s = t.substring(t.lastIndexOf("__") + 1).replace("_", "");
            all.add(s.equals("abi") ? "the part for its processor" : s.equals("density") ? "the part with its pictures" : s.equals("textures") || s.equals("texture") ? "the part with its textures" : "a part of the kind “" + t + "”");
        }
        List<String> l = new ArrayList<>(all);
        return l.size() == 1 ? l.get(0) : String.join(", ", l.subList(0, l.size() - 1)) + " and " + l.get(l.size() - 1);
    }

    /** What the choice means in one line, such as "4 of 12 parts, 84 MB". */
    String sum() {
        int n = chosen().size();
        return (lines.size() == 1 ? "" : n + " of " + lines.size() + " parts, ") + Texts.size(size());
    }
}
