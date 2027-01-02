package dev.thorfiles.apk;

import dev.thorfiles.fs.SourceException;

import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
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
    private static final int LABEL = 0x01010001, ICON = 0x01010002, PERMISSION = 0x01010006, SHARED = 0x0101000b, DEBUG = 0x0101000f, MIN = 0x0101020c,
            CODE = 0x0101021b, VERSION = 0x0101021c, TARGET = 0x01010270, MAX = 0x01010271, TEST = 0x01010272, GL = 0x01010281, NEEDED = 0x0101028e,
            FEATURE = 0x0101055b, CODE_MAJOR = 0x01010576, NEEDS_PARTS = 0x01010591, NEEDED_TYPES = 0x0101064e, TYPES = 0x0101064f;
    /** For a version of Android that wasn't finished when the app was made. */
    static final int UNFINISHED = 10_000;
    /** The last version for which an app gets what it wants without a question, and can look after the device without naming the permission for it. */
    static final int TRUSTING = 22, LOOSE_ADMINS = 23;
    private static final int OWN = 0x7F, SYSTEM = 0x01, MOST_VALUES = 1000, MOST_NAMES = 2000;
    static final String ADMIN = "android.permission.BIND_DEVICE_ADMIN";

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
    private final byte[] sum;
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
    /** Whether the versions of Android stand somewhere else than in the manifest. */
    final boolean vague;
    /** Whether that is so for the guards, or for the name that it shares with others. */
    final boolean unclear;
    final List<Permission> permissions;
    /** The name under which apps of the same maker share all that they may do, mostly none. */
    final Set<String> shared;
    /** What the device needs to have for it. */
    final List<String> features;
    /** The permissions that others need to reach into it. They show that it wants to be a keyboard, a VPN and the like. */
    final Set<String> guards;
    /** Permissions that it makes up itself. */
    final Set<String> own;
    /** Other parts that this one needs. */
    final Set<String> needs;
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
        if (id == null || id.length() > 223 || !id.matches("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)*")) {
            throw new SourceException(SourceException.Kind.DAMAGED, "This app package has no valid name. Android doesn't take it.");
        }
        version = text(manifest.android(VERSION));
        code = (long) number(manifest.android(CODE_MAJOR), 0) << 32 | number(manifest.android(CODE), 0) & 0xFFFFFFFFL;
        part = filled(manifest.plain("split"));
        Own own = new Own(file);
        own.check(manifest);
        partOf = filled(manifest.plain("configForSplit"));
        feature = is(manifest.android(FEATURE));
        neededTypes = words(manifest.android(NEEDED_TYPES));
        types = words(manifest.android(TYPES));

        int low = 1, high = 1, last = Integer.MAX_VALUE;
        for (Xml x : manifest.all("uses-sdk")) {
            Value from = x.android(MIN), to = x.android(TARGET);
            low = from == null ? 1 : own.sdk(from);
            high = to == null ? low : own.sdk(to);
            last = number(x.android(MAX), Integer.MAX_VALUE);
        }
        min = low;
        target = high;
        max = last;
        vague = own.followed;
        own.followed = false;

        Xml app = manifest.one("application");
        Map<String, Permission> wants = new LinkedHashMap<>();
        for (Xml x : beside(manifest, app, true, new ArrayList<>())) {
            if (!x.name.startsWith("uses-permission")) continue;
            String name = text(x.android(NAME));
            int until = number(x.android(MAX), 0);
            if (until == 0) until = Integer.MAX_VALUE;
            Permission before = wants.get(name);
            if (!name.isEmpty() && (before == null || before.until < until)) wants.put(name, new Permission(name, until));
        }
        if (wants.size() > MOST_NAMES) throw Raw.trap();
        permissions = Collections.unmodifiableList(new ArrayList<>(wants.values()));
        this.own = names("permission");
        needs = names("uses-split");
        shared = Collections.unmodifiableSet(own.texts(manifest.android(SHARED)));
        Set<String> hardware = new LinkedHashSet<>();
        for (Xml x : manifest.all("uses-feature")) {
            String name = text(x.android(NAME));
            Value needed = x.android(NEEDED);
            if (!name.isEmpty() && (needed == null || needed.data != 0)) hardware.add(name);
        }
        if (hardware.size() > MOST_NAMES) throw Raw.trap();
        features = Collections.unmodifiableList(new ArrayList<>(hardware));

        label = app == null ? null : app.android(LABEL);
        icon = app == null ? null : app.android(ICON);
        debuggable = app != null && is(app.android(DEBUG));
        test = app != null && is(app.android(TEST));
        needsParts = is(manifest.android(NEEDS_PARTS)) || app != null && is(app.android(NEEDS_PARTS));
        Set<String> seen = new LinkedHashSet<>();
        boolean shows = false;
        if (app != null) {
            // What has no guard of its own gets this one.
            seen.addAll(own.texts(app.android(PERMISSION)));
            guards(app, own, seen);
            if (seen.size() > MOST_NAMES) throw Raw.trap();
            for (Xml x : app.children) shows |= x.name.startsWith("activity") && starts(x);
        }
        guards = Collections.unmodifiableSet(seen);
        unclear = own.followed;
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

    /** What the tags of this kind are called. */
    private Set<String> names(String tags) throws SourceException {
        Set<String> all = new LinkedHashSet<>();
        for (Xml x : manifest.all(tags)) {
            String name = text(x.android(NAME));
            if (!name.isEmpty()) all.add(name);
        }
        if (all.size() > MOST_NAMES) throw Raw.trap();
        return Collections.unmodifiableSet(all);
    }

    /** Whether Android would see the same in both, and the page too. */
    boolean same(Apk a) {
        return Arrays.equals(sum, a.sum) && min == a.min && target == a.target && guards.equals(a.guards) && shared.equals(a.shared);
    }

    /** For what no honest packer does, and what would show others something else than Android. */
    static SourceException hides() {
        return new SourceException(SourceException.Kind.DAMAGED, "This app package hides what it wants Android to allow. Nobody can check that, so it isn't opened here.");
    }

    /**
     * All tags but those of the app itself. Android looks for permissions inside of some tags that have none in an honest
     * package. What is looked for only once must not be there, because then nobody knows which one counts.
     */
    private static List<Xml> beside(Xml x, Xml app, boolean top, List<Xml> all) throws SourceException {
        for (Xml c : x.children) {
            if (c == app) continue;
            if (!top && (c.name.equals("application") || c.name.equals("uses-sdk"))) throw hides();
            all.add(c);
            beside(c, app, false, all);
        }
        return all;
    }

    /** The guards of everything that others can start without the user seeing it. */
    private void guards(Xml x, Own own, Set<String> all) throws IOException {
        for (Xml c : x.children) {
            if (c.name.equals("service") || c.name.equals("receiver")) all.addAll(own.texts(c.android(PERMISSION)));
            boolean admin = target <= LOOSE_ADMINS && c.name.equals("meta-data") && own.texts(c.android(NAME)).contains("android.app.device_admin");
            if (admin) all.add(ADMIN);
            guards(c, own, all);
        }
    }

    /** What the app's own table says about numbers in its manifest. It is only read if one of them leads there, which is rare. */
    private static final class Own {
        private final ApkFile file;
        private Table table;
        /** Whether something led there. */
        boolean followed;

        Own(ApkFile file) {
            this.file = file;
        }

        private Table table() throws IOException {
            if (table == null) {
                byte[] b = file.file(Looks.TABLE, Looks.LARGEST_TABLE);
                if (b != null && Table.system(b)) throw hides();
                table = b == null ? new Table() : new Table(b);
            }
            return table;
        }

        /** With the right table, Android takes other numbers for those of its own attributes. */
        void check(Xml x) throws IOException {
            for (Xml.Attribute a : x.attributes) {
                int of = a.id >>> 24;
                if (a.id != 0 && of != SYSTEM && of != OWN) throw hides();
            }
            for (Xml c : x.children) check(c);
        }

        /** Everything that the value can be, no matter on which device. */
        private List<Value> all(Value v) throws IOException {
            List<Value> found = new ArrayList<>(), open = new ArrayList<>();
            Set<Integer> seen = new LinkedHashSet<>();
            if (v != null) open.add(v);
            while (!open.isEmpty()) {
                Value x = open.remove(open.size() - 1);
                followed |= x.isReference() && x.data != 0;
                if (!x.isReference()) found.add(x);
                else if (x.data != 0 && x.data >>> 24 != OWN) throw hides();
                else if (x.data != 0 && seen.add(x.data)) for (Table.Choice c : table().all(x.data)) open.add(c.value);
                if (found.size() + open.size() > MOST_VALUES) throw Raw.trap();
            }
            return found;
        }

        Set<String> texts(Value v) throws IOException {
            Set<String> some = new LinkedHashSet<>();
            for (Value x : all(v)) if (x.type == Value.TEXT && !x.toString().isEmpty()) some.add(x.toString());
            return some;
        }

        /** A version of Android: a number, or letters as long as it isn't finished. The oldest one if it isn't the same everywhere. */
        int sdk(Value v) throws IOException {
            int least = Integer.MAX_VALUE;
            for (Value x : all(v)) least = Math.min(least, x.type == Value.TEXT ? Apk.sdk(x.toString()) : x.data);
            return least;
        }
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

    private static int sdk(String s) {
        try {
            return Integer.parseInt(s);
        } catch (NumberFormatException e) {
            return s.isEmpty() ? 1 : UNFINISHED;
        }
    }

    private static Set<String> words(Value v) {
        Set<String> all = new LinkedHashSet<>();
        for (String s : text(v).split(",")) if (!s.trim().isEmpty()) all.add(s.trim());
        return Collections.unmodifiableSet(all);
    }
}
