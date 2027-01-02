package dev.thorfiles.apk;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.fs.SourceException;

import java.util.List;
import java.util.Random;
import java.util.concurrent.atomic.AtomicLong;

/** Who signed an app, and whether that is true. */
public final class SignatureTest {
    private static final byte[] APP = app(34);

    private static byte[] app(int target) {
        return MadeApk.apk(MadeApk.manifest("com.example.a", 1, null).add(MadeApk.sdk(24, target)), "classes.dex", "res/a.png", "res/b.png");
    }

    private static Signature look(byte[] b, int sdk) throws Exception {
        try (ApkFile f = ApkTest.file(b)) {
            return Signature.look(f, sdk);
        }
    }

    private static Signature check(byte[] b, int sdk) throws Exception {
        try (ApkFile f = ApkTest.file(b)) {
            return Signature.check(f, sdk, null);
        }
    }

    @Test
    public void everyWayToSign() throws Exception {
        MadeApk.Signer one = new MadeApk.Signer("One");
        for (int way = 1; way < 8; way++) {
            MadeApk.How how = new MadeApk.How();
            how.first = (way & 1) != 0;
            how.second = (way & 2) != 0;
            how.third = (way & 4) != 0;
            how.min = how.first ? 21 : how.second ? 24 : 28;
            byte[] b = MadeApk.signed(app(29), one, how);
            Signature quick = look(b, 33), whole = check(b, 33);
            Check.same(null, quick.fault);
            Check.same(List.of(one.certificate), quick.signers);
            Check.that(!quick.checked, "a quick look proves nothing");
            Check.same(null, whole.fault);
            Check.same(List.of(one.certificate), whole.signers);
            Check.that(whole.checked, "checked");
        }
        Check.same("One", Signature.owner(one.certificate));
        Check.that(Signature.sum(one.certificate).matches("([0-9A-F]{2}:){31}[0-9A-F]{2}"), Signature.sum(one.certificate));
    }

    @Test
    public void notSigned() throws Exception {
        Check.that(look(APP, 33).fault.contains("isn't signed"), "the quick look");
        Check.that(check(APP, 33).fault.contains("isn't signed"), check(APP, 33).fault);
        MadeApk.How how = new MadeApk.How();
        how.first = true;
        how.second = how.third = false;
        Check.that(check(MadeApk.signed(APP, new MadeApk.Signer("One"), how), 33).fault.contains("old way"), "the oldest way alone");
    }

    /** Each byte of a package that changes after the signature has to be noticed, or must not matter to Android. */
    @Test(seconds = 120)
    public void changedAfterwards() throws Exception {
        MadeApk.Signer one = new MadeApk.Signer("One");
        byte[] b = MadeApk.signed(APP, one);
        Random r = new Random(2);
        int held = 0;
        for (int i = 0; i < 400; i++) {
            byte[] c = b.clone();
            c[r.nextInt(c.length)] ^= (byte) (1 << r.nextInt(8));
            Signature s;
            try {
                look(c, 33);
                s = check(c, 33);
            } catch (SourceException e) {
                continue;
            }
            // Filling inside of the signature's own block isn't signed.
            if (s.fault == null) {
                held++;
                Check.same(List.of(one.certificate), s.signers);
            }
        }
        Check.that(held < 200, held + " of 400 changes weren't noticed");
        byte[] c = b.clone();
        c[40] ^= 1;
        Check.that(check(c, 33).fault.contains("changed after it was signed"), check(c, 33).fault);
        Check.that(check(c, 33).detail != null, "the checker's words");
    }

    @Test
    public void whoeverMayReplaceIt() throws Exception {
        MadeApk.Signer one = new MadeApk.Signer("One"), two = new MadeApk.Signer("Two"), three = new MadeApk.Signer("Three");
        Signature same = check(MadeApk.signed(APP, one), 33), other = check(MadeApk.signed(APP, two), 33);
        Check.that(same.follows(List.of(one.certificate)), "the same one");
        Check.that(!other.follows(List.of(one.certificate)), "somebody else");
        Check.that(!same.follows(List.of()), "nobody");
        MadeApk.How how = new MadeApk.How();
        how.before = one;
        byte[] b = MadeApk.signed(APP, two, how);
        Signature turned = check(b, 33);
        Check.same(List.of(two.certificate), turned.signers);
        Check.that(turned.follows(List.of(one.certificate)) && turned.follows(List.of(two.certificate)), "a new key that the old one stands for");
        Check.that(!turned.follows(List.of(three.certificate)) && !turned.follows(List.of(one.certificate, two.certificate)), "and nobody else");
        Check.same(List.of(two.certificate), look(b, 33).signers);
    }

    /** The signature says "I am this well-known company" before anybody has checked it. */
    @Test
    public void claimsOfAnotherSigner() throws Exception {
        MadeApk.Signer one = new MadeApk.Signer("One");
        byte[] good = MadeApk.signed(APP, one), other = MadeApk.apk(MadeApk.manifest("com.example.a", 2, null).add(MadeApk.sdk(24, 34)), "classes.dex", "res/a.png", "res/c.png");
        // The block of one package, put into another one of the same length.
        Check.same(APP.length, other.length);
        try (ApkFile f = ApkTest.file(good)) {
            int block = (int) (f.list - from(APP));
            byte[] c = new byte[good.length];
            System.arraycopy(other, 0, c, 0, from(APP));
            System.arraycopy(good, from(APP), c, from(APP), block);
            System.arraycopy(other, from(APP), c, from(APP) + block, APP.length - from(APP));
            int end = c.length - 22;
            for (int i = 0; i < 4; i++) c[end + 16 + i] = (byte) (f.list >> 8 * i);
            Check.same(List.of(one.certificate), look(c, 33).signers);
            Check.that(check(c, 33).fault.contains("changed after it was signed"), check(c, 33).fault);
        }
    }

    /** Where the list of files starts. */
    private static int from(byte[] zip) {
        int at = zip.length - 6;
        return zip[at] & 255 | (zip[at + 1] & 255) << 8 | (zip[at + 2] & 255) << 16;
    }

    @Test
    public void tellsHowFarItIs() throws Exception {
        byte[] b = MadeApk.signed(APP, new MadeApk.Signer("One"));
        AtomicLong way = new AtomicLong();
        try (ApkFile f = ApkTest.file(b)) {
            Signature.check(f, 33, n -> Check.that(n > way.getAndSet(n), "on and on"));
        }
        Check.that(way.get() > APP.length / 2, way + " of " + b.length);
    }
}
