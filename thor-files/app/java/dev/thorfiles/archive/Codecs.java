package dev.thorfiles.archive;

import dev.thorfiles.fs.Stop;

import java.io.IOException;

/** The ways of packing one stream of bytes, each over the packed bytes. */
final class Codecs {
    private Codecs() {
    }

    interface Start {
        Decoder at(Feed in) throws IOException;
    }

    interface Resume {
        Decoder at(Feed in, Decoder.Mark m) throws IOException;
    }

    /** A codec whose decoders each read from a feed of their own and close it. */
    static Decoder.Codec over(Bytes packed, long gap, Start start, Resume resume) {
        return new Decoder.Codec() {
            @Override
            public Decoder start(Stop stop) throws IOException {
                return open(packed.feed(stop), null);
            }

            @Override
            public Decoder resume(Decoder.Mark mark, Stop stop) throws IOException {
                return open(packed.feed(stop), mark);
            }

            private Decoder open(Feed in, Decoder.Mark mark) throws IOException {
                try {
                    return new Owner(in, mark == null ? start.at(in) : resume.at(in, mark));
                } catch (IOException | RuntimeException | Error e) {
                    in.close();
                    throw e;
                }
            }

            @Override
            public long gap() {
                return gap;
            }
        };
    }

    /** Bytes that aren't packed at all, for a filter on top of them. */
    static Decoder.Codec plain(Bytes bytes) {
        return over(bytes, 1 << 20, in -> new Plain(in, 0), (in, m) -> new Plain(in, m.at));
    }

    private static final class Plain extends Decoder {
        private final Feed in;
        private long at;

        Plain(Feed in, long at) throws IOException {
            this.in = in;
            this.at = at;
            in.seek(at);
        }

        @Override
        int read(byte[] b, int off, int len) throws IOException {
            int n = in.read(b, off, len);
            if (n > 0) at += n;
            return n;
        }

        @Override
        long at() {
            return at;
        }

        @Override
        Mark mark() {
            return new Mark(at) {
                @Override
                int cost() {
                    return 24;
                }
            };
        }
    }

    /** A filter over another codec. */
    static Decoder.Codec filter(Decoder.Codec below, int kind, byte[] properties) {
        return new Decoder.Codec() {
            @Override
            public Decoder start(Stop stop) throws IOException {
                return open(below.start(stop), null);
            }

            @Override
            public Decoder resume(Decoder.Mark mark, Stop stop) throws IOException {
                return open(below.resume(((Filters.Mark) mark).below, stop), mark);
            }

            private Decoder open(Decoder d, Decoder.Mark m) throws IOException {
                try {
                    return Filters.undo(d, kind, properties, m);
                } catch (IOException | RuntimeException | Error e) {
                    d.close();
                    throw e;
                }
            }

            @Override
            public long gap() {
                return below.gap();
            }
        };
    }

    static Decoder.Codec inflate(Bytes packed, boolean wide) {
        return over(packed, 1 << 20, in -> new Inflate(in, wide), (in, m) -> new Inflate(in, wide, (Inflate.Mark) m));
    }

    static Decoder.Codec gunzip(Bytes packed) {
        return over(packed, 1 << 20, Gunzip::new, (in, m) -> new Gunzip(in, (Gunzip.Mark) m));
    }

    static Decoder.Codec bunzip(Bytes packed) {
        return over(packed, 1 << 20, Bunzip::new, (in, m) -> new Bunzip(in, (Bunzip.Mark) m));
    }

    /** Raw LZMA, whose settings stand elsewhere. Size -1: until its own end mark. */
    static Decoder.Codec lzma(Bytes packed, int properties, int dictionary, long size) {
        return over(packed, 8 << 20, in -> Lzma.one(in, properties, dictionary, size), (in, m) -> new Lzma(in, (Lzma.Mark) m));
    }

    static Decoder.Codec lzma2(Bytes packed, int dictionary) {
        return over(packed, 8 << 20, in -> Lzma.two(in, dictionary), (in, m) -> new Lzma(in, (Lzma.Mark) m));
    }

    static Decoder.Codec xz(Bytes packed) {
        return new Xz.File(packed);
    }

    /** Closes the feed along with the decoder. */
    private static final class Owner extends Decoder {
        private final Feed in;
        private final Decoder inner;

        Owner(Feed in, Decoder inner) {
            this.in = in;
            this.inner = inner;
        }

        @Override
        int read(byte[] b, int off, int len) throws IOException {
            return inner.read(b, off, len);
        }

        @Override
        long at() {
            return inner.at();
        }

        @Override
        long taken() {
            return in.position();
        }

        @Override
        Mark mark() throws IOException {
            return inner.mark();
        }

        @Override
        long weight() {
            return inner.weight();
        }

        @Override
        Sure sure() {
            return inner.sure();
        }

        @Override
        public void close() throws IOException {
            try {
                inner.close();
            } finally {
                in.close();
            }
        }
    }
}
