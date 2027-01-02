package dev.thorfiles.apk;

import dev.thorfiles.Check;
import dev.thorfiles.Damage;
import dev.thorfiles.Test;
import dev.thorfiles.apk.MadeApk.Tag;
import dev.thorfiles.archive.MadeZip;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Stop;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/** Manifests that are built to show one thing to whoever looks into them, and another one to Android. */
public final class ManifestTest {
    static final String SMS = "android.permission.READ_SMS", CAMERA = "android.permission.CAMERA", NET = "android.permission.INTERNET";

    static final class Trick {
        final byte[] manifest;
        /** The permissions that Android gives or offers to it. */
        final List<String> wants;
        /** What the app shows besides, because another version of Android may see it. */
        final List<String> more = new ArrayList<>();

        Trick(byte[] manifest, String... wants) {
            this.manifest = manifest;
            this.wants = Arrays.asList(wants);
        }

        Trick more(String... names) {
            more.addAll(Arrays.asList(names));
            return this;
        }
    }

    private static Apk apk(byte[] file) throws IOException {
        return ApkTest.apk(file);
    }

    private static Apk apk(Tag manifest, byte[] table) throws IOException {
        return apk(new MadeZip().file("AndroidManifest.xml", MadeApk.xml(manifest)).file("resources.arsc", table).bytes());
    }

    private static Apk apk(Tag manifest) throws IOException {
        return apk(MadeApk.apk(manifest));
    }

    /** By their names alone, in the order of the alphabet. */
    private static String names(Collection<String> permissions) {
        return permissions.stream().map(p -> p.substring(p.lastIndexOf('.') + 1)).sorted().collect(Collectors.joining(" "));
    }

    @Test
    public void showsWhatAndroidSees() throws IOException {
        for (Map.Entry<String, Trick> t : tricks().entrySet()) {
            List<String> all = new ArrayList<>(t.getValue().wants);
            all.addAll(t.getValue().more);
            Check.same(names(all), names(Wants.all(apk(MadeApk.apk(t.getValue().manifest)), 33, Wants.usual()).keySet()));
        }
    }

    /** What nobody but Android could find out isn't opened at all. */
    @Test
    public void refusesWhatHides() throws IOException {
        Tag sdk = MadeApk.sdk(24, 22), feature = new Tag("uses-feature", "android:name", "a.b", "android:required", false);
        hides(app(new Tag("uses-feature").add(sdk), application()), null);
        hides(app(new Tag("something").add(new Tag("a").add(application().add(new Tag("service", "android:permission", "a.b"))))), null);
        hides(app(application(), new Tag("application").add(sdk)), null);
        // Numbers of attributes that only mean something with the right table.
        for (int of : new int[] {0x00, 0x02, 0x7e, 0x80}) {
            byte[] m = MadeApk.xml(app(wants(SMS), application()));
            m[new String(m, StandardCharsets.ISO_8859_1).indexOf("\3\0\1\1", m.length - 1000) + 3] = (byte) of;
            Check.fails(SourceException.Kind.DAMAGED, () -> apk(MadeApk.apk(m)));
        }
        // Versions that come from Android's own values, or from a table that says to be Android's.
        hides(MadeApk.manifest("a.b", 1, null).add(new Tag("uses-sdk", "android:targetSdkVersion", 0x010e0000L), application()), null);
        Tag far = MadeApk.manifest("a.b", 1, null).add(new Tag("uses-sdk", "android:targetSdkVersion", 0x7f010000L), application());
        byte[] own = MadeApk.table(new MadeApk.Own(0x7f010000, 0, 33)), system = MadeApk.table(new MadeApk.Own(0x01010000, 0, 22));
        hides(far, system);
        hides(far, Damage.join(own, system));
        // What is honest stays as it is.
        Check.same(33, apk(app(feature, application())).target);
        Check.same(33, apk(app(application().add(new Tag("application").add(sdk)))).target);
    }

    private static void hides(Tag manifest, byte[] table) throws IOException {
        try {
            if (table == null) apk(manifest);
            else apk(manifest, table);
        } catch (SourceException e) {
            Check.same(Apk.hides().getMessage(), e.getMessage());
            return;
        }
        throw new AssertionError("it was opened");
    }

    @Test
    public void tablesThatSayToBeAndroids() {
        byte[] own = MadeApk.table(new MadeApk.Own(0x7f010000, 0, 33)), system = MadeApk.table(new MadeApk.Own(0x01010000, 0, 22));
        Check.that(!Table.system(own) && Table.system(system), "the plain ones");
        Check.that(Table.system(Damage.join(own, system)), "behind another one");
        // Only the last eight bits of its number count.
        byte[] more = system.clone();
        more[new String(system, StandardCharsets.ISO_8859_1).indexOf("\0\2\40\1") + 9] = 1;
        Check.that(Table.system(more), "a longer number");
        // The texts of the table are damaged, and nothing that is needed.
        byte[] odd = system.clone();
        Arrays.fill(odd, 12 + 8, 12 + 12, (byte) 0x7F);
        Check.fails(SourceException.Kind.DAMAGED, () -> new Table(odd));
        Check.that(Table.system(odd), "one that is damaged somewhere else");
        for (int n = 0; n < system.length; n++) Table.system(Arrays.copyOf(system, n));
    }

    /** The versions of Android can stand in the table of the app, and be another one on another device. */
    @Test
    public void versionsSomewhereElse() throws IOException {
        Tag m = MadeApk.manifest("a.b", 1, null).add(new Tag("uses-sdk", "android:minSdkVersion", 0x7f010000L, "android:targetSdkVersion", 0x7f010001L), application());
        Apk a = apk(m, MadeApk.table(new MadeApk.Own(0x7f010000, 0, 21), new MadeApk.Own(0x7f010001, 0, 33)));
        Check.that(a.min == 21 && a.target == 33 && a.vague, a.min + " " + a.target);
        a = apk(m, MadeApk.table(new MadeApk.Own(0x7f010000, 0, 21), new MadeApk.Own(0x7f010001, 0, 33), new MadeApk.Own(0x7f010001, 33, 0x7f010002L), new MadeApk.Own(0x7f010002, 26, 22)));
        Check.same(22, a.target);
        // One that leads to itself.
        apk(m, MadeApk.table(new MadeApk.Own(0x7f010001, 0, 0x7f010001L)));
        Check.that(!apk(app(application())).vague, "only numbers");
    }

    @Test
    public void versionsInOddForms() throws IOException {
        Object[][] all = {{24, 22, 24, 22}, {24, 0, 24, 0}, {24, new Value(Value.BOOLEAN, 22, null), 24, 22}, {24, new Value(Value.FLOAT, 22, null), 24, 22}, {24, new Value(Value.NOTHING, 0, null), 24, 24},
                {24, 0L, 24, 24}, {24, "21", 24, 21}, {24, "Baklava", 24, Apk.UNFINISHED}, {24, -1, 24, -1}};
        for (Object[] s : all) {
            Apk a = apk(MadeApk.manifest("a.b", 1, null).add(new Tag("uses-sdk", "android:minSdkVersion", s[0], "android:targetSdkVersion", s[1])));
            Check.same(s[2] + " " + s[3], a.min + " " + a.target);
        }
        // Of several the last one counts, and it starts anew.
        Check.same(24, apk(MadeApk.manifest("a.b", 1, null).add(MadeApk.sdk(21, 33), new Tag("uses-sdk", "android:minSdkVersion", 24))).target);
        Check.same(1, apk(MadeApk.manifest("a.b", 1, null)).target);
    }

    /** What an app can become is known from the guards of its services, and those can stand in several places. */
    @Test
    public void guards() throws IOException {
        String see = "android.permission.BIND_ACCESSIBILITY_SERVICE", admin = Apk.ADMIN;
        Tag service = new Tag("service", "android:name", ".S", "android:permission", see);
        Check.same(Set.of(see), apk(app(application().add(service))).guards);
        Check.same(Set.of(see), apk(app(application("android:permission", see).add(new Tag("service", "android:name", ".S")))).guards);
        Check.same(Set.of(see), apk(app(application().add(new Tag("uses-library").add(service)))).guards);
        Check.same(Set.of(), apk(app(application().add(new Tag("activity", "android:name", ".A", "android:permission", see)))).guards);
        Tag far = app(application().add(new Tag("service", "android:name", ".S", "android:permission", 0x7f010000L)));
        Check.same(Set.of(see, "a.b"), apk(far, MadeApk.table(new MadeApk.Own(0x7f010000, 0, "a.b"), new MadeApk.Own(0x7f010000, 30, see))).guards);
        // Until Android 6, whoever looks after the device didn't need one.
        Tag receiver = new Tag("receiver", "android:name", ".R").add(new Tag("meta-data", "android:name", "android.app.device_admin", "android:resource", 0x7f020000L));
        Check.same(Set.of(admin), apk(MadeApk.manifest("a.b", 1, null).add(MadeApk.sdk(21, 23), application().add(receiver))).guards);
        Check.same(Set.of(), apk(app(application().add(receiver))).guards);
    }

    @Test
    public void sharesWithOthers() throws IOException {
        Check.same(Set.of(), apk(app(application())).shared);
        Check.same(Set.of("com.example.all"), apk(new Tag("manifest", "android:sharedUserId", "com.example.all", "package", "a.b")).shared);
        Tag far = new Tag("manifest", "android:sharedUserId", 0x7f010000L, "package", "a.b");
        Check.same(Set.of("com.example.all"), apk(far, MadeApk.table(new MadeApk.Own(0x7f010000, 0, "com.example.all"))).shared);
    }

    /** The name of the package is looked for by its letters alone, so another attribute can look the same. */
    @Test
    public void nameOfThePackage() throws IOException {
        Tag fake = new Tag("manifest", "package\0x", "com.example.good", "package", "com.example.bad", "android:versionCode", 1).add(application());
        Check.same("com.example.bad", apk(fake).id);
        byte[] b = with(MadeApk.xml(new Tag("manifest", "packag#~", "com.example.good", "package", "com.example.bad", "android:versionCode", 1).add(application())), "#~", 0xC1, 0xA5);
        Check.same("com.example.bad", apk(MadeApk.apk(b)).id);
        Check.same("com.example.bad", apk(new Tag("manifest", "package", "com.example.bad\0.good").add(application())).id);
    }

    /** Signs beyond the first 65,536 come as two halves of three bytes each, or as four bytes. */
    @Test
    public void emoji() throws IOException {
        String label = "Good \uD83D\uDE00 day", halves = "\uD83D\uDE00";
        Apk a = apk(app(new Tag("application", "android:label", label)));
        Check.same(label, a.label.toString());
        byte[] four = halves.getBytes(StandardCharsets.UTF_8);
        byte[] b = with(MadeApk.xml(app(new Tag("application", "android:label", "Good ###### day"))), "######", 0xED, 0xA0, 0xBD, 0xED, 0xB8, 0x80);
        Check.same(label, apk(MadeApk.apk(b)).label.toString());
        Check.same(4, four.length);
        Check.same("é日本" + halves, apk(MadeApk.apk(MadeApk.xml(app(new Tag("application", "android:label", "é日本" + halves)), true))).label.toString());
    }

    /** As Android 13 answered for installed apps that ask for these, made for each of these versions. */
    @Test
    public void whatAndroidAdds() throws IOException {
        String[] asks = {"CAMERA", "READ_CONTACTS", "ACCESS_FINE_LOCATION", "BLUETOOTH", "BODY_SENSORS", "WRITE_EXTERNAL_STORAGE", "INTERNET"};
        String media = "READ_MEDIA_AUDIO READ_MEDIA_VIDEO READ_MEDIA_IMAGES", bluetooth = "BLUETOOTH_SCAN BLUETOOTH_CONNECT BLUETOOTH_ADVERTISE";
        String always = "ACCESS_COARSE_LOCATION READ_EXTERNAL_STORAGE", before33 = always + " POST_NOTIFICATIONS BODY_SENSORS_BACKGROUND " + media, before31 = before33 + " " + bluetooth,
                before29 = before31 + " ACCESS_BACKGROUND_LOCATION ACCESS_MEDIA_LOCATION", before16 = before29 + " READ_CALL_LOG";
        Object[][] all = {{3, before16 + " READ_PHONE_STATE"}, {15, before16}, {16, before29}, {28, before29}, {29, before31}, {30, before31}, {31, before33}, {32, before33}, {33, always}, {40, always}};
        for (Object[] s : all) {
            Tag m = MadeApk.manifest("a.b", 1, null).add(MadeApk.sdk(1, (Integer) s[0]));
            for (String p : asks) m.add(wants("android.permission." + p));
            Map<String, String> got = Wants.all(apk(m), 33, Wants.usual());
            List<String> want = new ArrayList<>(Arrays.asList(asks));
            want.addAll(Arrays.asList(((String) s[1]).split(" ")));
            Check.same(s[0] + " " + names(want), s[0] + " " + names(got.keySet()));
            for (String p : asks) Check.same(null, got.get("android.permission." + p));
            Check.same("android.permission.ACCESS_FINE_LOCATION", got.get("android.permission.ACCESS_COARSE_LOCATION"));
        }
    }

    @Test
    public void androidsListOfDividedPermissions() throws IOException {
        String list = "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<permissions>\n    <permission name=\"a.b\"><group gid=\"x\" /></permission>\n"
                + "    <split-permission name=\"a.OLD\">\n        <new-permission name=\"a.NEW\" />\n    </split-permission>\n"
                + "    <split-permission name=\"a.OLD\"\n                      targetSdk=\"29\">\n        <new-permission name=\"a.ONE\" />\n        <new-permission name=\"a.TWO\" />\n    </split-permission>\n"
                + "    <split-permission name=\"a.OLD\" targetSdk=\"x\"><new-permission name=\"a.ODD\" /></split-permission>\n</permissions>\n";
        StringBuilder b = new StringBuilder();
        for (Wants.Split s : Wants.read(new ByteArrayInputStream(list.getBytes(StandardCharsets.UTF_8)))) b.append(s.of).append(' ').append(s.before).append(' ').append(s.more).append('\n');
        Check.same("a.OLD 10001 a.NEW\na.OLD 29 a.ONE\na.OLD 29 a.TWO\n", b.toString());
    }

    /** Small files that would keep the reader busy for hours. */
    @Test(seconds = 20)
    public void traps() throws IOException {
        // Hundreds of thousands of texts that all lie in the same long one.
        int n = 400_000, large = 4 << 20;
        ByteArrayOutputStream pool = new ByteArrayOutputStream();
        for (int v : new int[] {28 << 16 | 1, 28 + 4 * n + large, n, 0, 0x100, 28 + 4 * n, 0}) MadeZip.number(pool, v, 4);
        for (int i = 0; i < n; i++) MadeZip.number(pool, i, 4);
        byte[] text = new byte[large];
        Arrays.fill(text, 0, large - 1, (byte) 'a');
        pool.writeBytes(text);
        List<byte[]> p = MadeApk.pieces(MadeApk.xml(new Tag("manifest", "package", "a.b"))), all = new ArrayList<>(List.of(pool.toByteArray(), p.get(1)));
        for (int i = 0; i < n; i++) {
            ByteArrayOutputStream words = new ByteArrayOutputStream();
            for (int v : new int[] {16 << 16 | (i == 0 ? 0x0102 : 0x0104), 36, 1, -1, i, i, i == 0 ? 20 << 16 | 20 : 0, 0, 0}) MadeZip.number(words, v, 4);
            all.add(words.toByteArray());
        }
        Check.fails(SourceException.Kind.DAMAGED, () -> Xml.read(MadeApk.join(all)));
        // One text in so many pieces that adding each to the last ones would never end.
        List<byte[]> q = MadeApk.pieces(MadeApk.xml(new Tag("manifest", "package", "a.b"))), many = new ArrayList<>(q.subList(0, 4));
        for (int i = 0; i < n; i++) {
            ByteArrayOutputStream words = new ByteArrayOutputStream();
            for (int v : new int[] {16 << 16 | 0x0104, 28, 1, -1, 0, 0, 0}) MadeZip.number(words, v, 4);
            many.add(words.toByteArray());
        }
        Check.that(Xml.read(MadeApk.join(many)).text.length() >= n, "all of them");

        Tag features = MadeApk.manifest("a.b", 1, null), wishes = MadeApk.manifest("a.b", 1, null), parts = MadeApk.manifest("a.b", 1, "x");
        for (int i = 0; i < 10_000; i++) {
            features.add(new Tag("uses-feature", "android:name", "f" + i % 3000));
            wishes.add(wants("p" + i % 3000));
            parts.add(new Tag("uses-split", "android:name", "s" + i % 3000));
        }
        for (Tag m : new Tag[] {features, wishes, parts}) Check.fails(SourceException.Kind.DAMAGED, () -> apk(m));
    }

    private static Tag app(Tag... more) {
        return MadeApk.manifest("com.example.odd", 1, null).add(MadeApk.sdk(24, 33)).add(more);
    }

    private static Tag wants(String name, Object... more) {
        List<Object> all = new ArrayList<>(Arrays.asList("android:name", name));
        all.addAll(Arrays.asList(more));
        return new Tag("uses-permission", all.toArray());
    }

    private static Tag application(Object... more) {
        List<Object> all = new ArrayList<>(Arrays.asList(more));
        all.addAll(Arrays.asList("android:hasCode", false));
        return new Tag("application", all.toArray()).add(new Tag("activity", "android:name", ".Main", "android:exported", true));
    }

    /** The same file with other bytes for this text. They take as much room. */
    private static byte[] with(byte[] file, String text, int... bytes) {
        byte[] b = file.clone(), t = text.getBytes(StandardCharsets.UTF_8);
        int at = new String(b, StandardCharsets.ISO_8859_1).indexOf(new String(t, StandardCharsets.ISO_8859_1));
        if (at < 0 || bytes.length != t.length) throw new AssertionError(text);
        for (int i = 0; i < t.length; i++) b[at + i] = (byte) bytes[i];
        return b;
    }

    static Map<String, Trick> tricks() {
        Map<String, Trick> all = new LinkedHashMap<>();
        byte[] sms = MadeApk.xml(app(wants(SMS), application())), net = MadeApk.xml(app(wants(NET), application()));
        all.put("nothing odd", new Trick(sms, SMS));
        all.put("wide letters", new Trick(MadeApk.xml(app(wants(SMS), application()), true), SMS));

        List<byte[]> p = MadeApk.pieces(sms), q = MadeApk.pieces(net), x = new ArrayList<>(p);
        x.add(0, q.get(0));
        all.put("two lists of texts", new Trick(MadeApk.join(x), SMS));
        x = new ArrayList<>(p);
        x.add(4, q.get(0));
        all.put("a list of texts behind the first tag", new Trick(MadeApk.join(x), SMS));
        // The numbers of attributes, all of them wrong. Behind the first tag, Android only passes over pieces with longer heads.
        ByteArrayOutputStream wrong = new ByteArrayOutputStream();
        MadeZip.number(wrong, 16 << 16 | 0x0180, 4);
        MadeZip.number(wrong, p.get(1).length + 8, 4);
        MadeZip.number(wrong, 0, 8);
        for (int i = 8; i < p.get(1).length; i += 4) MadeZip.number(wrong, 0x01010099, 4);
        byte[] numbers = wrong.toByteArray();
        x = new ArrayList<>(p);
        x.add(4, numbers);
        all.put("a list of numbers behind the first tag", new Trick(MadeApk.join(x), SMS));
        x = new ArrayList<>(p);
        x.add(1, numbers);
        all.put("two lists of numbers", new Trick(MadeApk.join(x), SMS));

        all.put("a zero in a name", new Trick(MadeApk.xml(app(wants(SMS + "\0.nothing"), application())), SMS));
        all.put("a zero in the name of a tag", new Trick(MadeApk.xml(app(new Tag("uses-permission\0x", "android:name", SMS), application())), SMS));
        all.put("a letter written too long", new Trick(with(MadeApk.xml(app(wants("android.permission.READ_SM##"), application())), "##", 0xC1, 0x93), SMS));
        byte[] shorter = MadeApk.xml(app(wants(SMS), new Tag("meta-data", "android:name", "\0".repeat(20_000)), new Tag("meta-data", "android:name", "\0".repeat(20_001)), application()));
        int at = new String(shorter, StandardCharsets.ISO_8859_1).indexOf(SMS);
        shorter[at - 1] = 7;
        all.put("a length that is too small", new Trick(shorter, SMS));

        all.put("an attribute out of order", new Trick(MadeApk.xml(app(wants(SMS, "android:allowBackup", true, "android:maxSdkVersion", 18), application())), SMS));
        all.put("a name out of order", new Trick(MadeApk.xml(app(new Tag("uses-permission", "android:maxSdkVersion", 40, "android:name", SMS), wants(NET), application())), NET));
        all.put("for older versions", new Trick(MadeApk.xml(app(wants(SMS, "android:maxSdkVersion", 18), wants(NET), application())), NET));
        all.put("for no version", new Trick(MadeApk.xml(app(wants(SMS, "android:maxSdkVersion", 0), application())), SMS));
        all.put("for older versions, as a text", new Trick(MadeApk.xml(app(wants(SMS, "android:maxSdkVersion", "18"), application())), SMS));
        all.put("twice, once for older versions", new Trick(MadeApk.xml(app(wants(SMS, "android:maxSdkVersion", 18), wants(SMS), application())), SMS));
        all.put("other names of the tag", new Trick(MadeApk.xml(app(new Tag("uses-permission-sdk-23", "android:name", SMS), new Tag("uses-permission-sdk-m", "android:name", NET), application())), SMS, NET));

        all.put("inside uses-feature", new Trick(MadeApk.xml(app(new Tag("uses-feature", "android:name", "a.b", "android:required", false).add(wants(SMS)), application())), SMS));
        all.put("inside supports-screens", new Trick(MadeApk.xml(app(new Tag("supports-screens").add(new Tag("uses-feature").add(wants(SMS))), application())), SMS));
        all.put("inside another permission", new Trick(MadeApk.xml(app(wants(NET).add(wants(SMS)), application())), NET).more(SMS));
        all.put("inside a tag that isn't known", new Trick(MadeApk.xml(app(new Tag("something").add(wants(SMS)), application()))).more(SMS));
        all.put("inside the application", new Trick(MadeApk.xml(app(application().add(wants(SMS))))));
        all.put("inside a second application", new Trick(MadeApk.xml(app(application(), new Tag("application").add(wants(SMS)))), SMS));
        return all;
    }
}
