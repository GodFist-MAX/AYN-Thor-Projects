package dev.thorfiles.vault;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.SourceException.Kind;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;

public class PasswordTest {
    static final Password.Cost QUICK = new Password.Cost(8 * 1024, 1, 1);

    private static byte[] bytes(String password) {
        return Password.bytes(password.toCharArray());
    }

    private static byte[] utf8(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    @Test
    public void everyKeyboardGivesTheSameBytes() {
        Check.same(utf8("plain text"), bytes("plain text"));
        Check.same(utf8("caf\u00e9"), bytes("cafe\u0301"), "an é from two signs");
        Check.same(utf8("caf\u00e9"), bytes("caf\u00e9"), "an é from one sign");
        Check.same(utf8("a b c d"), bytes("a\u00a0b\u2003c\u3000d"), "other kinds of space");
        Check.same(utf8("🔑 und 東京"), bytes("🔑 und 東京"));
        Check.same(utf8("\uff21"), bytes("\uff21"), "a wide A stays one");
        Check.same(utf8(" A a "), bytes(" A a "), "nothing is cut off or made small");
        Check.same(new byte[0], bytes(""));
        char[] typed = "left alone\u00a0".toCharArray();
        Password.bytes(typed);
        Check.same("left alone\u00a0", new String(typed), "what the caller gave");
    }

    @Test
    public void onlyTheRightPasswordOpensTheKeyFile() throws Exception {
        byte[] master = Crypto.random(32), vault = Crypto.random(16);
        String right = "Grüne Äpfel 7";
        KeyFile k = KeyFile.read(KeyFile.make(vault, 3, master, right.toCharArray(), QUICK).bytes());
        Check.same(vault, k.vault);
        Check.same(3, k.changes);
        Check.same(master, k.open(right.toCharArray()));
        Check.same(master, k.open("Gru\u0308ne\u00a0A\u0308pfel 7".toCharArray()), "typed on another keyboard");
        for (String wrong : new String[] {"", " ", "Grüne Äpfel 8", "grüne Äpfel 7", "Grüne  Äpfel 7", " Grüne Äpfel 7", "Grüne Äpfel 7 ",
                "Grüne Äpfel", "Grune Apfel 7", "Grüne Äpfel 7\0", "x".repeat(100_000)}) {
            Check.same(null, k.open(wrong.toCharArray()), "“" + wrong.substring(0, Math.min(20, wrong.length())) + "”");
        }
        String longOne = "lang ".repeat(20_000);
        Check.same(master, KeyFile.make(vault, 0, master, longOne.toCharArray(), QUICK).open(longOne.toCharArray()), "a very long one");
    }

    @Test
    public void everyKeyFileIsAnotherOne() throws Exception {
        byte[] master = Crypto.random(32), vault = Crypto.random(16);
        byte[] a = KeyFile.make(vault, 0, master, "same".toCharArray(), QUICK).bytes();
        byte[] b = KeyFile.make(vault, 0, master, "same".toCharArray(), QUICK).bytes();
        Check.that(!Arrays.equals(Arrays.copyOfRange(a, 44, 136), Arrays.copyOfRange(b, 44, 136)), "salt, nonce and key differ");
    }

    /** A changed byte is found without the password. Somebody who also writes a new SHA-256 is found by the tag. */
    @Test
    public void everyByteOfTheKeyFileCounts() throws Exception {
        byte[] good = KeyFile.make(Crypto.random(16), 0, Crypto.random(32), "right".toCharArray(), QUICK).bytes();
        Check.same(168, good.length);
        for (int i = 0; i < good.length; i++) {
            byte[] b = good.clone();
            b[i] ^= 1 << i % 8;
            SourceException e = Check.fails(SourceException.class, () -> KeyFile.read(b));
            Check.that(e.kind == Kind.DAMAGED || i < 8, "byte " + i + ": " + e.kind);
            if (i >= 136) continue;
            System.arraycopy(MessageDigest.getInstance("SHA-256").digest(Arrays.copyOf(b, 136)), 0, b, 136, 32);
            KeyFile k;
            try {
                k = KeyFile.read(b);
            } catch (SourceException refused) {
                continue;
            }
            // Large numbers would only make this test slow: the work is done before anything can be compared.
            if (k.cost.memory > 65536 || k.cost.passes > 20) continue;
            Check.same(null, k.open("right".toCharArray()), "byte " + i + " with a new SHA-256");
        }
        for (int n = 0; n < good.length; n++) {
            byte[] cut = Arrays.copyOf(good, n);
            Check.fails(SourceException.class, () -> KeyFile.read(cut));
        }
        Check.fails(Kind.DAMAGED, () -> KeyFile.read(Arrays.copyOf(good, 169)));
    }

    /** Somebody else's vault must not take all memory or run for hours. */
    @Test
    public void tooMuchWorkIsRefused() throws Exception {
        int[][] bad = {{2_000_000, 3, 4}, {1024, 3, 4}, {0, 3, 4}, {-1, 3, 4}, {65536, 0, 4}, {65536, 101, 4}, {65536, -1, 4}, {65536, 3, 0}, {65536, 3, 17}};
        for (int[] c : bad) Check.that(!new Password.Cost(c[0], c[1], c[2]).allowed(), Arrays.toString(c));
        Check.that(new Password.Cost(1024 * 1024, 100, 16).allowed(), "the most");
        Check.that(QUICK.allowed(), "the least");
        byte[] good = KeyFile.make(Crypto.random(16), 0, Crypto.random(32), "right".toCharArray(), QUICK).bytes();
        good[36] = 1; // 16,777,217 passes
        System.arraycopy(MessageDigest.getInstance("SHA-256").digest(Arrays.copyOf(good, 136)), 0, good, 136, 32);
        Check.fails(Kind.DAMAGED, () -> KeyFile.read(good));
    }

    @Test
    public void theDeviceDecidesHowSlow() throws Exception {
        Password.Cost c = Password.measure();
        Check.same(65536, c.memory);
        Check.same(4, c.lanes);
        Check.that(c.passes >= 3 && c.passes <= 10, c.passes + " passes");
    }
}
