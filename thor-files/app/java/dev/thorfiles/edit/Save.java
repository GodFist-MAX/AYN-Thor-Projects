package dev.thorfiles.edit;

import dev.thorfiles.fs.Stop;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharsetEncoder;
import java.nio.charset.CoderResult;
import java.nio.charset.CodingErrorAction;

/** Writes a text in its encoding. Parts that nobody changed are copied as the bytes they were. */
public final class Save {
    /** A character that the chosen encoding doesn't have. */
    public static final class Unknown extends IOException {
        /** Where it is in the text. */
        public final int at;
        public final String character;

        Unknown(int at, String character) {
            super("no such character in this encoding");
            this.at = at;
            this.character = character;
        }
    }

    private static final byte[] NOTHING = {};

    private Save() {
    }

    /** How many bytes the file will have. Throws {@link Unknown} if a character has no place in the encoding. */
    public static long size(Rope text, Encoding e, Stop stop) throws IOException {
        long[] n = {0};
        write(text, e, new OutputStream() {
            @Override
            public void write(int b) {
                n[0]++;
            }

            @Override
            public void write(byte[] b, int off, int len) {
                n[0] += len;
            }
        }, true, stop);
        return n[0];
    }

    public static void write(Rope text, Encoding e, OutputStream out, Stop stop) throws IOException {
        write(text, e, out, false, stop);
    }

    private static void write(Rope text, Encoding e, OutputStream out, boolean count, Stop stop) throws IOException {
        out.write(e.mark);
        Writer w = new Writer(e, out);
        Rope.Walk walk = new Rope.Walk(text, 0);
        for (Rope.Leaf leaf = walk.next(); leaf != null; leaf = walk.next()) {
            stop.check();
            if (leaf instanceof Original.Part && ((Original.Part) leaf).original().encoding.charset.equals(e.charset)) {
                w.finish();
                Original.Part p = (Original.Part) leaf;
                if (count) out.write(NOTHING, 0, p.size);
                else out.write(p.raw());
            } else {
                w.add(leaf.once(), walk.at);
            }
        }
        w.finish();
        out.flush();
    }

    private static final class Writer {
        private final CharsetEncoder encoder;
        private final OutputStream out;
        private final ByteBuffer bytes = ByteBuffer.allocate(16384);
        private boolean open;
        /** Half of a pair whose other half is in the next part. */
        private String half = "";

        Writer(Encoding e, OutputStream out) {
            encoder = e.charset.newEncoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT);
            this.out = out;
        }

        void add(String s, int at) throws IOException {
            open = true;
            CharBuffer in = CharBuffer.wrap(half + s);
            at -= half.length();
            half = "";
            while (true) {
                CoderResult r = encoder.encode(in, bytes, false);
                take();
                if (r.isOverflow()) continue;
                if (r.isUnderflow()) break;
                fail(r, in, at);
            }
            if (in.hasRemaining()) half = in.toString();
        }

        private void fail(CoderResult r, CharBuffer in, int at) throws IOException {
            String bad = in.subSequence(0, Math.min(in.remaining(), r.length())).toString();
            if (r.isMalformed()) {
                // Half a pair of surrogates is no character in any encoding.
                in.position(in.position() + bad.length());
                ByteBuffer b = encoder.charset().encode("\uFFFD");
                out.write(b.array(), b.arrayOffset() + b.position(), b.remaining());
                return;
            }
            throw new Unknown(at + in.position(), bad);
        }

        void finish() throws IOException {
            if (!open) return;
            CharBuffer in = CharBuffer.wrap(half);
            half = "";
            while (true) {
                CoderResult r = encoder.encode(in, bytes, true);
                take();
                if (r.isOverflow()) continue;
                if (r.isUnderflow()) break;
                fail(r, in, 0);
            }
            while (encoder.flush(bytes).isOverflow()) take();
            take();
            encoder.reset();
            open = false;
        }

        private void take() throws IOException {
            out.write(bytes.array(), 0, bytes.position());
            bytes.clear();
        }
    }
}
