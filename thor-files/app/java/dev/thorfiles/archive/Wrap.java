package dev.thorfiles.archive;

import java.io.IOException;
import java.util.zip.CRC32;

/**
 * What a .tar is packed with. The stream is cut into pieces that several threads pack at once, and what comes out is one
 * stream again, as any other program would make it.
 */
abstract class Wrap {
    abstract void write(byte[] b, int off, int len) throws IOException;

    /** No more bytes come. */
    abstract void end() throws IOException;

    static Wrap none(Output out) {
        return new Wrap() {
            @Override
            void write(byte[] b, int off, int len) throws IOException {
                out.write(b, off, len);
            }

            @Override
            void end() {
            }
        };
    }

    /** Gathers pieces. In front of each one stands the end of the piece before it. */
    private abstract static class Pieces extends Wrap {
        private final int piece, back;
        private byte[] now;
        private int filled, known;

        Pieces(int piece, int back) {
            this.piece = piece;
            this.back = back;
            now = new byte[back + piece];
        }

        /** The piece is in b from the place back on. Of what stands in front of it, known bytes count. */
        abstract void hand(byte[] b, int len, int known) throws IOException;

        @Override
        void write(byte[] b, int off, int len) throws IOException {
            while (len > 0) {
                if (filled == piece) next();
                int n = Math.min(len, piece - filled);
                System.arraycopy(b, off, now, back + filled, n);
                filled += n;
                off += n;
                len -= n;
            }
        }

        /** Hands out what is there. */
        final void next() throws IOException {
            if (filled == 0) return;
            byte[] b = now;
            now = new byte[back + piece];
            System.arraycopy(b, filled, now, 0, back);
            hand(b, filled, known);
            known = Math.min(back, known + filled);
            filled = 0;
        }
    }

    static Wrap gzip(Output out, Line line, Squeeze squeeze) throws IOException {
        // No name and no time: it is the same file each time it is made.
        out.write(new byte[] {0x1F, (byte) 0x8B, 8, 0, 0, 0, 0, 0, 0, 3});
        int back = Squeeze.LOOK_BACK;
        return new Pieces(512 << 10, back) {
            private final CRC32 sum = new CRC32();
            private long size;

            @Override
            void hand(byte[] b, int len, int known) throws IOException {
                sum.update(b, back, len);
                size += len;
                line.add(2L * b.length, () -> {
                    Buf packed = squeeze.deflate(b, back, len, known, false);
                    return () -> packed.to(out);
                });
            }

            @Override
            void end() throws IOException {
                next();
                line.end();
                new Buf(10).add(Squeeze.END).u32(sum.getValue()).u32(size).to(out);
            }
        };
    }

    /** Each piece becomes a block of its own, so that a reader can start at any of them. */
    static Wrap xz(Output out, Line line, Squeeze squeeze, int piece) throws IOException {
        byte[] flags = {0, 4};
        Buf f = new Buf(2).add(flags);
        new Buf(12).add(new byte[] {(byte) 0xFD, '7', 'z', 'X', 'Z', 0}).add(flags).u32(f.crc()).to(out);
        return new Pieces(piece, 0) {
            private final Buf list = new Buf(1024);
            private long blocks;

            @Override
            void hand(byte[] b, int len, int known) throws IOException {
                line.add(2L * b.length, () -> {
                    Buf packed = squeeze.packs(b, 0, len) ? squeeze.lzma2(b, 0, len) : Squeeze.loose(b, 0, len);
                    packed.u8(0);
                    Sum sum = Sum.crc64();
                    sum.add(b, 0, len);
                    Buf head = new Buf(32).u8(0).u8(0xC0);
                    count(head, packed.size());
                    count(head, len);
                    head.u8(0x21).u8(1).u8(Squeeze.code(squeeze.dictionary()));
                    while (head.size() % 4 != 0) head.u8(0);
                    head.array()[0] = (byte) (head.size() / 4);
                    head.u32(head.crc());
                    long size = head.size() + packed.size() + 8;
                    while (packed.size() % 4 != 0) packed.u8(0);
                    packed.add(sum.value());
                    return () -> {
                        head.to(out);
                        packed.to(out);
                        count(list, size);
                        count(list, len);
                        blocks++;
                    };
                });
            }

            @Override
            void end() throws IOException {
                next();
                line.end();
                Buf all = new Buf(list.size() + 16).u8(0);
                count(all, blocks);
                all.write(list.array(), 0, list.size());
                while (all.size() % 4 != 0) all.u8(0);
                all.u32(all.crc());
                all.to(out);
                Buf foot = new Buf(6).u32(all.size() / 4 - 1).add(flags);
                new Buf(12).u32(foot.crc()).add(foot.toByteArray()).u8('Y').u8('Z').to(out);
            }
        };
    }

    /** A number of any length, seven bits in each byte. */
    private static void count(Buf to, long v) {
        for (; v >= 0x80; v >>>= 7) to.u8((int) v | 0x80);
        to.u8((int) v);
    }
}
