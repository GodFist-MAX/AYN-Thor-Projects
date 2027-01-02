package dev.thorfiles.net;

import static dev.thorfiles.Check.fails;
import static dev.thorfiles.Check.same;
import static dev.thorfiles.Check.that;

import com.hierynomus.security.AEADBlockCipher;
import com.hierynomus.security.Cipher.CryptMode;
import com.hierynomus.security.Mac;
import com.hierynomus.security.SecurityException;
import dev.thorfiles.Test;
import java.util.Arrays;
import java.util.Random;
import javax.crypto.spec.GCMParameterSpec;
import org.bouncycastle.crypto.engines.AESEngine;
import org.bouncycastle.crypto.macs.CMac;
import org.bouncycastle.crypto.modes.CCMBlockCipher;
import org.bouncycastle.crypto.modes.CCMModeCipher;
import org.bouncycastle.crypto.params.AEADParameters;
import org.bouncycastle.crypto.params.KeyParameter;

/** The two ciphers that are put together from the system's AES, against the standard's examples and Bouncy Castle. */
public final class SmbCiphersTest {
    private static final SmbCiphers CIPHERS = new SmbCiphers();

    private static byte[] hex(String s) {
        byte[] b = new byte[s.length() / 2];
        for (int i = 0; i < b.length; i++) b[i] = (byte) Integer.parseInt(s.substring(2 * i, 2 * i + 2), 16);
        return b;
    }

    /** RFC 4493, chapter 4. */
    @Test
    public void cmacOfTheStandard() throws Exception {
        byte[] text = hex("6bc1bee22e409f96e93d7e117393172aae2d8a571e03ac9c9eb76fac45af8e51"
            + "30c81c46a35ce411e5fbc1191a0a52eff69f2445df4f9b17ad2b417be66c3710");
        String[] macs = {"bb1d6929e95937287fa37d129b756746", "070a16b46b4d4144f79bdd9dd04a287c",
            "dfa66747de9ae63030ca32611497c827", "51f0bebf7e3b9d92fc49741779363cfe"};
        int[] lengths = {0, 16, 40, 64};
        Mac mac = CIPHERS.getMac("AesCmac");
        mac.init(hex("2b7e151628aed2a6abf7158809cf4f3c"));
        for (int i = 0; i < macs.length; i++) {
            mac.update(text, 0, lengths[i]);
            same(hex(macs[i]), mac.doFinal(), lengths[i] + " bytes");
        }
    }

    @Test
    public void cmacOfAllLengths() throws Exception {
        Random r = new Random(1);
        byte[] key = new byte[16], text = new byte[70_000];
        r.nextBytes(key);
        r.nextBytes(text);
        Mac mac = CIPHERS.getMac("AesCmac");
        mac.init(key);
        CMac other = new CMac(AESEngine.newInstance());
        other.init(new KeyParameter(key));
        for (int n = 0; n < text.length; n += n < 70 ? 1 : n < 16_300 ? 4_059 : n < 16_500 ? 1 : 9_973) {
            for (int at = 0; at < n;) {
                int k = Math.min(n - at, r.nextInt(3) == 0 ? 1 : r.nextInt(20_000));
                if (k == 1) mac.update(text[at]);
                else mac.update(text, at, k);
                at += k;
            }
            byte[] right = new byte[16];
            other.update(text, 0, n);
            other.doFinal(right, 0);
            same(right, mac.doFinal(), n + " bytes");
        }
    }

    @Test
    public void ccm() throws Exception {
        Random r = new Random(2);
        byte[] key = new byte[16], nonce = new byte[11], known = new byte[32], text = new byte[300_000];
        for (int n : new int[] {0, 1, 15, 16, 17, 31, 32, 33, 16_383, 16_384, 16_385, 300_000}) {
            r.nextBytes(key);
            r.nextBytes(nonce);
            r.nextBytes(known);
            r.nextBytes(text);
            int k = n % 3 == 0 ? known.length : n % 29;
            CCMModeCipher other = CCMBlockCipher.newInstance(AESEngine.newInstance());
            other.init(true, new AEADParameters(new KeyParameter(key), 128, nonce, Arrays.copyOf(known, k)));
            byte[] right = new byte[n + 16];
            other.doFinal(right, other.processBytes(text, 0, n, right, 0));

            AEADBlockCipher c = CIPHERS.getAEADBlockCipher("AES/CCM/NoPadding");
            c.init(CryptMode.ENCRYPT, key, new GCMParameterSpec(128, nonce));
            c.updateAAD(known, 0, k);
            byte[] first = c.update(text, 0, n / 2);
            same(null, first, "nothing comes before the end");
            byte[] sealed = c.doFinal(text, n / 2, n - n / 2);
            same(right, sealed, n + " bytes, " + k + " known");

            c = CIPHERS.getAEADBlockCipher("AES/CCM/NoPadding");
            c.init(CryptMode.DECRYPT, key, new GCMParameterSpec(128, nonce));
            c.updateAAD(known, 0, k);
            same(Arrays.copyOf(text, n), c.doFinal(sealed, 0, sealed.length), "back again");

            sealed[r.nextInt(sealed.length)] ^= 1;
            AEADBlockCipher d = CIPHERS.getAEADBlockCipher("AES/CCM/NoPadding");
            d.init(CryptMode.DECRYPT, key, new GCMParameterSpec(128, nonce));
            d.updateAAD(known, 0, k);
            fails(SecurityException.class, () -> d.doFinal(sealed, 0, sealed.length));
        }
    }

    /** What smbj asks for by name has to be there on every system. */
    @Test
    public void everythingIsThere() throws Exception {
        for (String n : new String[] {"MD4", "MD5", "SHA-512"}) that(CIPHERS.getDigest(n) != null, n);
        for (String n : new String[] {"HmacSHA256", "HMACT64"}) {
            Mac m = CIPHERS.getMac(n);
            m.init(new byte[16]);
            that(m.doFinal().length > 0, n);
        }
        com.hierynomus.security.Cipher rc4 = CIPHERS.getCipher("RC4");
        rc4.init(CryptMode.ENCRYPT, hex("0102030405"));
        byte[] stream = new byte[16];
        rc4.update(new byte[16], 0, 16, stream, 0);
        same(hex("b2396305f03dc027ccc3524a0a1118a8"), stream, "RC4, RFC 6229");
        same(hex("31d6cfe0d16ae931b73c59d7e0c089c0"), CIPHERS.getDigest("MD4").digest(), "MD4 of nothing");
    }

    @Test
    public void speed() throws Exception {
        byte[] key = new byte[16], text = new byte[256 << 10];
        for (String name : new String[] {"AesCmac", "AES/CCM/NoPadding", "AES/GCM/NoPadding"}) {
            int n = 0;
            long start = System.nanoTime(), took = 0;
            for (; took < 700_000_000L; n++) {
                if (name.equals("AesCmac")) {
                    Mac m = CIPHERS.getMac(name);
                    m.init(key);
                    m.update(text);
                    m.doFinal();
                } else {
                    AEADBlockCipher c = CIPHERS.getAEADBlockCipher(name);
                    c.init(CryptMode.ENCRYPT, key, new GCMParameterSpec(128, Arrays.copyOf(new byte[] {(byte) n, (byte) (n >> 8)}, name.contains("GCM") ? 12 : 11)));
                    c.doFinal(text, 0, text.length);
                }
                took = System.nanoTime() - start;
                if (n == 50) start = System.nanoTime();
            }
            System.out.printf("      %s: %d MB/s%n", name, (long) (n - 50) * text.length * 1000 / took);
        }
    }
}
