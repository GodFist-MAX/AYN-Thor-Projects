package dev.thorfiles.archive;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.fs.StopSwitch;
import dev.thorfiles.fs.StoppedException;

import org.tukaani.xz.ARM64Options;
import org.tukaani.xz.DeltaOptions;
import org.tukaani.xz.FilterOptions;
import org.tukaani.xz.LZMA2Options;
import org.tukaani.xz.LZMAOutputStream;
import org.tukaani.xz.X86Options;
import org.tukaani.xz.XZ;
import org.tukaani.xz.XZOutputStream;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;
import java.util.Arrays;
import java.util.Random;
import java.util.zip.CRC32;
import java.util.zip.Deflater;
import java.util.zip.GZIPOutputStream;

/** The ways of packing one stream: unpacked whole, read from the middle, damaged, cut off and stopped. */
public final class StreamsTest {
    private final Random r = new Random(20);

    private static byte[] words() throws IOException {
        return Mem.all(Codecs.gunzip(Mem.bytes(Mem.sample("words.gz"))).start(Stop.NEVER), new Random(1));
    }

    private static byte[] gz(byte[] d) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        try (GZIPOutputStream z = new GZIPOutputStream(b)) {
            z.write(d);
        }
        return b.toByteArray();
    }

    private byte[] deflate(byte[] d) {
        Deflater f = new Deflater(r.nextInt(10), true);
        f.setStrategy(new int[] {Deflater.DEFAULT_STRATEGY, Deflater.FILTERED, Deflater.HUFFMAN_ONLY}[r.nextInt(3)]);
        f.setInput(d);
        f.finish();
        byte[] b = new byte[5000];
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        while (!f.finished()) out.write(b, 0, f.deflate(b, 0, b.length, r.nextInt(5) == 0 ? Deflater.FULL_FLUSH : Deflater.NO_FLUSH));
        f.end();
        return out.toByteArray();
    }

    private byte[] xz(byte[] d) throws IOException {
        LZMA2Options o = new LZMA2Options(r.nextInt(6));
        o.setDictSize(4096 << r.nextInt(8));
        FilterOptions[] filters = switch (r.nextInt(6)) {
            case 0 -> new FilterOptions[] {new DeltaOptions(1 + r.nextInt(256)), o};
            case 1 -> new FilterOptions[] {new X86Options(), o};
            case 2 -> new FilterOptions[] {new ARM64Options(), o};
            default -> new FilterOptions[] {o};
        };
        int[] sums = {XZ.CHECK_NONE, XZ.CHECK_CRC32, XZ.CHECK_CRC64, XZ.CHECK_SHA256};
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        try (XZOutputStream z = new XZOutputStream(b, filters, sums[r.nextInt(4)])) {
            for (int at = 0, n; at < d.length; at += n) {
                n = Math.min(d.length - at, 1 + r.nextInt(60_000));
                z.write(d, at, n);
                if (r.nextInt(3) == 0) z.endBlock();
            }
        }
        return b.toByteArray();
    }

    /** Reads the whole stream, then pieces from anywhere, in any order. */
    private void check(byte[] wanted, Decoder.Codec codec, String what) throws IOException {
        try (Decoder d = codec.start(Stop.NEVER)) {
            Check.same(wanted, Mem.all(d, r), what);
        }
        long size = codec.size(Stop.NEVER);
        Check.that(size == -1 || size == wanted.length, what + " says that it has " + size + " bytes");
        try (Packed p = new Packed(closer(codec, 1000 + r.nextInt(20_000)), 3 << 20, r.nextInt(3));
             Packed.Reader one = p.reader(Stop.NEVER, null); Packed.Reader two = p.reader(Stop.NEVER, null)) {
            byte[] b = new byte[50_000];
            for (int i = 0; i < 40 && wanted.length > 0; i++) {
                Packed.Reader now = r.nextBoolean() ? one : two;
                int at = r.nextInt(wanted.length), end = Math.min(wanted.length, at + 1 + r.nextInt(b.length));
                while (at < end) {
                    int n = now.read(at, b, 0, end - at);
                    Check.that(n > 0, what + " ends at " + at);
                    Check.that(Arrays.equals(b, 0, n, wanted, at, at + n), what + " from byte " + at);
                    at += n;
                }
            }
            Check.same(-1, one.read(wanted.length, b, 0, 1), what + ", behind the end");
            Check.same(-1, two.read(wanted.length + 70_000L, b, 0, 1), what + ", far behind the end");
        }
    }

    /** The same codec with its marks closer together, so that small data has several. */
    private static Decoder.Codec closer(Decoder.Codec codec, long gap) {
        return new Decoder.Codec() {
            @Override
            public Decoder start(Stop stop) throws IOException {
                return codec.start(stop);
            }

            @Override
            public Decoder resume(Decoder.Mark mark, Stop stop) throws IOException {
                return codec.resume(mark, stop);
            }

            @Override
            public Decoder.Mark entry(long at, Stop stop) throws IOException {
                return codec.entry(at, stop);
            }

            @Override
            public long gap() {
                return gap;
            }
        };
    }

    @Test
    public void deflate() throws Exception {
        for (int i = 0; i < 60; i++) {
            byte[] d = Mem.data(r, r.nextInt(i % 20 == 0 ? 1_500_000 : 90_000));
            check(d, Codecs.inflate(Mem.bytes(deflate(d)), false), "deflate " + i);
        }
    }

    @Test
    public void gzipInPieces() throws Exception {
        for (int i = 0; i < 30; i++) {
            byte[] a = Mem.data(r, r.nextInt(90_000)), b = Mem.data(r, r.nextInt(90_000)), zeros = new byte[r.nextInt(600)];
            check(Mem.join(a, b), Codecs.gunzip(Mem.bytes(Mem.join(gz(a), gz(b), zeros))), "gz " + i);
        }
    }

    @Test
    public void bzip2() throws Exception {
        byte[] words = words();
        check(words, Codecs.bunzip(Mem.bytes(Mem.sample("words.bz2"))), "one stream");
        check(words, Codecs.bunzip(Mem.bytes(Mem.sample("words-two.bz2"))), "two streams");
    }

    @Test
    public void xz() throws Exception {
        byte[] words = words();
        check(words, Codecs.xz(Mem.bytes(Mem.sample("words.xz"))), "one block");
        check(words, Codecs.xz(Mem.bytes(Mem.sample("words-blocks.xz"))), "blocks");
        for (int i = 0; i < 40; i++) {
            byte[] a = Mem.data(r, r.nextInt(120_000)), b = Mem.data(r, r.nextInt(120_000));
            check(Mem.join(a, b), Codecs.xz(Mem.bytes(Mem.join(xz(a), new byte[4 * r.nextInt(4)], xz(b), new byte[4 * r.nextInt(4)]))), "xz " + i);
        }
    }

    /** Flags at the end that no .xz has, with a sum that fits to them. What is in front of it can be read, and the end is called damaged. */
    @Test
    public void xzWithAStrangeEnd() throws Exception {
        byte[] words = words();
        for (String name : new String[] {"words.xz", "words-blocks.xz"}) {
            for (int[] flags : new int[][] {{1, 10}, {0, 0x8A}, {0, 0x1A}, {0, 0xFF}, {0x80, 0}}) {
                byte[] b = Mem.sample(name);
                int end = b.length - 12;
                b[end + 8] = (byte) flags[0];
                b[end + 9] = (byte) flags[1];
                CRC32 c = new CRC32();
                c.update(b, end + 4, 6);
                for (int i = 0; i < 4; i++) b[end + i] = (byte) (c.getValue() >> 8 * i);
                Decoder.Codec codec = Codecs.xz(Mem.bytes(b));
                Check.same(-1L, codec.size(Stop.NEVER));
                ByteArrayOutputStream got = new ByteArrayOutputStream();
                try (Decoder d = codec.start(Stop.NEVER)) {
                    byte[] some = new byte[10_000];
                    Check.fails(SourceException.Kind.DAMAGED, () -> {
                        for (int n; (n = d.read(some, 0, some.length)) >= 0; ) got.write(some, 0, n);
                    });
                }
                Check.same(words, got.toByteArray());
            }
        }
    }

    /** Without its index, a file can still be read from its start, up to the place where it's cut. */
    @Test
    public void xzWithoutItsEnd() throws Exception {
        byte[] words = words(), cut = Arrays.copyOf(Mem.sample("words-blocks.xz"), 20_000);
        Decoder.Codec codec = Codecs.xz(Mem.bytes(cut));
        Check.same(-1L, codec.size(Stop.NEVER));
        ByteArrayOutputStream got = new ByteArrayOutputStream();
        try (Decoder d = codec.start(Stop.NEVER)) {
            byte[] b = new byte[10_000];
            Check.fails(SourceException.Kind.DAMAGED, () -> {
                for (int n; (n = d.read(b, 0, b.length)) >= 0; ) got.write(b, 0, n);
            });
        }
        Check.that(got.size() > 40_000, "only " + got.size() + " bytes came out");
        Check.same(Arrays.copyOf(words, got.size()), got.toByteArray());
    }

    @Test
    public void lzma() throws Exception {
        byte[] file = Mem.sample("words.lzma"), words = words();
        check(words, Codecs.lzma(Mem.bytes(file).piece(13, file.length), file[0] & 0xFF, (int) Feed.u32(file, 1), -1), "lzma");
        for (int i = 0; i < 20; i++) {
            byte[] d = Mem.data(r, r.nextInt(150_000));
            LZMA2Options o = new LZMA2Options(1 + r.nextInt(5));
            o.setDictSize(4096 << r.nextInt(6));
            boolean mark = r.nextBoolean();
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            try (LZMAOutputStream z = new LZMAOutputStream(b, o, mark)) {
                z.write(d);
            }
            int properties = (o.getPb() * 5 + o.getLp()) * 9 + o.getLc();
            check(d, Codecs.lzma(Mem.bytes(b.toByteArray()), properties, o.getDictSize(), mark ? -1 : d.length), "lzma " + i);
        }
    }

    /** Damaged data gives an error or, where the format has no checksum, other bytes. It never hangs or breaks the app. */
    @Test(seconds = 120)
    public void damaged() throws Exception {
        byte[] d = Arrays.copyOf(words(), 20_000), raw = deflate(d);
        LZMA2Options o = new LZMA2Options(2);
        ByteArrayOutputStream lzma = new ByteArrayOutputStream();
        try (LZMAOutputStream z = new LZMAOutputStream(lzma, o, true)) {
            z.write(d);
        }
        byte[][] packed = {gz(d), Mem.sample("words.bz2"), xz(d), Mem.sample("words-blocks.xz"), raw, lzma.toByteArray()};
        int[] silent = new int[packed.length];
        for (int i = 0; i < 1800; i++) {
            int kind = i % packed.length;
            byte[] c = packed[kind].clone();
            for (int n = 1 + r.nextInt(3); n > 0; n--) c[r.nextInt(c.length)] ^= (byte) (1 << r.nextInt(8));
            if (r.nextInt(3) == 0) c = Arrays.copyOf(c, r.nextInt(c.length));
            Bytes b = Mem.bytes(c);
            Decoder.Codec codec = switch (kind) {
                case 0 -> Codecs.gunzip(b);
                case 1 -> Codecs.bunzip(b);
                case 4 -> Codecs.inflate(b, false);
                case 5 -> Codecs.lzma(b, 93, o.getDictSize(), -1);
                default -> Codecs.xz(b);
            };
            try (Decoder x = codec.start(Stop.NEVER)) {
                byte[] to = new byte[30_000];
                long all = 0;
                for (int n; all < 20_000_000 && (n = x.read(to, 0, to.length)) >= 0; ) all += n;
                silent[kind]++;
            } catch (SourceException e) {
                Check.that(e.kind == SourceException.Kind.DAMAGED || e.kind == SourceException.Kind.UNSUPPORTED, "the kind " + e.kind);
            }
        }
        // A few bits of the heads mean nothing, such as the time in a .gz.
        for (int i = 0; i < 4; i++) Check.that(silent[i] < 15, silent[i] + " of 300 damaged files of kind " + i + " were read without an error");
    }

    /** A stop ends the work in the middle of it, and nobody else is harmed by that. */
    @Test
    public void stopped() throws Exception {
        StopSwitch stop = new StopSwitch();
        byte[] d = Mem.data(new Random(9), 6_000_000), packed = gz(d);
        int[] reads = {0};
        Bytes slow = new Bytes() {
            @Override
            public long size() {
                return packed.length;
            }

            @Override
            public SeekableByteChannel open(Stop s) throws IOException {
                SeekableByteChannel in = Mem.bytes(packed).open(s);
                return new ReadChannel() {
                    @Override
                    public int read(ByteBuffer to) throws IOException {
                        if (++reads[0] == 3) stop.stop();
                        in.position(at);
                        int n = in.read(to);
                        if (n > 0) at += n;
                        return n;
                    }

                    @Override
                    public long size() {
                        return packed.length;
                    }

                    @Override
                    void closed() {
                    }
                };
            }
        };
        try (Packed p = new Packed(Codecs.gunzip(slow), 1 << 20, 1); Packed.Reader in = p.reader(stop, null)) {
            Check.fails(StoppedException.class, () -> in.read(5_900_000, new byte[1], 0, 1));
            Check.same(3, reads[0], "reads after which it ended");
            try (Packed.Reader other = p.reader(Stop.NEVER, null)) {
                byte[] b = new byte[1];
                Check.same(1, other.read(5_900_000, b, 0, 1), "another reader goes on");
                Check.same(d[5_900_000], b[0]);
            }
        }
    }
}
