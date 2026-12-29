package dev.crosswave.launcher.cast;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The text subtitle tracks of a Matroska file (ASS/SSA, SubRip, WebVTT), as WebVTT for casting. Cluster by cluster it
 * reads only block headers and skips over video and audio, so a 1 GB episode takes a second or two.
 */
public final class MkvSubs {
    public static final class Track {
        public final int number;
        public String codec = "", name = "", language = "und";
        public boolean isDefault = true, forced;
        public final Vtt vtt = new Vtt();
        Vtt.AssInfo info;

        Track(int number) {
            this.number = number;
        }

        boolean ass() {
            return codec.equals("S_TEXT/ASS") || codec.equals("S_TEXT/SSA");
        }
    }

    private static final int SEGMENT = 0x18538067, INFO = 0x1549A966, TIMESCALE = 0x2AD7B1, TRACKS = 0x1654AE6B,
            TRACK_ENTRY = 0xAE, TRACK_NUMBER = 0xD7, TRACK_TYPE = 0x83, CODEC_ID = 0x86, CODEC_PRIVATE = 0x63A2, NAME = 0x536E, LANGUAGE = 0x22B59C,
            LANGUAGE_BCP47 = 0x22B59D, FLAG_DEFAULT = 0x88, FLAG_FORCED = 0x55AA, CLUSTER = 0x1F43B675, TIMESTAMP = 0xE7,
            SIMPLE_BLOCK = 0xA3, BLOCK_GROUP = 0xA0, BLOCK = 0xA1, BLOCK_DURATION = 0x9B;
    private static final int SUBTITLE = 0x11;
    private static final long UNKNOWN = -1;

    private final FileChannel ch;
    private final long size;
    private final ByteBuffer small = ByteBuffer.allocate(16);
    private long scale = 1_000_000; // ns per timestamp tick
    private final Map<Integer, Track> tracks = new LinkedHashMap<>();

    private MkvSubs(FileChannel ch) throws IOException {
        this.ch = ch;
        size = ch.size();
    }

    /** The file's text subtitle tracks with their cues, or an empty list when it has none or isn't Matroska. */
    public static List<Track> read(FileChannel ch) throws IOException {
        MkvSubs m = new MkvSubs(ch);
        long[] el = m.header(0);
        if (el == null || el[0] != 0x1A45DFA3) return new ArrayList<>();
        long at = el[1] + el[2];
        while (at < m.size) {
            long[] e = m.header(at);
            if (e == null) break;
            if (e[0] == SEGMENT) {
                m.segment(e[1], e[2] == UNKNOWN ? m.size : e[1] + e[2]);
                break;
            }
            if (e[2] == UNKNOWN) break;
            at = e[1] + e[2];
        }
        return new ArrayList<>(m.tracks.values());
    }

    private void segment(long at, long end) throws IOException {
        while (at < end) {
            long[] e = header(at);
            if (e == null) return;
            long body = e[1], stop = e[2] == UNKNOWN ? end : body + e[2];
            if (e[0] == INFO) info(body, stop);
            else if (e[0] == TRACKS) tracks(body, stop);
            else if (e[0] == CLUSTER) {
                if (tracks.isEmpty()) return;
                stop = cluster(body, stop, e[2] == UNKNOWN);
            }
            at = stop;
        }
    }

    private void info(long at, long end) throws IOException {
        while (at < end) {
            long[] e = header(at);
            if (e == null) return;
            if (e[0] == TIMESCALE) scale = uint(e[1], (int) e[2]);
            at = e[1] + e[2];
        }
    }

    private void tracks(long at, long end) throws IOException {
        while (at < end) {
            long[] e = header(at);
            if (e == null) return;
            if (e[0] == TRACK_ENTRY) entry(e[1], e[1] + e[2]);
            at = e[1] + e[2];
        }
    }

    private void entry(long at, long end) throws IOException {
        int number = 0, type = 0;
        String codec = "", name = "", lang = "eng", header = null;
        boolean def = true, forced = false;
        while (at < end) {
            long[] e = header(at);
            if (e == null) return;
            int n = (int) Math.min(e[2], 4096);
            switch ((int) e[0]) {
                case TRACK_NUMBER: number = (int) uint(e[1], n); break;
                case TRACK_TYPE: type = (int) uint(e[1], n); break;
                case CODEC_ID: codec = string(e[1], n); break;
                case CODEC_PRIVATE: header = string(e[1], (int) Math.min(e[2], 1 << 16)); break;
                case NAME: name = string(e[1], n); break;
                case LANGUAGE: lang = string(e[1], n); break;
                case LANGUAGE_BCP47: lang = string(e[1], n); break;
                case FLAG_DEFAULT: def = uint(e[1], n) != 0; break;
                case FLAG_FORCED: forced = uint(e[1], n) != 0; break;
                default:
            }
            at = e[1] + e[2];
        }
        if (type != SUBTITLE || !codec.startsWith("S_TEXT/")) return;
        Track t = new Track(number);
        t.codec = codec;
        t.name = name;
        t.language = lang;
        t.isDefault = def;
        t.forced = forced;
        if (t.ass()) t.info = Vtt.AssInfo.parse(header);
        tracks.put(number, t);
    }

    /** Returns where the cluster ends (for one of unknown size, where the next top-level element starts). */
    private long cluster(long at, long end, boolean open) throws IOException {
        long base = 0;
        while (at < end) {
            long[] e = header(at);
            if (e == null) return end;
            if (open && (e[0] == CLUSTER || e[0] == 0x1C53BB6B || e[0] == 0x1254C367 || e[0] == 0x1941A469)) return at;
            long body = e[1], stop = e[2] == UNKNOWN ? end : body + e[2];
            if (e[0] == TIMESTAMP) base = uint(body, (int) e[2]);
            else if (e[0] == SIMPLE_BLOCK) block(body, e[2], base, -1);
            else if (e[0] == BLOCK_GROUP) group(body, stop, base);
            at = stop;
        }
        return end;
    }

    private void group(long at, long end, long base) throws IOException {
        long blockAt = -1, blockSize = 0, duration = -1;
        while (at < end) {
            long[] e = header(at);
            if (e == null) break;
            if (e[0] == BLOCK) {
                blockAt = e[1];
                blockSize = e[2];
            } else if (e[0] == BLOCK_DURATION) {
                duration = uint(e[1], (int) e[2]);
            }
            at = e[1] + e[2];
        }
        if (blockAt >= 0) block(blockAt, blockSize, base, duration);
    }

    private void block(long at, long size, long base, long duration) throws IOException {
        long[] tn = vint(at, false);
        if (tn == null) return;
        Track t = tracks.get((int) tn[0]);
        if (t == null) return;
        long head = at + tn[1];
        ByteBuffer b = read(head, 3);
        if (b == null) return;
        short rel = b.getShort();
        int len = (int) (size - tn[1] - 3);
        if (len <= 0 || len > 1 << 20) return;
        ByteBuffer data = read(head + 3, len);
        if (data == null) return;
        String text = new String(data.array(), 0, len, StandardCharsets.UTF_8);
        long startMs = (base + rel) * scale / 1_000_000;
        long endMs = duration > 0 ? startMs + duration * scale / 1_000_000 : startMs + 4000;
        if (t.ass()) t.vtt.addAss(startMs, endMs, text, t.info);
        else t.vtt.add(startMs, endMs, Vtt.plain(text));
    }

    // ---- EBML ----

    /** {id, body start, body size or UNKNOWN} of the element at at, or null at the end. */
    private long[] header(long at) throws IOException {
        long[] id = vint(at, true);
        if (id == null) return null;
        long[] len = vint(at + id[1], false);
        if (len == null) return null;
        return new long[] {id[0], at + id[1] + len[1], len[0]};
    }

    /** {value, length}; with keepMarker the marker bit stays (element ids), an all-ones size is UNKNOWN. */
    private long[] vint(long at, boolean keepMarker) throws IOException {
        ByteBuffer b = read(at, 1);
        if (b == null) return null;
        int first = b.get(0) & 0xFF;
        if (first == 0) return null;
        int len = Integer.numberOfLeadingZeros(first) - 23;
        if (len > 8) return null;
        ByteBuffer all = len == 1 ? b : read(at, len);
        if (all == null) return null;
        long v = keepMarker ? first : first & (0xFF >> len);
        boolean ones = (first & (0xFF >> len)) == (0xFF >> len);
        for (int i = 1; i < len; i++) {
            int x = all.get(i) & 0xFF;
            v = (v << 8) | x;
            ones &= x == 0xFF;
        }
        if (!keepMarker && ones) v = UNKNOWN;
        return new long[] {v, len};
    }

    private long uint(long at, int n) throws IOException {
        ByteBuffer b = read(at, Math.min(n, 8));
        if (b == null) return 0;
        long v = 0;
        for (int i = 0; i < Math.min(n, 8); i++) v = (v << 8) | (b.get(i) & 0xFF);
        return v;
    }

    private String string(long at, int n) throws IOException {
        ByteBuffer b = read(at, n);
        if (b == null) return "";
        String s = new String(b.array(), 0, n, StandardCharsets.UTF_8);
        int z = s.indexOf('\0');
        return z >= 0 ? s.substring(0, z) : s;
    }

    private ByteBuffer read(long at, int n) throws IOException {
        if (n < 0 || at < 0 || at + n > size) return null;
        ByteBuffer b = n <= small.capacity() ? small : ByteBuffer.allocate(n);
        b.clear();
        b.limit(n);
        while (b.hasRemaining()) {
            if (ch.read(b, at + b.position()) < 0) return null;
        }
        b.flip();
        return b;
    }
}
