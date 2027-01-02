package dev.thorfiles.apk;

import dev.thorfiles.Damage;
import dev.thorfiles.Test;
import dev.thorfiles.archive.MadeZip;
import dev.thorfiles.archive.MemorySource;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Sources;
import dev.thorfiles.fs.Spot;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;

/** App packages with random damage. Whoever opens one sees what Android would see, or reads what is wrong with it. */
public final class DamagedAppsTest {
    private static final Device HERE = BundleTest.device(33, 420, "arm64-v8a,armeabi-v7a", "de-DE", "en-US");

    private static void look(Apk a) {
        Wants.all(a, 33, Wants.usual());
    }

    private static void fine(SourceException e) throws SourceException {
        if (!Damage.fine(e)) throw e;
    }

    @Test(seconds = 120)
    public void manifests() throws IOException {
        for (byte[] good : new byte[][] {ApkTest.sample("manifest.xml"), MadeApk.xml(MadeApk.manifest("a.b", 1, "x", "android:sharedUserId", 0x7f010000L).add(MadeApk.sdk(21, 22)), true)}) {
            new Damage("manifest", good).step(4).rounds(1500, (b, r, stop) -> {
                try {
                    XmlText.of(Xml.read(b), null, id -> null);
                } catch (SourceException e) {
                    fine(e);
                }
                look(ApkTest.apk(new MadeZip().file(Apk.MANIFEST, b).file(Looks.TABLE, ApkTest.sample("garden.arsc")).bytes()));
            });
        }
    }

    @Test(seconds = 120)
    public void tables() throws IOException {
        byte[] made = MadeApk.table(new MadeApk.Own(0x7f010000, 0, "a"), new MadeApk.Own(0x7f010001, 26, 0x7f010000L), new MadeApk.Own(0x7f010002, 33, 7));
        for (byte[] good : new byte[][] {ApkTest.sample("garden.arsc"), made}) {
            new Damage("table", good).step(4).rounds(1500, (b, r, stop) -> {
                Table.system(b);
                Table t = new Table(b);
                Config.Want want = ApkTest.want(420, "de-DE", "en-US");
                for (int type = 0; type < 12; type++) {
                    for (int i = 0; i < 12; i++) {
                        int id = 0x7f000000 | type << 16 | i;
                        try {
                            t.name(id);
                            t.solve(new Value(Value.REFERENCE, id, null), want);
                            XmlText.of(Xml.read(ApkTest.sample("icon.xml")), t, x -> null);
                        } catch (SourceException e) {
                            fine(e);
                        }
                    }
                }
            });
        }
    }

    @Test(seconds = 120)
    public void lists() throws IOException {
        new Damage("toc.pb", ApkTest.sample("garden.toc")).rounds(3000, (b, r, stop) -> new Toc(b).parts(HERE));
        String json = "{\"a\":[1,-2.5e3,{\"b\":\"\\u00e9\\n\",\"c\":null}],\"expansions\":[{\"file\":\"x\",\"install_path\":\"y\"}],\"d\":{\"e\":{\"f\":[[[true]]]}}}";
        new Damage("manifest.json", json.getBytes(StandardCharsets.UTF_8)).rounds(3000, (b, r, stop) -> Json.read(new String(b, StandardCharsets.UTF_8)));
    }

    @Test(seconds = 240)
    public void packages() throws Exception {
        byte[] plain = new MadeZip().file(Apk.MANIFEST, ApkTest.sample("manifest.xml")).file(Looks.TABLE, ApkTest.sample("garden.arsc")).file("lib/arm64-v8a/libgarden.so", "x").bytes();
        byte[] good = MadeApk.signed(plain, new MadeApk.Signer("Somebody"));
        new Damage("package", good).hot(good.length - 600, good.length).hot(good.length - 5000, good.length - 600).rounds(1000, (b, r, stop) -> {
            try (ApkFile f = ApkTest.file(b)) {
                for (String name : f.names()) {
                    try {
                        f.file(name, 1 << 20);
                    } catch (SourceException e) {
                        fine(e);
                    }
                }
                Signature.look(f, 33);
                Signature.check(f, 33, n -> { });
                look(new Apk(f));
            }
        });
    }

    @Test(seconds = 120)
    public void bundles() throws IOException {
        byte[] good = new MadeZip().file("toc.pb", ApkTest.sample("garden.toc")).file("base.apk", BundleTest.part("a.b", 1, null)).file("config.de.apk", BundleTest.part("a.b", 1, "config.de"))
                .file("manifest.json", "{\"expansions\":[{\"file\":\"x\",\"install_path\":\"Android/obb/a.b/x\"}]}").file("x", "large").file("Android/obb/a.b/y", "large").bytes();
        new Damage("bundle", good).rounds(1500, (b, r, stop) -> {
            MemorySource s = new MemorySource();
            s.files.put("/a.apks", b);
            Sources.put(s);
            try (Bundle all = Bundle.open(new Spot(s, "/a.apks"), List.of(), HERE, stop)) {
                Fit f = new Fit(all, HERE);
                f.faults();
                f.sum();
                if (all.base().apk != null) look(all.base().apk);
            } finally {
                Sources.drop(s.id());
            }
        });
    }
}
