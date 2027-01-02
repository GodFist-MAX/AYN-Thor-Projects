package dev.thorfiles.apk;

import com.android.apksig.ApkSigner;
import com.android.apksig.KeyConfig;
import com.android.apksig.SigningCertificateLineage;
import com.android.apksig.util.DataSink;
import com.android.apksig.util.DataSource;
import com.android.apksig.util.DataSources;
import com.android.apksig.util.ReadableDataSink;

import dev.thorfiles.archive.MadeZip;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.security.spec.ECGenParameterSpec;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/** Builds app packages for tests: compiled manifests, signatures with keys that are made on the spot, and files that are wrong on purpose. */
final class MadeApk {
    private static final Map<String, Integer> IDS = Map.ofEntries(Map.entry("label", 0x01010001), Map.entry("icon", 0x01010002), Map.entry("name", 0x01010003),
            Map.entry("permission", 0x01010006), Map.entry("debuggable", 0x0101000f), Map.entry("minSdkVersion", 0x0101020c), Map.entry("versionCode", 0x0101021b),
            Map.entry("versionName", 0x0101021c), Map.entry("targetSdkVersion", 0x01010270), Map.entry("maxSdkVersion", 0x01010271), Map.entry("testOnly", 0x01010272),
            Map.entry("required", 0x0101028e), Map.entry("isFeatureSplit", 0x0101055b), Map.entry("versionCodeMajor", 0x01010576), Map.entry("isSplitRequired", 0x01010591),
            Map.entry("requiredSplitTypes", 0x0101064e), Map.entry("splitTypes", 0x0101064f), Map.entry("sharedUserId", 0x0101000b), Map.entry("resource", 0x01010025),
            Map.entry("exported", 0x01010010), Map.entry("allowBackup", 0x01010280), Map.entry("hasCode", 0x0101000c), Map.entry("requiredFeature", 0x01010554));

    private MadeApk() {
    }

    /**
     * A tag with its attributes, "android:name", "value" and so on. Numbers, true and false become what they are, a long is a reference,
     * and a {@link Value} says itself what it is. The attributes keep their order, while real packages have them in the order of their numbers.
     */
    static final class Tag {
        final String name;
        final List<Object> attributes;
        final List<Tag> children = new ArrayList<>();

        Tag(String name, Object... attributes) {
            this.name = name;
            this.attributes = Arrays.asList(attributes);
        }

        Tag add(Tag... more) {
            children.addAll(Arrays.asList(more));
            return this;
        }
    }

    /** The manifest of an app, or of one of its parts if this has a name. */
    static Tag manifest(String id, int code, String part, Object... more) {
        List<Object> all = new ArrayList<>(Arrays.asList("package", id, "android:versionCode", code));
        if (part != null) all.addAll(Arrays.asList("split", part));
        all.addAll(Arrays.asList(more));
        return new Tag("manifest", all.toArray());
    }

    static Tag sdk(int min, int target) {
        return new Tag("uses-sdk", "android:minSdkVersion", min, "android:targetSdkVersion", target);
    }

    static byte[] xml(Tag top) {
        return xml(top, false);
    }

    /** @param wide whether the texts take two bytes a letter, as in older packages */
    static byte[] xml(Tag top, boolean wide) {
        List<String> texts = new ArrayList<>();
        List<Integer> ids = new ArrayList<>();
        ids(top, texts, ids);
        ByteArrayOutputStream tags = new ByteArrayOutputStream();
        int prefix = text(texts, "android"), space = text(texts, Xml.ANDROID);
        chunk(tags, 0x0100, 16, 1, -1, prefix, space);
        write(top, texts, ids, space, tags);
        chunk(tags, 0x0101, 16, 1, -1, prefix, space);

        ByteArrayOutputStream all = new ByteArrayOutputStream(), numbers = new ByteArrayOutputStream();
        for (int id : ids) MadeZip.number(numbers, id, 4);
        byte[] pool = pool(texts, wide);
        header(all, 3, 8, 8 + pool.length + 8 + numbers.size() + tags.size());
        all.writeBytes(pool);
        header(all, 0x0180, 8, 8 + numbers.size());
        all.writeBytes(numbers.toByteArray());
        all.writeBytes(tags.toByteArray());
        return all.toByteArray();
    }

    /** The names of attributes with numbers come first, in the order of the numbers' list. */
    private static void ids(Tag t, List<String> texts, List<Integer> ids) {
        for (int i = 0; i < t.attributes.size(); i += 2) {
            String s = (String) t.attributes.get(i);
            if (!s.startsWith("android:") || texts.contains(s.substring(8))) continue;
            texts.add(s.substring(8));
            ids.add(IDS.get(s.substring(8)));
        }
        for (Tag c : t.children) ids(c, texts, ids);
    }

    private static int text(List<String> texts, String s) {
        int i = texts.lastIndexOf(s);
        if (i < 0) texts.add(s);
        return i < 0 ? texts.size() - 1 : i;
    }

    private static void write(Tag t, List<String> texts, List<Integer> ids, int space, ByteArrayOutputStream to) {
        int n = t.attributes.size() / 2, name = text(texts, t.name);
        header(to, 0x0102, 16, 36 + 20 * n);
        for (int v : new int[] {1, -1, -1, name, 20 << 16 | 20, n, 0}) MadeZip.number(to, v, 4);
        for (int i = 0; i < t.attributes.size(); i += 2) {
            String s = (String) t.attributes.get(i);
            Object v = t.attributes.get(i + 1);
            boolean android = s.startsWith("android:");
            int raw = v instanceof String ? text(texts, (String) v) : -1, type = v instanceof String ? 3 : v instanceof Boolean ? 0x12 : v instanceof Long ? 1 : 0x10;
            int data = v instanceof String ? raw : v instanceof Boolean ? (Boolean) v ? -1 : 0 : v instanceof Value ? ((Value) v).data : ((Number) v).intValue();
            if (v instanceof Value) type = ((Value) v).type;
            for (int x : new int[] {android ? space : -1, android ? texts.indexOf(s.substring(8)) : text(texts, s), raw, type << 24 | 8, data}) MadeZip.number(to, x, 4);
        }
        for (Tag c : t.children) write(c, texts, ids, space, to);
        chunk(to, 0x0103, 16, 1, -1, -1, name);
    }

    private static void length(ByteArrayOutputStream to, int n) {
        if (n > 127) to.write(n >> 8 | 128);
        to.write(n);
    }

    private static void header(ByteArrayOutputStream to, int type, int head, int size) {
        MadeZip.number(to, head << 16 | type, 4);
        MadeZip.number(to, size, 4);
    }

    private static void chunk(ByteArrayOutputStream to, int type, int head, int... values) {
        header(to, type, head, 8 + 4 * values.length);
        for (int v : values) MadeZip.number(to, v, 4);
    }

    private static byte[] pool(List<String> texts, boolean wide) {
        ByteArrayOutputStream pool = new ByteArrayOutputStream(), all = new ByteArrayOutputStream();
        List<Integer> at = new ArrayList<>();
        for (String s : texts) {
            at.add(pool.size());
            if (wide) {
                MadeZip.number(pool, s.length(), 2);
                pool.writeBytes(s.getBytes(StandardCharsets.UTF_16LE));
                MadeZip.number(pool, 0, 2);
                continue;
            }
            byte[] b = s.getBytes(StandardCharsets.UTF_8);
            length(pool, s.length());
            length(pool, b.length);
            pool.writeBytes(b);
            pool.write(0);
        }
        while (pool.size() % 4 != 0) pool.write(0);
        header(all, 1, 28, 28 + 4 * at.size() + pool.size());
        for (int v : new int[] {at.size(), 0, wide ? 0 : 0x100, 28 + 4 * at.size(), 0}) MadeZip.number(all, v, 4);
        for (int v : at) MadeZip.number(all, v, 4);
        all.writeBytes(pool.toByteArray());
        return all.toByteArray();
    }

    /** The pieces that a compiled file consists of: its texts, the numbers of its attributes, and then the tags one by one. */
    static List<byte[]> pieces(byte[] xml) {
        List<byte[]> all = new ArrayList<>();
        ByteBuffer b = ByteBuffer.wrap(xml).order(ByteOrder.LITTLE_ENDIAN);
        for (int at = 8, n; at < xml.length; at += n) {
            n = b.getInt(at + 4);
            all.add(Arrays.copyOfRange(xml, at, at + n));
        }
        return all;
    }

    static byte[] join(List<byte[]> pieces) {
        ByteArrayOutputStream all = new ByteArrayOutputStream();
        int size = 8;
        for (byte[] p : pieces) size += p.length;
        header(all, 3, 8, size);
        for (byte[] p : pieces) all.writeBytes(p);
        return all.toByteArray();
    }

    /** One value of an app: its number, such as 0x7f010000, for which version of Android it is, or 0 for all, and what it is. */
    static final class Own {
        final int id, sdk;
        final Object value;

        Own(int id, int sdk, Object value) {
            this.id = id;
            this.sdk = sdk;
            this.value = value;
        }
    }

    /** The table of an app with these values. All of them are in the same package and of the same type. */
    static byte[] table(Own... values) {
        List<String> texts = new ArrayList<>();
        int most = 0;
        TreeSet<Integer> sdks = new TreeSet<>();
        for (Own v : values) {
            most = Math.max(most, (v.id & 0xFFFF) + 1);
            sdks.add(v.sdk);
        }
        int type = values[0].id >> 16 & 0xFF;
        ByteArrayOutputStream all = new ByteArrayOutputStream();
        header(all, 0x0202, 16, 16 + 4 * most);
        for (int v : new int[] {type, most}) MadeZip.number(all, v, 4);
        for (int i = 0; i < most; i++) MadeZip.number(all, sdks.size() > 1 ? 0x400 : 0, 4);
        for (int sdk : sdks) {
            ByteArrayOutputStream places = new ByteArrayOutputStream(), entries = new ByteArrayOutputStream();
            for (int i = 0; i < most; i++) {
                int at = -1;
                for (Own v : values) {
                    if ((v.id & 0xFFFF) != i || v.sdk != sdk) continue;
                    at = entries.size();
                    boolean s = v.value instanceof String;
                    for (int x : new int[] {8, 0}) MadeZip.number(entries, x, 2);
                    MadeZip.number(entries, 0, 4);
                    MadeZip.number(entries, 8, 2);
                    entries.write(0);
                    entries.write(s ? 3 : v.value instanceof Long ? 1 : 0x10);
                    MadeZip.number(entries, s ? text(texts, (String) v.value) : ((Number) v.value).intValue(), 4);
                }
                MadeZip.number(places, at, 4);
            }
            header(all, 0x0201, 84, 84 + places.size() + entries.size());
            for (int x : new int[] {type, most, 84 + places.size(), 64}) MadeZip.number(all, x, 4);
            byte[] config = new byte[60];
            config[20] = (byte) sdk;
            all.writeBytes(config);
            all.writeBytes(places.toByteArray());
            all.writeBytes(entries.toByteArray());
        }
        List<String> types = new ArrayList<>();
        for (int i = 1; i <= type; i++) types.add("t" + i);
        byte[] kinds = pool(types, false), keys = pool(List.of("k"), false), global = pool(texts, false);
        ByteArrayOutputStream pack = new ByteArrayOutputStream();
        header(pack, 0x0200, 288, 288 + kinds.length + keys.length + all.size());
        MadeZip.number(pack, values[0].id >>> 24, 4);
        pack.writeBytes(Arrays.copyOf("com.example".getBytes(StandardCharsets.UTF_16LE), 256));
        for (int x : new int[] {288, types.size(), 288 + kinds.length, 1, 0}) MadeZip.number(pack, x, 4);
        pack.writeBytes(kinds);
        pack.writeBytes(keys);
        pack.writeBytes(all.toByteArray());
        ByteArrayOutputStream file = new ByteArrayOutputStream();
        header(file, 0x0002, 12, 12 + global.length + pack.size());
        MadeZip.number(file, 1, 4);
        file.writeBytes(global);
        file.writeBytes(pack.toByteArray());
        return file.toByteArray();
    }

    /** A package with this manifest and some files, each with a few bytes. */
    static byte[] apk(Tag manifest, String... files) {
        return apk(xml(manifest), files);
    }

    static byte[] apk(byte[] manifest, String... files) {
        MadeZip z = new MadeZip().file("AndroidManifest.xml", manifest);
        for (String f : files) z.file(f, "made for a test: " + f);
        return z.bytes();
    }

    // Signing.

    /** Somebody who signs apps. The key is gone when the test ends. */
    static final class Signer {
        final PrivateKey key;
        final X509Certificate certificate;

        Signer(String name) throws Exception {
            KeyPairGenerator g = KeyPairGenerator.getInstance("EC");
            g.initialize(new ECGenParameterSpec("secp256r1"));
            KeyPair pair = g.generateKeyPair();
            key = pair.getPrivate();
            byte[] how = list(0x30, bytes(6, new byte[] {0x2A, (byte) 0x86, 0x48, (byte) 0xCE, 0x3D, 4, 3, 2}));
            byte[] who = list(0x30, list(0x31, list(0x30, bytes(6, new byte[] {0x55, 4, 3}), bytes(12, name.getBytes(StandardCharsets.UTF_8)))));
            byte[] when = list(0x30, bytes(0x17, "200101000000Z".getBytes(StandardCharsets.US_ASCII)), bytes(0x17, "490101000000Z".getBytes(StandardCharsets.US_ASCII)));
            byte[] says = list(0x30, bytes(2, new byte[] {7}), how, who, when, who, pair.getPublic().getEncoded());
            java.security.Signature s = java.security.Signature.getInstance("SHA256withECDSA");
            s.initSign(key);
            s.update(says);
            byte[] all = list(0x30, says, how, list(3, new byte[1], s.sign()));
            certificate = (X509Certificate) CertificateFactory.getInstance("X.509").generateCertificate(new ByteArrayInputStream(all));
        }

        private static byte[] bytes(int type, byte[] b) {
            return list(type, b);
        }

        private static byte[] list(int type, byte[]... parts) {
            ByteArrayOutputStream in = new ByteArrayOutputStream(), out = new ByteArrayOutputStream();
            for (byte[] p : parts) in.writeBytes(p);
            out.write(type);
            if (in.size() > 255) out.writeBytes(new byte[] {(byte) 0x82, (byte) (in.size() >> 8)});
            else if (in.size() > 127) out.write(0x81);
            out.write(in.size());
            out.writeBytes(in.toByteArray());
            return out.toByteArray();
        }
    }

    /** How an app is signed: which of Android's three ways, and after which other key. */
    static final class How {
        boolean first, second = true, third = true;
        int min = 24;
        Signer before;
    }

    static byte[] signed(byte[] apk, Signer who) throws Exception {
        return signed(apk, who, new How());
    }

    static byte[] signed(byte[] apk, Signer who, How how) throws Exception {
        Made out = new Made();
        List<ApkSigner.SignerConfig> all = new ArrayList<>();
        if (how.before != null) all.add(new ApkSigner.SignerConfig.Builder("old", new KeyConfig.Jca(how.before.key), Collections.singletonList(how.before.certificate)).build());
        all.add(new ApkSigner.SignerConfig.Builder("key", new KeyConfig.Jca(who.key), Collections.singletonList(who.certificate)).build());
        ApkSigner.Builder b = new ApkSigner.Builder(all).setInputApk(DataSources.asDataSource(ByteBuffer.wrap(apk))).setOutputApk(out).setMinSdkVersion(how.min)
                .setV1SigningEnabled(how.first || how.before != null).setV2SigningEnabled(how.second).setV3SigningEnabled(how.third).setV4SigningEnabled(false);
        if (how.before != null) {
            b.setSigningCertificateLineage(new SigningCertificateLineage.Builder(new SigningCertificateLineage.SignerConfig.Builder(new KeyConfig.Jca(how.before.key), how.before.certificate).build(),
                    new SigningCertificateLineage.SignerConfig.Builder(new KeyConfig.Jca(who.key), who.certificate).build()).build()).setMinSdkVersionForRotation(28);
        }
        b.build().sign();
        return out.bytes.toByteArray();
    }

    private static final class Made implements ReadableDataSink {
        final ByteArrayOutputStream bytes = new ByteArrayOutputStream();

        private DataSource all() {
            return DataSources.asDataSource(ByteBuffer.wrap(bytes.toByteArray()));
        }

        @Override
        public void consume(byte[] b, int from, int n) {
            bytes.write(b, from, n);
        }

        @Override
        public void consume(ByteBuffer b) {
            while (b.hasRemaining()) bytes.write(b.get());
        }

        @Override
        public long size() {
            return bytes.size();
        }

        @Override
        public void feed(long from, long n, DataSink to) throws IOException {
            all().feed(from, n, to);
        }

        @Override
        public ByteBuffer getByteBuffer(long from, int n) throws IOException {
            return all().getByteBuffer(from, n);
        }

        @Override
        public void copyTo(long from, int n, ByteBuffer to) throws IOException {
            all().copyTo(from, n, to);
        }

        @Override
        public DataSource slice(long from, long n) {
            return all().slice(from, n);
        }
    }
}
