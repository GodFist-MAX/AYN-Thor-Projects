package dev.thorfiles.apk;

import dev.thorfiles.fs.SourceException;

import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** What an .apk says about itself in its manifest. */
final class Apk {
    static final String MANIFEST = "AndroidManifest.xml";
    static final int LARGEST_MANIFEST = 16 << 20;
    private static final String DELIVERY = "http://schemas.android.com/apk/distribution";
    /** Android's numbers for its attributes. */
    static final int NAME = 0x01010003;
    private static final int LABEL = 0x01010001, ICON = 0x01010002, PERMISSION = 0x01010006, DEBUG = 0x0101000f, MIN = 0x0101020c,
            CODE = 0x0101021b, VERSION = 0x0101021c, TARGET = 0x01010270, MAX = 0x01010271, TEST = 0x01010272, GL = 0x01010281, NEEDED = 0x0101028e,
            FEATURE = 0x0101055b, CODE_MAJOR = 0x01010576, NEEDS_PARTS = 0x01010591, NEEDED_TYPES = 0x0101064e, TYPES = 0x0101064f;
    /** For a version of Android that wasn't finished when the app was made. */
    static final int UNFINISHED = 10_000;

    /** What the app may do once it is installed, or asks for while it runs. */
    static final class Permission {
        final String name;
        /** The last version of Android for which the app wants it. */
        final int until;

        private Permission(String name, int until) {
            this.name = name;
            this.until = until;
        }
    }

    final Xml manifest;
    /** Tells two manifests apart. */
    final byte[] sum;
    /** Such as "com.example.clock". */
    final String id;
    final String version;
    final long code;
    /** Null for the main part, or else the name of this one, such as "config.de". */
    final String part;
    /** For which other part this one is made, or null. */
    final String partOf;
    final boolean feature, needsParts, debuggable, test;
    /** What kinds of parts it needs beside it, and what kinds it is itself. */
    final Set<String> neededTypes, types;
    final int min, target, max;
    final List<Permission> permissions;
    /** What the device needs to have for it. */
    final List<String> features;
    /** The permissions that others need to reach into it. They show that it wants to be a keyboard, a VPN and the like. */
    final Set<String> guards;
    /** Whether it gets an icon among the apps. */
    final boolean launcher;
    /** The processors that it has code for. Empty if it has none of its own. */
    final Set<String> processors;
    final Value label, icon;
    /** For a part: "install-time", "on-demand" or "fast-follow", or null if it doesn't say so. */
    final String delivery;
    /** Whether it holds only files for the app, such as a game's levels. */
    final boolean assets;

    Apk(ApkFile file) throws IOException {
        byte[] b = file.file(MANIFEST, LARGEST_MANIFEST);
        if (b == null) throw new SourceException(SourceException.Kind.UNSUPPORTED, "There is no app in this file.");
        manifest = Xml.read(b);
        if (!manifest.name.equals("manifest")) throw Raw.damaged();
        sum = sum(b);
        id = manifest.plain("package");
        if (id == null || !id.matches("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)*") || id.length() > 223) {
            throw new SourceException(SourceException.Kind.DAMAGED, "This app package has no valid name. Android doesn't take it.");
        }
        version = text(manifest.android(VERSION));
        code = (long) number(manifest.android(CODE_MAJOR), 0) << 32 | number(manifest.android(CODE), 0) & 0xFFFFFFFFL;
        part = filled(manifest.plain("split"));
        partOf = filled(manifest.plain("configForSplit"));
        feature = is(manifest.android(FEATURE));
        neededTypes = words(manifest.android(NEEDED_TYPES));
        types = words(manifest.android(TYPES));

        int low = 1, high = 0, last = Integer.MAX_VALUE;
        for (Xml x : manifest.all("uses-sdk")) {
            low = sdk(x.android(MIN), 1);
            high = sdk(x.android(TARGET), 0);
            last = number(x.android(MAX), Integer.MAX_VALUE);
        }
        min = low;
        target = high == 0 ? low : high;
        max = last;

        Map<String, Permission> wants = new LinkedHashMap<>();
        for (Xml x : manifest.children) {
            if (!x.name.startsWith("uses-permission")) continue;
            String name = text(x.android(NAME));
            int until = number(x.android(MAX), Integer.MAX_VALUE);
            Permission before = wants.get(name);
            if (!name.isEmpty() && (before == null || before.until < until)) wants.put(name, new Permission(name, until));
        }
        permissions = Collections.unmodifiableList(new ArrayList<>(wants.values()));
        List<String> needs = new ArrayList<>();
        for (Xml x : manifest.all("uses-feature")) {
            String name = text(x.android(NAME));
            Value needed = x.android(NEEDED);
            if (!name.isEmpty() && (needed == null || needed.data != 0) && !needs.contains(name)) needs.add(name);
        }
        features = Collections.unmodifiableList(needs);

        Xml app = manifest.one("application");
        label = app == null ? null : app.android(LABEL);
        icon = app == null ? null : app.android(ICON);
        debuggable = app != null && is(app.android(DEBUG));
        test = app != null && is(app.android(TEST));
        needsParts = is(manifest.android(NEEDS_PARTS)) || app != null && is(app.android(NEEDS_PARTS));
        Set<String> seen = new LinkedHashSet<>();
        boolean shows = false;
        if (app != null) {
            for (Xml x : app.children) {
                String guard = text(x.android(PERMISSION));
                if (!guard.isEmpty()) seen.add(guard);
                shows |= x.name.startsWith("activity") && starts(x);
            }
        }
        guards = Collections.unmodifiableSet(seen);
        launcher = shows;

        Set<String> cpus = new LinkedHashSet<>();
        for (String name : file.names()) {
            int end = name.startsWith("lib/") ? name.indexOf('/', 4) : -1;
            if (end > 4 && name.endsWith(".so")) cpus.add(name.substring(4, end));
        }
        processors = Collections.unmodifiableSet(cpus);

        Xml module = null;
        for (Xml x : manifest.all("module")) if (DELIVERY.equals(x.space)) module = x;
        assets = module != null && "asset-pack".equals(delivered(module, "type"));
        delivery = module == null ? null : delivery(module);
    }

    private static byte[] sum(byte[] b) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(b);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String delivered(Xml x, String name) {
        for (Xml.Attribute a : x.attributes) if (DELIVERY.equals(a.space) && name.equals(a.name)) return a.value.toString();
        return null;
    }

    private static String delivery(Xml module) {
        Xml d = module.one("delivery");
        if (d == null) return "true".equals(delivered(module, "onDemand")) ? "on-demand" : null;
        for (String s : new String[] {"install-time", "fast-follow", "on-demand"}) if (d.one(s) != null) return s;
        return null;
    }

    /** Whether the activity is one that the list of apps starts. */
    private static boolean starts(Xml activity) {
        for (Xml filter : activity.all("intent-filter")) {
            boolean main = false, listed = false;
            for (Xml x : filter.children) {
                String name = text(x.android(NAME));
                main |= x.name.equals("action") && name.equals("android.intent.action.MAIN");
                listed |= x.name.equals("category") && (name.equals("android.intent.category.LAUNCHER") || name.equals("android.intent.category.LEANBACK_LAUNCHER"));
            }
            if (main && listed) return true;
        }
        return false;
    }

    private static String filled(String s) {
        return s == null || s.isEmpty() ? null : s;
    }

    /** References can't be followed here. Android wants none in these places either. */
    private static String text(Value v) {
        return v == null || v.isReference() ? "" : v.toString();
    }

    private static boolean is(Value v) {
        return v != null && v.type != Value.TEXT && v.data != 0;
    }

    private static int number(Value v, int otherwise) {
        return v != null && v.isNumber() ? v.data : otherwise;
    }

    /** Versions of Android have numbers, and letters as long as they aren't finished. */
    private static int sdk(Value v, int otherwise) {
        if (v == null || v.type != Value.TEXT) return number(v, otherwise);
        try {
            return Integer.parseInt(v.toString());
        } catch (NumberFormatException e) {
            return v.toString().isEmpty() ? otherwise : UNFINISHED;
        }
    }

    private static Set<String> words(Value v) {
        Set<String> all = new LinkedHashSet<>();
        for (String s : text(v).split(",")) if (!s.trim().isEmpty()) all.add(s.trim());
        return Collections.unmodifiableSet(all);
    }
}
