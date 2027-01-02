package dev.thorfiles.apk;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.archive.MadeZip;
import dev.thorfiles.archive.MemorySource;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Stop;

import java.io.IOException;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Random;

/** What an .apk says about itself: its manifest, names and pictures, and the .zip around them. */
public final class ApkTest {
    static byte[] sample(String name) throws IOException {
        return Files.readAllBytes(Check.sample("apk/" + name).toPath());
    }

    static ApkFile file(byte[] b) throws IOException {
        MemorySource s = new MemorySource();
        s.files.put("/a.apk", b);
        return new ApkFile(s.open("/a.apk", Stop.NEVER), Stop.NEVER);
    }

    static Apk apk(byte[] b) throws IOException {
        try (ApkFile f = file(b)) {
            return new Apk(f);
        }
    }

    static Config.Want want(int density, String... languages) {
        return new Config.Want(Arrays.asList(languages), density, 33);
    }

    private static byte[] garden() throws IOException {
        return new MadeZip().file("AndroidManifest.xml", sample("manifest.xml")).file("resources.arsc", sample("garden.arsc")).file("lib/arm64-v8a/libgarden.so", "x")
                .file("lib/x86_64/libgarden.so", "x").file("lib/readme.txt", "x").bytes();
    }

    @Test
    public void readsTheManifest() throws IOException {
        Apk a = apk(garden());
        Check.same("com.example.garden", a.id);
        Check.same("1.2.4", a.version);
        Check.same(1204L, a.code);
        Check.same(24, a.min);
        Check.same(35, a.target);
        Check.same(null, a.part);
        Check.that(a.launcher, "it has an icon among the apps");
        Check.that(!a.debuggable && !a.test && !a.needsParts && !a.assets, "a plain app");
        StringBuilder all = new StringBuilder();
        for (Apk.Permission p : a.permissions) all.append(p.name.substring(p.name.lastIndexOf('.') + 1)).append(p.until == Integer.MAX_VALUE ? " " : "<" + p.until + " ");
        Check.same("INTERNET CAMERA RECORD_AUDIO POST_NOTIFICATIONS VIBRATE SYSTEM_ALERT_WINDOW WRITE_EXTERNAL_STORAGE<28 ", all.toString());
        Check.same("[android.hardware.touchscreen]", a.features.toString());
        Check.same("[android.permission.BIND_ACCESSIBILITY_SERVICE]", a.guards.toString());
        Check.same("[arm64-v8a, x86_64]", a.processors.toString());
    }

    @Test
    public void readsAPart() throws IOException {
        Apk a = apk(new MadeZip().file("AndroidManifest.xml", sample("levels.xml")).bytes());
        Check.same("levels", a.part);
        Check.that(a.feature && !a.assets, "a feature");
        Check.same("on-demand", a.delivery);
    }

    @Test
    public void findsNamesAndPictures() throws IOException {
        Table t = new Table(sample("garden.arsc"));
        Apk a = apk(garden());
        String[][] names = {{"en-US", "Pixel Garden"}, {"de-AT", "Pixelgarten"}, {"ja-JP", "ピクセルの庭"}, {"fr-CA", "Jardin de pixels"}, {"pt-BR", "Jardim de pixels"}, {"ko-KR", "Pixel Garden"},
                {"pt-PT", "Jardim de pixels"}};
        for (String[] n : names) Check.same(n[1], t.solve(a.label, want(320, n[0])).toString());
        Check.same("Pixelgarten", t.solve(a.label, want(320, "ko-KR", "de-DE")).toString());
        Check.same("string/app", t.name(a.label.data));
        int dot = 0;
        for (int i = 0x7f010000; i < 0x7f010010; i++) if ("drawable/dot".equals(t.name(i))) dot = i;
        int[][] sizes = {{120, 0}, {160, 0}, {240, 1}, {320, 2}, {420, 3}, {480, 3}, {560, 4}, {640, 4}};
        String[] folders = {"mdpi", "hdpi", "xhdpi", "xxhdpi", "xxxhdpi"};
        for (int[] s : sizes) Check.same("res/drawable-" + folders[s[1]] + "-v4/dot.png", t.find(dot, want(s[0], "en-US")).toString());
        Check.same("res/mipmap-anydpi-v26/icon.xml", t.solve(a.icon, want(320, "en-US")).toString());
        Check.same("res/mipmap-xxhdpi-v4/icon.png", t.solve(a.icon, new Config.Want(List.of("en-US"), 320, 25)).toString());
    }

    @Test
    public void writesTheManifestAsText() throws IOException {
        String s = XmlText.of(Xml.read(sample("manifest.xml")), new Table(sample("garden.arsc")), null);
        for (String line : new String[] {"<?xml version=\"1.0\" encoding=\"utf-8\"?>", "    xmlns:android=\"http://schemas.android.com/apk/res/android\"", "    package=\"com.example.garden\"",
                "    <uses-sdk android:minSdkVersion=\"24\" android:targetSdkVersion=\"35\" />", "        android:label=\"@string/app\"", "        android:icon=\"@mipmap/icon\"",
                "                <action android:name=\"android.intent.action.MAIN\" />", "    </application>", "</manifest>"}) {
            Check.that(Arrays.asList(s.split("\n")).contains(line), line + " in\n" + s);
        }
        Xml odd = Xml.read(MadeApk.xml(new MadeApk.Tag("manifest", "package", "a.b", "odd", "<\"&\u202E\n>")));
        Check.that(XmlText.of(odd, null, null).contains("odd=\"&lt;&quot;&amp;&#x202e;&#xa;&gt;\""), XmlText.of(odd, null, null));
    }

    /** Whoever checks a package and whoever installs it have to see the same manifest. */
    @Test
    public void takesNothingForTheManifestThatIsNot() throws IOException {
        byte[] good = MadeApk.xml(MadeApk.manifest("com.example.good", 1, null)), bad = MadeApk.xml(MadeApk.manifest("com.example.bad", 1, null));
        for (String name : new String[] {"./AndroidManifest.xml", "/AndroidManifest.xml", "androidmanifest.xml", "a/../AndroidManifest.xml", "AndroidManifest.xml\0", "AndroidManifest.xml/"}) {
            Check.same("com.example.good", apk(new MadeZip().file(name, bad).file("AndroidManifest.xml", good).file(name + " ", bad).bytes()).id);
            Check.fails(SourceException.Kind.UNSUPPORTED, () -> apk(new MadeZip().file(name, bad).bytes()));
        }
        Check.fails(SourceException.Kind.DAMAGED, () -> apk(new MadeZip().file("AndroidManifest.xml", good).file("AndroidManifest.xml", bad).bytes()));
    }

    @Test
    public void refusesWhatAndroidRefuses() throws IOException {
        byte[] m = MadeApk.xml(MadeApk.manifest("com.example.a", 1, null));
        byte[] good = new MadeZip().file("AndroidManifest.xml", m).file("b", "b").bytes();
        Check.same("com.example.a", apk(good).id);
        // Something behind the end, as if a second package hung on it.
        Check.fails(SourceException.Kind.DAMAGED, () -> apk(Arrays.copyOf(good, good.length + 10)));
        // Something in front of it moves everything.
        byte[] moved = new byte[good.length + 7];
        System.arraycopy(good, 0, moved, 7, good.length);
        Check.fails(SourceException.Kind.UNSUPPORTED, () -> apk(moved));
        // An entry that points into another one, or out of the file.
        Check.fails(SourceException.Kind.DAMAGED, () -> apk(new MadeZip().file("a", "a").at(1 << 20).file("AndroidManifest.xml", m).bytes()));
        Check.fails(SourceException.Kind.DAMAGED, () -> apk(new MadeZip().claims(1 << 30, 1 << 30).file("AndroidManifest.xml", m).bytes()));
        for (String id : new String[] {"", "1a.b", "a b", "a/b", "../../data", "a.b\u202Ec", "a..b", "a.", "é.b"}) {
            Check.fails(SourceException.Kind.DAMAGED, () -> apk(MadeApk.apk(MadeApk.manifest(id, 1, null))));
        }
    }

    @Test
    public void versions() throws IOException {
        Check.same(5L << 32 | 7, apk(MadeApk.apk(MadeApk.manifest("a.b", 7, null, "android:versionCodeMajor", 5))).code);
        Check.same(0xFFFFFFFFL, apk(MadeApk.apk(MadeApk.manifest("a.b", -1, null))).code);
        Check.same(Apk.UNFINISHED, apk(MadeApk.apk(MadeApk.manifest("a.b", 7, null).add(new MadeApk.Tag("uses-sdk", "android:minSdkVersion", "Baklava")))).min);
        Check.same(21, apk(MadeApk.apk(MadeApk.manifest("a.b", 7, null).add(new MadeApk.Tag("uses-sdk", "android:minSdkVersion", "21")))).target);
        Check.same(1, apk(MadeApk.apk(MadeApk.manifest("a.b", 7, null))).min);
    }

    @Test
    public void namesInOneLine() {
        Check.same("Good app", Looks.plain("  Good\n\t app\u0000 "));
        Check.same("Pay gpj.exe", Looks.plain("Pay \u202Egpj\u202C.exe"));
        Check.same("é日本😀", Looks.plain("é日本😀\uD800"));
        Check.same("x".repeat(199) + "…", Looks.plain("x".repeat(5000)));
        Check.same("x".repeat(200), Looks.plain("x".repeat(200)));
        Check.same("x".repeat(198) + "…", Looks.plain("x".repeat(198) + "😀y"));
        Check.same("one…", Looks.plain("one two three", 5));
        Check.same("", Looks.plain("\u200B\u2060\uFEFF"));
    }

    /** Nothing in a damaged file may do more than say so. */
    @Test(seconds = 120)
    public void damagedFiles() throws IOException {
        byte[] xml = sample("manifest.xml"), table = sample("garden.arsc");
        for (int n = 0; n < xml.length; n += 3) xml(Arrays.copyOf(xml, n));
        for (int n = 0; n < table.length; n += 3) table(Arrays.copyOf(table, n));
        Random r = new Random(1);
        for (int i = 0; i < 15_000; i++) {
            xml(broken(xml, r));
            table(broken(table, r));
        }
    }

    private static byte[] broken(byte[] b, Random r) {
        byte[] c = b.clone();
        for (int n = 1 + r.nextInt(4); n > 0; n--) {
            int at = r.nextInt(c.length);
            c[at] = (byte) (r.nextBoolean() ? r.nextInt(256) : r.nextBoolean() ? -1 : c[at] ^ 1 << r.nextInt(8));
        }
        return c;
    }

    private static void xml(byte[] b) throws IOException {
        try {
            XmlText.of(Xml.read(b), null, null);
            apk(new MadeZip().file("AndroidManifest.xml", b).bytes());
        } catch (SourceException e) {
            Check.that(!e.getMessage().isEmpty(), "a reason");
        }
    }

    private static void table(byte[] b) {
        try {
            Table t = new Table(b);
            for (int type = 1; type < 5; type++) {
                for (int i = 0; i < 5; i++) {
                    t.solve(new Value(Value.REFERENCE, 0x7f000000 | type << 16 | i, null), want(320, "de-DE"));
                    t.name(0x7f000000 | type << 16 | i);
                }
            }
        } catch (SourceException e) {
            Check.that(!e.getMessage().isEmpty(), "a reason");
        }
    }

    /** A list that is far too long or too deep ends with a message and not with an error. */
    @Test
    public void traps() throws IOException {
        MadeApk.Tag top = new MadeApk.Tag("manifest", "package", "a.b"), at = top;
        for (int i = 0; i < 1000; i++) {
            MadeApk.Tag next = new MadeApk.Tag("a");
            at.add(next);
            at = next;
        }
        byte[] deep = MadeApk.xml(top);
        Check.fails(SourceException.Kind.DAMAGED, () -> Xml.read(deep));
        // A reference that leads to itself.
        byte[] table = sample("garden.arsc");
        Table t = new Table(table);
        Check.same(null, t.find(0x7f0300ff, want(320, "en-US")));
        Check.same(Value.REFERENCE, t.solve(new Value(Value.REFERENCE, 0x01040001, null), want(320, "en-US")).type);
    }

    @Test
    public void json() throws SourceException {
        Json j = Json.read("{\"a\": [1, {\"b\": \"x\\u00e9\\n\"}, null, true], \"c\": -1.5e3}");
        Check.same("xé\n", j.at("a").all().get(1).at("b").text());
        Check.same(null, j.at("no").at("where").text());
        for (String s : new String[] {"", "{", "[1,", "{\"a\"}", "\"\\u12", "[".repeat(100_000), "{\"a\":1}}"}) Check.fails(SourceException.Kind.DAMAGED, () -> Json.read(s));
        Check.same("\"a\\\"\\\\\\u000a\\u0001é\"", Json.quote("a\"\\\n\u0001é"));
        Check.same("a\"\\\n\u0001é", Json.read(Json.quote("a\"\\\n\u0001é")).text());
    }

    @Test
    public void languages() {
        Check.same("de", Languages.tag("de"));
        Check.same("zh-Hant-TW", Languages.tag("zh-Hant-TW"));
        Check.same("pt-BR", Languages.tag("pt_BR"));
        Check.same(null, Languages.tag("arm64_v8a"));
        Check.same(null, Languages.tag("master"));
        Check.that(Languages.same("iw", "he") && Languages.same("in", "id") && !Languages.same("de", "en"), "old and new codes");
        Check.same("German", Languages.name("de", Locale.ENGLISH));
    }

    /** Which of two values somebody with these languages gets. */
    @Test
    public void languagesThatAreNear() throws IOException {
        String[][] all = {{"en-US", "", "en-GB"}, {"en-US", "en", ""}, {"en-PR", "", "en-AU"}, {"en-AU", "en-GB", ""}, {"en-US", "", "en-XA"}, {"en-NZ", "en-GB", "en-IN"}, {"es-MX", "es-419", "es"},
                {"es-ES", "es", "es-419"}, {"es-AR", "es-AR", "es-419"}, {"pt-AO", "pt-PT", "pt-BR"}, {"pt-AO", "pt-BR", ""}, {"zh-TW", "", "zh-CN"}, {"zh-SG", "zh-CN", "zh-TW"}, {"zh-HK", "zh-TW", "zh"},
                {"de-CH", "de", ""}, {"de-CH", "", "fr"}, {"de-CH,fr-CH", "fr", ""}, {"de-CH,fr-CH", "de-AT", "fr-CH"}, {"iw-IL", "he", ""}};
        for (String[] s : all) {
            Config good = config(s[1]), other = config(s[2]);
            Config.Want w = want(320, s[0].split(","));
            Check.that(good.beats(null, w) && good.beats(other, w) && !other.beats(good, w), String.join(" ", s));
        }
    }

    private static Config config(String tag) throws IOException {
        Locale l = Locale.forLanguageTag(tag);
        byte[] b = new byte[64];
        b[0] = 64;
        for (int i = 0; i < 2 && !l.getLanguage().isEmpty(); i++) b[8 + i] = (byte) l.getLanguage().charAt(i);
        String region = l.getCountry();
        if (region.length() == 2) for (int i = 0; i < 2; i++) b[10 + i] = (byte) region.charAt(i);
        if (region.length() == 3) {
            int x = region.charAt(0) - '0', y = region.charAt(1) - '0', z = region.charAt(2) - '0';
            b[10] = (byte) (0x80 | z << 2 | y >> 3);
            b[11] = (byte) (y << 5 | x);
        }
        return new Config(new Raw(b));
    }

    @Test
    public void androidsAnswers() {
        Check.that(Said.why(5, "INSTALL_FAILED_UPDATE_INCOMPATIBLE: Package a.b signatures do not match").contains("signed by somebody else"), "another signer");
        Check.that(Said.why(4, "INSTALL_PARSE_FAILED_NO_CERTIFICATES: none").contains("isn't signed"), "no signature");
        Check.that(Said.why(4, "INSTALL_PARSE_FAILED_SOMETHING_NEW").contains("can't read it"), "one that isn't known");
        Check.that(Said.why(6, null).contains("space"), "only a number");
        for (int i = -3; i < 20; i++) Check.that(!Said.why(i, "?").isEmpty(), "always an answer");
    }
}
