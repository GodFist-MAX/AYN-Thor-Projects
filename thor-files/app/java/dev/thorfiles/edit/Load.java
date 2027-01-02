package dev.thorfiles.edit;

import dev.thorfiles.fs.Stop;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.util.Arrays;

/** Makes text out of a file's bytes, and finds out how the file writes it. */
public final class Load {
    /** Hears about a long load. The text so far can be shown already. */
    public interface Progress {
        void at(long done, long total, Rope soFar);
    }

    /** Hands out a file's bytes in order; -1 at the end. */
    public interface Feed {
        int next(byte[] into) throws IOException;
    }

    public static final class Result {
        public final Rope text;
        public final Encoding encoding;
        /** The charset is a guess. */
        public final boolean guessed;
        /** The kind of line break that the file uses most. */
        public final LineEnd end;
        /** It uses more than one kind. Lines that aren't changed keep theirs. */
        public final boolean mixedEnds;
        /** How many places can't be read in this encoding. Their bytes stay as they are. */
        public final long broken;
        /** Saving would change what can't be read, because this encoding has to be written as a whole. */
        public final boolean fragile;
        final long firstBroken, wide;

        private Result(Rope text, Encoding encoding, boolean guessed, long[] ends, long broken, boolean fragile, long firstBroken, long wide) {
            this.text = text;
            this.encoding = encoding;
            this.guessed = guessed;
            end = LineEnd.most(ends);
            int kinds = 0;
            for (long n : ends) if (n > 0) kinds++;
            mixedEnds = kinds > 1;
            this.broken = broken;
            this.fragile = fragile;
            this.firstBroken = firstBroken;
            this.wide = wide;
        }
    }

    /** How much of a file the search for its encoding looks at. */
    private static final int SAMPLE = 1 << 18;
    private static final int BLOCK = 1 << 18;
    private static final long EVERY_NS = 120_000_000L;

    private Load() {
    }

    /** Loads bytes that are all there. */
    public static Result load(Bytes bytes, Encoding.Guess guess, Progress progress, Stop stop) throws IOException {
        return load(bytes, feed(bytes), bytes.size(), guess, progress, stop);
    }

    public static Feed feed(Bytes bytes) {
        long[] at = {0};
        return into -> {
            int n = (int) Math.min(into.length, bytes.size() - at[0]);
            if (n <= 0) return -1;
            bytes.read(at[0], into, 0, n);
            at[0] += n;
            return n;
        };
    }

    /**
     * Loads bytes while they arrive. What the feed has handed out can be read from bytes at once. total is -1 if it
     * isn't known. Gives null when the bytes are no text in any encoding.
     */
    public static Result load(Bytes bytes, Feed feed, long total, Encoding.Guess guess, Progress progress, Stop stop) throws IOException {
        byte[] head = new byte[SAMPLE];
        int n = 0;
        boolean whole = false;
        while (n < head.length) {
            byte[] into = n == 0 ? head : new byte[head.length - n];
            int k = feed.next(into);
            if (k < 0) {
                whole = true;
                break;
            }
            if (into != head) System.arraycopy(into, 0, head, n, k);
            n += k;
            stop.check();
        }
        Encoding.Found f = Encoding.find(head, n, whole, guess);
        if (f.encoding == null) return null;
        Result r = as(bytes, head, n, feed, total, f.encoding, f.guessed, progress, stop);
        if (r.broken == 0 || f.encoding.hasMark() || f.encoding.shape != Encoding.Shape.UTF8) return r;
        if (r.firstBroken < SAMPLE / 2 || r.wide > 8 && r.broken * 20 < r.wide) return r;
        // The start was plain ASCII, and the first other character only comes later. Look again from there.
        int m = (int) Math.min(SAMPLE, bytes.size() - r.firstBroken);
        bytes.read(r.firstBroken, head, 0, m);
        f = Encoding.find(head, m, r.firstBroken + m == bytes.size(), guess);
        if (f.encoding == null || f.encoding.equals(r.encoding) || f.encoding.shape == Encoding.Shape.UTF16) return r;
        return as(bytes, f.encoding, f.guessed, progress, stop);
    }

    /** Loads bytes that are all there in an encoding that the user picked. */
    public static Result as(Bytes bytes, Encoding encoding, boolean guessed, Progress progress, Stop stop) throws IOException {
        byte[] head = new byte[(int) Math.min(4, bytes.size())];
        bytes.read(0, head, 0, head.length);
        // The mark in the file counts, whatever the picked encoding says about one.
        Encoding marked = Encoding.marked(head, head.length);
        boolean has = marked != null && marked.charset.equals(encoding.charset);
        Encoding e = Encoding.named(encoding.charset.name(), has);
        return as(bytes, new byte[0], 0, feed(bytes), bytes.size(), e, guessed, progress, stop);
    }

    private static Result as(Bytes bytes, byte[] head, int headSize, Feed feed, long total, Encoding e, boolean guessed,
            Progress progress, Stop stop) throws IOException {
        Original original = new Original(bytes, e);
        int skip = e.mark.length;
        Original.Scan scan = original.new Scan(skip);
        Whole all = e.shape == Encoding.Shape.WHOLE ? new Whole(e) : null;
        byte[] block = new byte[BLOCK];
        long done = 0, shown = 0;
        int n = headSize;
        byte[] b = head;
        while (true) {
            if (n > 0) {
                int off = (int) Math.min(n, Math.max(0, skip - done));
                if (all != null) all.add(b, off, n - off);
                else scan.add(b, off, n - off);
                done += n;
                long now = System.nanoTime();
                if (progress != null && (shown == 0 || now - shown > EVERY_NS)) {
                    shown = now;
                    progress.at(done, total, all != null ? null : scan.soFar());
                }
            }
            stop.check();
            b = block;
            n = feed.next(block);
            if (n < 0) break;
        }
        if (all != null) {
            Rope text = all.end();
            long[] ends = new long[3];
            text.leaves(leaf -> count(leaf.once(), ends));
            return new Result(text, e, guessed, ends, all.broken, all.broken > 0, -1, 0);
        }
        Rope text = scan.end();
        scan.finishEnds();
        return new Result(text, e, guessed, scan.ends, scan.broken, false, scan.firstBroken, scan.wide);
    }

    private static void count(String s, long[] ends) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\r' && i + 1 < s.length() && s.charAt(i + 1) == '\n') {
                ends[1]++;
                i++;
            } else if (c == '\r') {
                ends[2]++;
            } else if (c == '\n') {
                ends[0]++;
            }
        }
    }

    /** For charsets that can only be read from the start: decodes everything into memory. */
    private static final class Whole {
        private final CharsetDecoder decoder;
        private final Rope.Builder out = new Rope.Builder();
        private final CharBuffer chars = CharBuffer.allocate(8192);
        private byte[] rest = new byte[0];
        long broken;

        Whole(Encoding e) {
            decoder = e.charset.newDecoder().onMalformedInput(CodingErrorAction.REPLACE).onUnmappableCharacter(CodingErrorAction.REPLACE);
        }

        void add(byte[] b, int off, int len) {
            byte[] all = Arrays.copyOf(rest, rest.length + len);
            System.arraycopy(b, off, all, rest.length, len);
            ByteBuffer in = ByteBuffer.wrap(all);
            run(in, false);
            rest = Arrays.copyOfRange(all, in.position(), all.length);
        }

        private void run(ByteBuffer in, boolean last) {
            while (decoder.decode(in, chars, last).isOverflow()) take();
            take();
        }

        private void take() {
            chars.flip();
            for (int i = 0; i < chars.length(); i++) if (chars.charAt(i) == '\uFFFD') broken++;
            out.add(chars);
            chars.clear();
        }

        Rope end() {
            run(ByteBuffer.wrap(rest), true);
            while (decoder.flush(chars).isOverflow()) take();
            take();
            return out.done();
        }
    }
}
