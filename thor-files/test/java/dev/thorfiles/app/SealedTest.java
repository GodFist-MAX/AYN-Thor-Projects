package dev.thorfiles.app;

import dev.thorfiles.Check;
import dev.thorfiles.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Random;

import javax.crypto.AEADBadTagException;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;

public class SealedTest {
    private static final int PIECE = 64 * 1024, TAG = 16;
    private final SecretKey main = new SecretKeySpec(bytes(32, 1), "AES");

    private static byte[] bytes(int n, long seed) {
        byte[] b = new byte[n];
        new Random(seed).nextBytes(b);
        return b;
    }

    private byte[] seal(String name, byte[] value) throws IOException {
        ByteArrayOutputStream to = new ByteArrayOutputStream();
        try (Sealed.Out o = new Sealed.Out(main, name, to, () -> { })) {
            // Odd steps, so that the pieces don't end where the writes do.
            for (int i = 0; i < value.length; i += 7001) o.write(value, i, Math.min(7001, value.length - i));
        }
        return to.toByteArray();
    }

    private byte[] open(String name, byte[] sealed) throws IOException {
        ByteArrayOutputStream all = new ByteArrayOutputStream();
        byte[] part = new byte[5003];
        try (InputStream in = new Sealed.In(main, name, new ByteArrayInputStream(sealed))) {
            for (int n; (n = in.read(part)) > 0; ) all.write(part, 0, n);
        }
        return all.toByteArray();
    }

    @Test
    public void aValueComesBack() throws Exception {
        for (int n : new int[] {0, 1, 100, 16000}) {
            byte[] v = bytes(n, n);
            Check.that(Arrays.equals(v, Sealed.open(main, "a/password", Sealed.seal(main, "a/password", v))), n + " bytes");
        }
    }

    @Test
    public void twoSealsOfOneValueDiffer() throws Exception {
        byte[] v = "the same".getBytes(StandardCharsets.UTF_8);
        Check.that(!Arrays.equals(Sealed.seal(main, "a", v), Sealed.seal(main, "a", v)), "a new nonce each time");
    }

    @Test
    public void aValueBelongsToItsNameAndKey() throws Exception {
        byte[] sealed = Sealed.seal(main, "a/password", bytes(20, 2));
        Check.fails(AEADBadTagException.class, () -> Sealed.open(main, "b/password", sealed));
        Check.fails(AEADBadTagException.class, () -> Sealed.open(new SecretKeySpec(bytes(32, 9), "AES"), "a/password", sealed));
        for (int i = 0; i < sealed.length; i++) {
            byte[] bad = sealed.clone();
            bad[i] ^= 1;
            Check.fails(AEADBadTagException.class, () -> Sealed.open(main, "a/password", bad));
        }
    }

    @Test
    public void streamsOfAllLengthsComeBack() throws Exception {
        for (int n : new int[] {0, 1, PIECE - 1, PIECE, PIECE + 1, 2 * PIECE, 3 * PIECE + 77}) {
            byte[] v = bytes(n, n);
            Check.that(Arrays.equals(v, open("draft", seal("draft", v))), n + " bytes");
        }
    }

    @Test
    public void aCutStreamIsNoticed() throws Exception {
        byte[] sealed = seal("draft", bytes(3 * PIECE, 3));
        int head = sealed.length - 3 * (PIECE + TAG);
        for (int cut : new int[] {1, TAG, PIECE, PIECE + TAG, PIECE + TAG + 1, 2 * (PIECE + TAG), sealed.length - head}) {
            Check.fails(IOException.class, () -> open("draft", Arrays.copyOf(sealed, sealed.length - cut)));
        }
        Check.fails(IOException.class, () -> open("draft", Arrays.copyOf(sealed, 10)));
        Check.fails(IOException.class, () -> open("draft", new byte[0]));
    }

    @Test
    public void swappedAndChangedPiecesAreNoticed() throws Exception {
        byte[] v = bytes(3 * PIECE, 4), sealed = seal("draft", v);
        int head = sealed.length - 3 * (PIECE + TAG), piece = PIECE + TAG;
        byte[] swapped = sealed.clone();
        System.arraycopy(sealed, head, swapped, head + piece, piece);
        System.arraycopy(sealed, head + piece, swapped, head, piece);
        Check.fails(IOException.class, () -> open("draft", swapped));
        byte[] more = Arrays.copyOf(sealed, sealed.length + 1);
        Check.fails(IOException.class, () -> open("draft", more));
        for (int i : new int[] {0, 4, 30, head - 1, head, head + piece + 5, sealed.length - 1}) {
            byte[] bad = sealed.clone();
            bad[i] ^= 4;
            Check.fails(IOException.class, () -> open("draft", bad));
        }
        Check.fails(IOException.class, () -> open("another", sealed));
    }

    @Test
    public void nothingOfADamagedPieceIsHandedOut() throws Exception {
        byte[] v = bytes(2 * PIECE, 5), sealed = seal("draft", v);
        sealed[sealed.length - 1] ^= 1;
        ByteArrayOutputStream got = new ByteArrayOutputStream();
        try (InputStream in = new Sealed.In(main, "draft", new ByteArrayInputStream(sealed))) {
            Check.fails(IOException.class, () -> {
                for (int b; (b = in.read()) >= 0; ) got.write(b);
            });
        }
        Check.same(PIECE, got.size());
    }
}
