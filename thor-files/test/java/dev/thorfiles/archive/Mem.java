package dev.thorfiles.archive;

import dev.thorfiles.Check;
import dev.thorfiles.fs.Stop;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;
import java.nio.file.Files;
import java.util.Random;

/** What the tests of this package share: bytes in memory, and bytes to pack. */
final class Mem {
    private Mem() {
    }

    static Bytes bytes(byte[] b) {
        return new Bytes() {
            @Override
            public long size() {
                return b.length;
            }

            @Override
            public SeekableByteChannel open(Stop stop) {
                return new ReadChannel() {
                    @Override
                    public int read(ByteBuffer to) {
                        if (at >= b.length) return -1;
                        int n = Math.min(to.remaining(), b.length - (int) at);
                        to.put(b, (int) at, n);
                        at += n;
                        return n;
                    }

                    @Override
                    public long size() {
                        return b.length;
                    }

                    @Override
                    void closed() {
                    }
                };
            }
        };
    }

    static byte[] sample(String name) throws IOException {
        return Files.readAllBytes(Check.sample("archive/" + name).toPath());
    }

    /** Bytes of one of six kinds: noise, letters, runs, repeated pieces, slow changes, or nothing but one value. */
    static byte[] data(Random r, int size) {
        byte[] b = new byte[size];
        int kind = r.nextInt(6);
        for (int i = 0; i < size; ) {
            switch (kind) {
                case 0 -> b[i++] = (byte) r.nextInt(256);
                case 1 -> b[i++] = (byte) "etaoin shrdlu".charAt(r.nextInt(13));
                case 2 -> {
                    byte v = (byte) r.nextInt(4);
                    for (int n = Math.min(size - i, 1 + r.nextInt(300)); n > 0; n--) b[i++] = v;
                }
                case 3 -> {
                    if (i > 10 && r.nextInt(3) > 0) {
                        int back = 1 + r.nextInt(Math.min(i, 40_000));
                        for (int n = Math.min(size - i, 3 + r.nextInt(400)); n > 0; n--, i++) b[i] = b[i - back];
                    } else {
                        b[i++] = (byte) r.nextInt(64);
                    }
                }
                case 4 -> b[i++] = (byte) (r.nextInt(20) == 0 ? r.nextInt(256) : i >> 3);
                default -> b[i++] = 7;
            }
        }
        return b;
    }

    static byte[] join(byte[]... all) {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        for (byte[] a : all) b.writeBytes(a);
        return b.toByteArray();
    }

    /** All that the decoder gives, in pieces of changing sizes. */
    static byte[] all(Decoder d, Random r) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] b = new byte[r.nextBoolean() ? 100_000 : 777];
        while (true) {
            int n = d.read(b, 0, 1 + r.nextInt(b.length));
            if (n < 0) return out.toByteArray();
            Check.that(n > 0, "a read gives at least one byte");
            out.write(b, 0, n);
            Check.same((long) out.size(), d.at(), "the decoder knows where it is");
        }
    }
}
