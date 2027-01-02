package dev.thorfiles.vault;

import com.google.crypto.tink.subtle.Hkdf;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.fs.SourceContract;
import dev.thorfiles.fs.Stop;

import org.bouncycastle.crypto.generators.Argon2BytesGenerator;
import org.bouncycastle.crypto.params.Argon2Parameters;

import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Set;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/** The building blocks against the numbers in their standards, and the format against a second way to read and write it. */
public class KnownAnswersTest {
    static byte[] hex(String s) {
        String t = s.replace(" ", "");
        byte[] b = new byte[t.length() / 2];
        for (int i = 0; i < b.length; i++) b[i] = (byte) Integer.parseInt(t.substring(2 * i, 2 * i + 2), 16);
        return b;
    }

    private static byte[] filled(int length, int with) {
        byte[] b = new byte[length];
        Arrays.fill(b, (byte) with);
        return b;
    }

    private static byte[] ascii(String s) {
        return s.getBytes(StandardCharsets.US_ASCII);
    }

    @Test
    public void argon2id() throws Exception {
        // RFC 9106, section 5.3.
        Argon2BytesGenerator g = new Argon2BytesGenerator();
        g.init(new Argon2Parameters.Builder(Argon2Parameters.ARGON2_id).withVersion(Argon2Parameters.ARGON2_VERSION_13)
                .withMemoryAsKB(32).withIterations(3).withParallelism(4).withSalt(filled(16, 2)).withSecret(filled(8, 3))
                .withAdditional(filled(12, 4)).build());
        byte[] tag = new byte[32];
        g.generateBytes(filled(32, 1), tag);
        Check.same(hex("0d640df58d78766c08c037a34a8b53c9d01ef0452d75b65eb52520e96b01e659"), tag);

        // From the tests of the original implementation, github.com/P-H-C/phc-winner-argon2.
        Check.same(hex("09316115d5cf24ed5a15a31a3ba326e5cf32edc24702987c02b6566f61913cf7"),
                SlowKey.make("password".toCharArray(), ascii("somesalt"), new SlowKey.Cost(65536, 2, 1)));

        // What a vault uses, calculated with OpenSSL and with argon2-cffi.
        byte[] salt = new byte[32];
        for (int i = 0; i < 32; i++) salt[i] = (byte) i;
        Check.same(hex("efddf18c6af3942663d20adfc7ec977b606b34296bb02333db7a53c9a88ba3ad"),
                SlowKey.make("Grüße an 東京".toCharArray(), salt, new SlowKey.Cost(65536, 3, 4)));
    }

    @Test
    public void hkdf() throws Exception {
        // RFC 5869, A.1 to A.3.
        byte[] a = filled(22, 0x0b);
        Check.same(hex("3cb25f25faacd57a90434f64d0362f2a2d2d0a90cf1a5a4c5db02d56ecc4c5bf34007208d5b887185865"),
                Hkdf.computeHkdf("HmacSha256", a, hex("000102030405060708090a0b0c"), hex("f0f1f2f3f4f5f6f7f8f9"), 42));
        byte[] key = new byte[80], salt = new byte[80], info = new byte[80];
        for (int i = 0; i < 80; i++) {
            key[i] = (byte) i;
            salt[i] = (byte) (0x60 + i);
            info[i] = (byte) (0xb0 + i);
        }
        Check.same(hex("b11e398dc80327a1c8e7f78c596a49344f012eda2d4efad8a050cc4c19afa97c59045a99cac7827271cb41c65e590e09"
                + "da3275600c2f09b8367793a9aca3db71cc30c58179ec3e87c14c01d5c1f3434f1d87"), Hkdf.computeHkdf("HmacSha256", key, salt, info, 82));
        Check.same(hex("8da4e775a563c18f715f802a063c5a31b8a11f5c5ee1879ec3454e5f3c738d2d9d201395faa4b61a96c8"),
                Crypto.derive(a, new byte[0], "", 42));
    }

    @Test
    public void hmac() {
        // RFC 4231, cases 1 and 2. The second one in two parts, as the vault does it.
        Check.same(hex("b0344c61d8db38535ca8afceaf0bf12b881dc200c9833da726e9376c2e32cff7"), Crypto.hmac(filled(20, 0x0b), ascii("Hi There")));
        Check.same(hex("5bdcc146bf60754e6a042426089575c75a003f089d2739839dec58b964ec3843"),
                Crypto.hmac(ascii("Jefe"), ascii("what do ya want "), ascii("for nothing?")));
    }

    @Test
    public void aesGcm() {
        // Test case 16 of the specification of GCM that NIST's document builds on.
        byte[] key = hex("feffe9928665731c6d6a8f9467308308feffe9928665731c6d6a8f9467308308"), nonce = hex("cafebabefacedbaddecaf888");
        byte[] plain = hex("d9313225f88406e5a55909c5aff5269a86a7a9531534f7da2e4c303d8a318a721c3c0c95956809532fcf0e2449a6b525b16aedf5aa0de657ba637b39");
        byte[] known = hex("feedfacedeadbeeffeedfacedeadbeefabaddad2");
        byte[] sealed = hex("522dc1f099567d07f47f37a32a84427d643a8cdcbfe5c0c97598a2bd2555d1aa8cb08e48590dbb3da7b08b1056828838c5f61e6393ba7a0abcc9f662"
                + "76fc6ece0f4e1768cddf8853bb2d551b");
        Check.same(sealed, Crypto.seal(key, nonce, known, plain));
        Check.same(plain, Crypto.unseal(key, nonce, known, sealed, 0, sealed.length));
        for (int i = 0; i < sealed.length; i++) {
            byte[] b = sealed.clone();
            b[i] ^= 1;
            Check.same(null, Crypto.unseal(key, nonce, known, b, 0, b.length), "byte " + i);
        }
    }

    @Test
    public void base32() {
        // RFC 4648, section 10, in small letters and without "=".
        String[] plain = {"", "f", "fo", "foo", "foob", "fooba", "foobar"}, letters = {"", "my", "mzxq", "mzxw6", "mzxw6yq", "mzxw6ytb", "mzxw6ytboi"};
        for (int i = 0; i < plain.length; i++) {
            Check.same(letters[i], Crypto.base32(ascii(plain[i]), plain[i].length()));
            Check.same(ascii(plain[i]), Crypto.fromBase32(letters[i], plain[i].length()));
        }
        Check.same(null, Crypto.fromBase32("mz", 1), "bits that belong to nothing");
        Check.same(null, Crypto.fromBase32("MY", 1), "capital letters");
        Check.same(null, Crypto.fromBase32("m1", 1), "a sign that isn't used");
        Check.same(null, Crypto.fromBase32("mya", 1), "too long");
    }

    // The contents of a file again, from the description in VAULT.md and with nothing but AES-GCM and HMAC

    private static byte[] fileKey(byte[] contentKey, byte[] header, Id id) {
        byte[] first = Crypto.hmac(Arrays.copyOfRange(header, 1, 33), contentKey);
        return Crypto.hmac(first, id.bytes, new byte[] {1});
    }

    private static byte[] piece(int mode, byte[] key, byte[] header, int i, boolean last, byte[] in, int at, int length) throws Exception {
        byte[] nonce = ByteBuffer.allocate(12).put(header, 33, 7).putInt(i).put((byte) (last ? 1 : 0)).array();
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(mode, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, nonce));
        return c.doFinal(in, at, length);
    }

    /** With the borders of the pieces, and with ends that lie on a multiple of 4,096 or right beside one. */
    private static final int[] SIZES = {0, 1, 15, 16, 17, 4079, 4080, 4081, 61423, 61424, 61425, 65488, 65489, 61424 + 65519, 61424 + 65520, 61424 + 65521, 300_000};

    /** Where the contents of a file end on the storage: every piece has 16 bytes more than what is in it. */
    private static int end(int size) {
        return 4096 + size + 16 * (size <= 61424 ? 1 : 1 + (size - 61424 + 65519) / 65520);
    }

    @Test
    public void contentsReadByHand() throws Exception {
        byte[] contentKey = Crypto.random(32);
        for (int size : SIZES) {
            FakeDisk d = new FakeDisk();
            Id id = Id.random();
            byte[] plain = SourceContract.bytes(size, size), header = new byte[40];
            try (Disk.Handle h = d.open("f", Disk.Mode.NEW)) {
                OutputStream out = new Contents(contentKey).writer(h, id, header);
                Check.same((byte) 40, header[0], "it is there from the start");
                // In uneven steps, as it comes from a slow source.
                for (int at = 0, step = 1; at < size; at += step, step = step * 3 + 1) out.write(plain, at, Math.min(step, size - at));
                out.close();
            }
            byte[] file = d.get("f");
            int end = end(size), pieces = (end + 65535) / 65536;
            // The second label comes after that, at a multiple of 4,096.
            Check.same((end + 4095) / 4096 * 4096, file.length, "length of a file with " + size + " bytes");
            Check.same(Contents.sealedSize(size), file.length + 4096L);
            Check.same((long) end, Contents.end(size));
            Check.same(new byte[file.length - end], Arrays.copyOfRange(file, end, file.length), "only zeros in between");
            Check.same(new byte[4096], Arrays.copyOf(file, 4096), "the place of the first label");
            byte[] key = fileKey(contentKey, header, id);
            ByteArrayOutputStream got = new ByteArrayOutputStream();
            for (int i = 0; i < pieces; i++) {
                int from = i == 0 ? 4096 : i * 65536, to = Math.min(end, (i + 1) * 65536);
                byte[] one = piece(Cipher.DECRYPT_MODE, key, header, i, i == pieces - 1, file, from, to - from);
                got.write(one);
                Check.same((long) got.size(), Math.min(size, Contents.pieceEnd(got.size() - 1)), "the end of piece " + i);
            }
            Check.same(plain, got.toByteArray(), size + " bytes");
        }
    }

    @Test
    public void contentsWrittenByHand() throws Exception {
        byte[] contentKey = Crypto.random(32);
        for (int size : SIZES) {
            Id id = Id.random();
            byte[] plain = SourceContract.bytes(size, size);
            ByteBuffer file = ByteBuffer.allocate((int) Contents.sealedSize(size));
            file.position(4096);
            byte[] header = ByteBuffer.allocate(40).put((byte) 40).put(Crypto.random(39)).array(), key = fileKey(contentKey, header, id);
            for (int i = 0, at = 0; i == 0 || at < size; i++) {
                int n = Math.min(size - at, i == 0 ? 61424 : 65520);
                file.put(piece(Cipher.ENCRYPT_MODE, key, header, i, at + n == size, plain, at, n));
                at += n;
            }
            Check.same(end(size), file.position());
            Check.that(file.remaining() >= 4096 && file.remaining() < 8192, "zeros and the second label come after that");
            FakeDisk d = new FakeDisk();
            d.set("f", file.array());
            Label label = Label.file(0, id, id, "f", size, header);
            try (SeekableByteChannel in = new Contents(contentKey).reader(d.open("f", Disk.Mode.READ), label)) {
                ByteBuffer b = ByteBuffer.allocate(size + 1);
                Check.same((long) size, in.size());
                while (in.read(b) > 0) Thread.yield();
                Check.same(plain, Arrays.copyOf(b.array(), b.position()), size + " bytes");
            }
        }
    }

    @Test
    public void keysAndNamesByHand() throws Exception {
        // VAULT.md: the keys are HKDF of the master key, and a name on the storage is the start of an HMAC.
        FakeDisk d = new FakeDisk();
        Vault v = Vault.create(d, "a password".toCharArray(), new SlowKey.Cost(8192, 1, 1), "");
        v.makeFolder("/Ünder", Stop.NEVER);
        byte[] master = v.master(), vault = v.keyFile().vault;
        byte[] names = Hkdf.computeHkdf("HmacSha256", master, vault, ascii("thor-files vault 1 names"), 32);
        byte[] first = Hkdf.computeHkdf("HmacSha256", master, vault, ascii("thor-files vault 1 first folder"), 16);
        byte[] name = Arrays.copyOf(Crypto.hmac(names, first, "Ünder".getBytes(StandardCharsets.UTF_8)), 20);
        String place = "data/" + Crypto.base32(first, 16) + "/" + Crypto.base32(name, 20);
        Check.that(d.files().contains(place), place + " is there");

        byte[] key = Hkdf.computeHkdf("HmacSha256", master, vault, ascii("thor-files vault 1 labels"), 32), file = d.get(place);
        Check.same(8192, file.length);
        Check.same(Arrays.copyOf(file, 4096), Arrays.copyOfRange(file, 4096, 8192), "both labels of a new folder");
        byte[] id = label(key, file, 0, 2, first, "Ünder", 0, new byte[40]);
        Check.that(d.has("data/" + Crypto.base32(id, 16)), "the folder's own place");
        Check.same("/Ünder", v.stat("/Ünder", Stop.NEVER).path);

        // A file, with what it takes to read it: its length and the 40 bytes that its encryption starts with.
        Set<String> before = d.files();
        byte[] plain = SourceContract.bytes(70_000, 1);
        TamperTest.write(v, "/Ünder/a", plain);
        Set<String> after = d.files();
        after.removeAll(before);
        file = d.get(after.iterator().next());
        Check.same(81_920, file.length);
        Check.same(new byte[77_824 - 74_128], Arrays.copyOfRange(file, 4096 + 70_000 + 2 * 16, 77_824), "zeros up to the next multiple of 4,096");
        Check.same(Arrays.copyOf(file, 4096), Arrays.copyOfRange(file, file.length - 4096, file.length), "its second label is at its end");
        byte[] header = new byte[40], in = id;
        id = label(key, file, 0, 1, in, "a", 70_000, header);
        byte[] contents = Hkdf.computeHkdf("HmacSha256", master, vault, ascii("thor-files vault 1 contents"), 32);
        byte[] one = piece(Cipher.DECRYPT_MODE, fileKey(contents, header, new Id(id)), header, 0, false, file, 4096, 65536 - 4096);
        Check.same(Arrays.copyOf(plain, 61424), one);

        Check.that(d.files().contains("vault-" + Crypto.base32(vault, 16).substring(0, 8) + ".key"), "the key file with a name of its own");
    }

    /** Reads a label by hand, compares it with what should be in it, and returns the item's id. A file's header is copied. */
    private static byte[] label(byte[] key, byte[] file, int at, int kind, byte[] folder, String name, long size, byte[] header) throws Exception {
        Check.same("TFLABEL\1", new String(file, at, 8, StandardCharsets.US_ASCII));
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, file, at + 8, 12));
        c.updateAAD(file, at, 8);
        ByteBuffer label = ByteBuffer.wrap(c.doFinal(file, at + 20, 4076));
        Check.same(4060, label.remaining());
        Check.same((byte) kind, label.get());
        Check.same(1L, label.getLong());
        Check.that(Math.abs(System.currentTimeMillis() - label.getLong()) < 60_000, "the date");
        byte[] id = new byte[16], in = new byte[16];
        label.get(id).get(in);
        Check.same(folder, in);
        Check.same(size, label.getLong());
        label.get(header);
        Check.same((byte) (kind == 1 ? 40 : 0), header[0]);
        byte[] text = new byte[label.getShort()], left = new byte[1024 - text.length], later = new byte[2937];
        label.get(text).get(left).get(later);
        Check.same(name, new String(text, StandardCharsets.UTF_8));
        Check.same(new byte[left.length], left, "the name has 1,024 bytes");
        Check.same(new byte[2937], later, "room for later versions");
        Check.same(0, label.remaining());
        return id;
    }
}
