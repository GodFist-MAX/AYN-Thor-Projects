package dev.thorfiles.vault;

import org.bouncycastle.crypto.generators.Argon2BytesGenerator;
import org.bouncycastle.crypto.params.Argon2Parameters;

import dev.thorfiles.fs.SourceException;

import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.Arrays;

/** From what somebody types to a key, slowly on purpose. */
public final class Password {
    /** How much work one try is. It is stored in the key file, so that every device does the same work. */
    public static final class Cost {
        public final int memory, passes, lanes;

        public Cost(int memoryKiB, int passes, int lanes) {
            this.memory = memoryKiB;
            this.passes = passes;
            this.lanes = lanes;
        }

        /** What a reader does at most, and at least. A vault from somebody else can't take all memory or run for hours. */
        boolean allowed() {
            return memory >= 8 * 1024 && memory <= 1024 * 1024 && passes >= 1 && passes <= 100 && lanes >= 1 && lanes <= 16;
        }
    }

    /** The second recommendation of RFC 9106, and the least that a new vault gets. */
    static final Cost LEAST = new Cost(64 * 1024, 3, 4);
    private static final int MOST_PASSES = 10;
    private static final long GOAL_MS = 1000;

    private Password() {
    }

    /** Takes as many passes as need about a second on this device. */
    public static Cost measure() throws SourceException {
        byte[] any = new byte[Crypto.KEY];
        long best = Long.MAX_VALUE;
        // The first run is slower, because Android still compiles the code.
        for (int i = 0; i < 2; i++) {
            long start = System.nanoTime();
            run(any, any, LEAST);
            best = Math.min(best, (System.nanoTime() - start) / 1_000_000);
        }
        long passes = LEAST.passes * GOAL_MS / Math.max(1, best);
        return new Cost(LEAST.memory, (int) Math.max(LEAST.passes, Math.min(MOST_PASSES, passes)), LEAST.lanes);
    }

    static byte[] key(char[] password, byte[] salt, Cost cost) throws SourceException {
        byte[] bytes = bytes(password);
        try {
            return run(bytes, salt, cost);
        } finally {
            Crypto.wipe(bytes);
        }
    }

    private static byte[] run(byte[] password, byte[] salt, Cost cost) throws SourceException {
        try {
            Argon2BytesGenerator argon2 = new Argon2BytesGenerator();
            argon2.init(new Argon2Parameters.Builder(Argon2Parameters.ARGON2_id)
                    .withVersion(Argon2Parameters.ARGON2_VERSION_13)
                    .withMemoryAsKB(cost.memory).withIterations(cost.passes).withParallelism(cost.lanes)
                    .withSalt(salt).build());
            byte[] key = new byte[Crypto.KEY];
            argon2.generateBytes(password, key);
            return key;
        } catch (OutOfMemoryError e) {
            throw new SourceException(SourceException.Kind.UNSUPPORTED,
                    "This vault's password check needs " + cost.memory / 1024 + " MB of free memory. Close some apps and try again.");
        }
    }

    /** As RFC 8265 says for passwords, so that every keyboard gives the same bytes for the same text. */
    static byte[] bytes(char[] password) {
        char[] text = password.clone();
        boolean plain = true;
        for (int i = 0; i < text.length; i++) {
            if (Character.getType(text[i]) == Character.SPACE_SEPARATOR) text[i] = ' ';
            plain &= text[i] < 0x80;
        }
        CharSequence from = CharBuffer.wrap(text);
        // A String can't be overwritten later, so there is only one if the text has more than plain letters.
        if (!plain) from = Normalizer.normalize(from, Normalizer.Form.NFC);
        ByteBuffer b = StandardCharsets.UTF_8.encode(CharBuffer.wrap(from));
        byte[] out = new byte[b.remaining()];
        b.get(out);
        Arrays.fill(b.array(), (byte) 0);
        Arrays.fill(text, '\0');
        return out;
    }
}
