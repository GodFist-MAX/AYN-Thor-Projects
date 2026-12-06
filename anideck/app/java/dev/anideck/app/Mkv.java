package dev.anideck.app;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

/**
 * Writes a Matroska file for a downloaded episode: H.264 video, its sound and text subtitles (ASS or SubRip),
 * so the subtitles travel inside the file to any player. Samples come in roughly time order. Clusters start at
 * video key frames and the Cues index them; ExoPlayer can't seek in a file without Cues.
 */
final class Mkv {
    /** A codec this writer doesn't put in an MKV; the caller saves the episode another way. */
    static final class Unsupported extends IOException {
        Unsupported(String what) {
            super("an MKV here can't hold " + what);
        }
    }

    /** One subtitle line: when it shows and the block Matroska keeps for it (for ASS, the Dialogue fields after End). */
    static final class Cue {
        final long startUs, durationUs;
        final byte[] data;

        Cue(long startUs, long durationUs, byte[] data) {
            this.startUs = startUs;
            this.durationUs = durationUs;
            this.data = data;
        }
    }

    /** A text subtitle track: S_TEXT/ASS (header = the script's info and styles) or S_TEXT/UTF8, cues by start time. */
    static final class TextTrack {
        String codec, name, language = "und";
        byte[] header;
        boolean isDefault;
        final List<Cue> cues = new ArrayList<>();
    }

    private static final int VIDEO = 1, AUDIO = 2, TEXT = 0x11;
    private static final long NONE = Long.MIN_VALUE;
    /** Bytes kept at the front of the segment for the SeekHead, which can only be written once the Cues are. */
    private static final int SEEK_HEAD_ROOM = 96;
    /** Block times are 16-bit offsets from their cluster's time, in milliseconds. */
    private static final long MAX_OFFSET_MS = 30_000;

    private static final int ID_EBML = 0x1A45DFA3, ID_SEGMENT = 0x18538067, ID_SEEK_HEAD = 0x114D9B74, ID_SEEK = 0x4DBB,
            ID_SEEK_ID = 0x53AB, ID_SEEK_POSITION = 0x53AC, ID_VOID = 0xEC, ID_INFO = 0x1549A966, ID_TRACKS = 0x1654AE6B,
            ID_TRACK_ENTRY = 0xAE, ID_CLUSTER = 0x1F43B675, ID_TIMESTAMP = 0xE7, ID_SIMPLE_BLOCK = 0xA3,
            ID_BLOCK_GROUP = 0xA0, ID_BLOCK = 0xA1, ID_BLOCK_DURATION = 0x9B, ID_CUES = 0x1C53BB6B, ID_CUE_POINT = 0xBB,
            ID_CUE_TIME = 0xB3, ID_CUE_TRACK_POSITIONS = 0xB7, ID_CUE_TRACK = 0xF7, ID_CUE_CLUSTER_POSITION = 0xF1;

    private static final class Track {
        int number, type, width, height, channels;
        String codec, name, language = "und";
        byte[] codecPrivate;
        double rate;
        boolean isDefault = true, avc;
        long last = NONE, step;
        TextTrack text;
        int next;
    }

    private final FileChannel ch;
    private final ByteBuffer out = ByteBuffer.allocate(1 << 20);
    private final List<Track> tracks = new ArrayList<>();
    private final Buf cluster = new Buf(4 << 20), frame = new Buf(1 << 20), group = new Buf(4096), cues = new Buf(64 << 10);
    private final Random random = new Random();
    private long pos, segmentData, segmentSizeAt, durationAt, seekHeadAt, infoAt, tracksAt;
    private long clusterTime = NONE, pendingCue = NONE, endUs;
    private boolean clusterHasVideo, started;
    private int videoNumber;

    /** Writes from the channel's start; the caller closes it. */
    Mkv(FileChannel ch) {
        this.ch = ch;
    }

    /** H.264 from Annex B parameter sets (MediaFormat csd-0/csd-1); returns the track's index. */
    int addAvc(byte[] csd0, byte[] csd1, int width, int height) throws Unsupported {
        Track t = add(VIDEO, "V_MPEG4/ISO/AVC");
        t.codecPrivate = avcC(csd0, csd1);
        t.avc = true;
        t.width = width;
        t.height = height;
        if (videoNumber == 0) videoNumber = t.number;
        return t.number - 1;
    }

    /** codec: a Matroska audio codec such as A_AAC; language: ISO 639-2 or null. Returns the track's index. */
    int addAudio(String codec, byte[] codecPrivate, int rate, int channels, String language) {
        Track t = add(AUDIO, codec);
        t.codecPrivate = codecPrivate;
        t.rate = rate;
        t.channels = channels;
        if (language != null && !language.isEmpty()) t.language = language;
        return t.number - 1;
    }

    void addText(TextTrack text) {
        Track t = add(TEXT, text.codec);
        t.codecPrivate = text.header;
        t.name = text.name;
        t.language = text.language;
        t.isDefault = text.isDefault;
        t.text = text;
    }

    private Track add(int type, String codec) {
        if (started) throw new IllegalStateException("tracks go in before start");
        if (tracks.size() >= 120) throw new IllegalStateException("too many tracks");
        Track t = new Track();
        t.type = type;
        t.codec = codec;
        t.number = tracks.size() + 1;
        tracks.add(t);
        return t;
    }

    /** The header, segment start, room for the SeekHead, Info and Tracks. */
    void start() throws IOException {
        if (videoNumber == 0) throw new Unsupported("a file without video");
        started = true;
        ch.position(0);
        Buf h = new Buf(4096);
        Buf ebml = new Buf(64);
        ebml.uint(0x4286, 1);
        ebml.uint(0x42F7, 1);
        ebml.uint(0x42F2, 4);
        ebml.uint(0x42F3, 8);
        ebml.str(0x4282, "matroska");
        ebml.uint(0x4287, 4);
        ebml.uint(0x4285, 2);
        h.master(ID_EBML, ebml);
        h.id(ID_SEGMENT);
        segmentSizeAt = h.n;
        h.be(0x01FFFFFFFFFFFFFFL, 8); // unknown until finish()
        segmentData = h.n;
        seekHeadAt = h.n;
        h.fill(SEEK_HEAD_ROOM);
        infoAt = h.n;
        Buf info = new Buf(64);
        info.uint(0x2AD7B1, 1_000_000); // TimestampScale: milliseconds
        info.str(0x4D80, "AniDeck");
        info.str(0x5741, "AniDeck");
        info.id(0x4489);
        info.size(8);
        int durationIn = info.n;
        info.be(0, 8);
        h.id(ID_INFO);
        h.size(info.n);
        durationAt = h.n + durationIn;
        h.bytes(info.b, 0, info.n);
        tracksAt = h.n;
        Buf all = new Buf(4096);
        for (Track t : tracks) all.master(ID_TRACK_ENTRY, entry(t));
        h.master(ID_TRACKS, all);
        write(h.b, 0, h.n);
    }

    private Buf entry(Track t) {
        Buf e = new Buf(256 + (t.codecPrivate == null ? 0 : t.codecPrivate.length));
        e.uint(0xD7, t.number);
        e.uint(0x73C5, (random.nextLong() & 0x7FFFFFFFFFFFFFFFL) | 1);
        e.uint(0x83, t.type);
        // Matroska's default for FlagDefault is 1, so every track says what it is.
        e.uint(0x88, t.isDefault ? 1 : 0);
        e.uint(0x9C, 0);
        if (t.name != null && !t.name.isEmpty()) e.str(0x536E, t.name);
        // Language defaults to English when missing.
        e.str(0x22B59C, t.language == null || t.language.isEmpty() ? "und" : t.language);
        e.str(0x86, t.codec);
        if (t.codecPrivate != null && t.codecPrivate.length > 0) e.bin(0x63A2, t.codecPrivate);
        if (t.type == VIDEO) {
            Buf v = new Buf(16);
            v.uint(0xB0, t.width);
            v.uint(0xBA, t.height);
            e.master(0xE0, v);
        } else if (t.type == AUDIO) {
            Buf a = new Buf(24);
            a.flt(0xB5, t.rate);
            a.uint(0x9F, Math.max(1, t.channels));
            e.master(0xE1, a);
        }
        return e;
    }

    /** One video or audio frame; video key frames start a new cluster. */
    void sample(int index, byte[] data, int off, int len, long us, boolean key) throws IOException {
        Track t = tracks.get(index);
        if (t.type == TEXT) throw new IllegalArgumentException("subtitles go in with addText");
        textsUntil(us);
        long ms = ms(us);
        boolean video = t.number == videoNumber;
        if (clusterTime == NONE || (video && key && clusterHasVideo) || Math.abs(ms - clusterTime) > MAX_OFFSET_MS
                || cluster.n > (48 << 20)) {
            openCluster(ms);
        }
        if (video && !clusterHasVideo) {
            clusterHasVideo = true;
            if (key) pendingCue = ms;
        }
        frame.n = 0;
        if (t.avc) avcc(data, off, len, frame);
        else frame.bytes(data, off, len);
        cluster.id(ID_SIMPLE_BLOCK);
        cluster.size(4L + frame.n);
        cluster.u8(0x80 | t.number);
        cluster.be((ms - clusterTime) & 0xFFFF, 2);
        cluster.u8(key ? 0x80 : 0);
        cluster.bytes(frame.b, 0, frame.n);
        if (t.last != NONE && us > t.last) t.step = t.step == 0 ? us - t.last : Math.min(t.step, us - t.last);
        t.last = Math.max(t.last, us);
        endUs = Math.max(endUs, us + t.step);
    }

    /** Every subtitle line that starts by this time goes in before the frame, so the file stays in time order. */
    private void textsUntil(long us) throws IOException {
        while (true) {
            Track pick = null;
            long first = Long.MAX_VALUE;
            for (Track t : tracks) {
                if (t.text == null || t.next >= t.text.cues.size()) continue;
                long s = t.text.cues.get(t.next).startUs;
                if (s <= us && s < first) {
                    pick = t;
                    first = s;
                }
            }
            if (pick == null) return;
            Cue c = pick.text.cues.get(pick.next++);
            long ms = ms(Math.max(0, c.startUs));
            if (clusterTime == NONE || Math.abs(ms - clusterTime) > MAX_OFFSET_MS) openCluster(ms);
            group.n = 0;
            group.id(ID_BLOCK);
            group.size(4L + c.data.length);
            group.u8(0x80 | pick.number);
            group.be((ms - clusterTime) & 0xFFFF, 2);
            group.u8(0);
            group.bytes(c.data, 0, c.data.length);
            group.uint(ID_BLOCK_DURATION, Math.max(1, ms(c.durationUs)));
            cluster.master(ID_BLOCK_GROUP, group);
            endUs = Math.max(endUs, Math.max(0, c.startUs) + c.durationUs);
        }
    }

    private void openCluster(long ms) throws IOException {
        flushCluster();
        clusterTime = ms;
        clusterHasVideo = false;
        cluster.n = 0;
        cluster.uint(ID_TIMESTAMP, ms);
    }

    private void flushCluster() throws IOException {
        if (clusterTime == NONE) return;
        if (pendingCue != NONE) {
            Buf at = new Buf(24);
            at.uint(ID_CUE_TRACK, videoNumber);
            at.uint(ID_CUE_CLUSTER_POSITION, pos - segmentData);
            Buf point = new Buf(40);
            point.uint(ID_CUE_TIME, pendingCue);
            point.master(ID_CUE_TRACK_POSITIONS, at);
            cues.master(ID_CUE_POINT, point);
            pendingCue = NONE;
        }
        Buf head = new Buf(16);
        head.id(ID_CLUSTER);
        head.size(cluster.n);
        write(head.b, 0, head.n);
        write(cluster.b, 0, cluster.n);
        clusterTime = NONE;
    }

    /** The last cluster, the Cues, then the sizes, duration and SeekHead that weren't known up front. */
    void finish() throws IOException {
        textsUntil(Long.MAX_VALUE);
        flushCluster();
        long cuesAt = pos;
        if (cues.n > 0) {
            Buf head = new Buf(16);
            head.id(ID_CUES);
            head.size(cues.n);
            write(head.b, 0, head.n);
            write(cues.b, 0, cues.n);
        }
        flush();
        long end = pos;
        Buf b = new Buf(8);
        b.be(0x0100000000000000L | (end - segmentData), 8);
        patch(segmentSizeAt, b);
        b.n = 0;
        b.be(Double.doubleToLongBits(endUs / 1000.0), 8);
        patch(durationAt, b);
        Buf seeks = new Buf(80);
        seek(seeks, ID_INFO, infoAt - segmentData);
        seek(seeks, ID_TRACKS, tracksAt - segmentData);
        if (cues.n > 0) seek(seeks, ID_CUES, cuesAt - segmentData);
        Buf head = new Buf(SEEK_HEAD_ROOM);
        head.master(ID_SEEK_HEAD, seeks);
        head.fill(SEEK_HEAD_ROOM - head.n);
        patch(seekHeadAt, head);
        ch.truncate(end);
    }

    private static void seek(Buf to, int id, long at) {
        Buf e = new Buf(24);
        Buf idBytes = new Buf(4);
        idBytes.id(id);
        e.bin(ID_SEEK_ID, Arrays.copyOf(idBytes.b, idBytes.n));
        e.uint(ID_SEEK_POSITION, at);
        to.master(ID_SEEK, e);
    }

    // ---- output ----

    private void write(byte[] b, int off, int len) throws IOException {
        if (len > out.remaining()) flush();
        if (len > out.capacity()) {
            ByteBuffer w = ByteBuffer.wrap(b, off, len);
            while (w.hasRemaining()) ch.write(w);
        } else {
            out.put(b, off, len);
        }
        pos += len;
    }

    private void flush() throws IOException {
        out.flip();
        while (out.hasRemaining()) ch.write(out);
        out.clear();
    }

    private void patch(long at, Buf b) throws IOException {
        ByteBuffer w = ByteBuffer.wrap(b.b, 0, b.n);
        long p = at;
        while (w.hasRemaining()) p += ch.write(w, p);
    }

    private static long ms(long us) {
        return Math.round(us / 1000.0);
    }

    // ---- H.264 ----

    /** The AVCDecoderConfigurationRecord Matroska keeps as the track's CodecPrivate. */
    static byte[] avcC(byte[] csd0, byte[] csd1) throws Unsupported {
        List<byte[]> sps = new ArrayList<>(), pps = new ArrayList<>();
        for (byte[] csd : new byte[][] {csd0, csd1}) {
            if (csd == null) continue;
            for (byte[] nal : nals(csd)) {
                int type = nal[0] & 0x1F;
                if (type == 7) sps.add(nal);
                else if (type == 8) pps.add(nal);
            }
        }
        if (sps.isEmpty() || pps.isEmpty() || sps.get(0).length < 4) throw new Unsupported("H.264 without its parameter sets");
        byte[] s = sps.get(0);
        Buf b = new Buf(64);
        b.u8(1);
        b.u8(s[1]);
        b.u8(s[2]);
        b.u8(s[3]);
        b.u8(0xFF); // 4-byte NAL lengths
        b.u8(0xE0 | Math.min(31, sps.size()));
        for (int i = 0; i < Math.min(31, sps.size()); i++) {
            b.be(sps.get(i).length, 2);
            b.bytes(sps.get(i), 0, sps.get(i).length);
        }
        b.u8(Math.min(255, pps.size()));
        for (int i = 0; i < Math.min(255, pps.size()); i++) {
            b.be(pps.get(i).length, 2);
            b.bytes(pps.get(i), 0, pps.get(i).length);
        }
        return Arrays.copyOf(b.b, b.n);
    }

    /** The NAL units of an Annex B buffer (or the whole buffer when it has no start code). */
    private static List<byte[]> nals(byte[] d) {
        List<byte[]> out = new ArrayList<>();
        int p = startsWithStartCode(d, 0, d.length) ? findStart(d, 0, d.length) : -1;
        if (p < 0) {
            if (d.length > 0) out.add(d);
            return out;
        }
        while (p >= 0 && p < d.length) {
            int next = findStart(d, p, d.length);
            int end = next < 0 ? d.length : next - 3;
            while (end > p && d[end - 1] == 0) end--;
            if (end > p) out.add(Arrays.copyOfRange(d, p, end));
            p = next;
        }
        return out;
    }

    /**
     * MediaExtractor hands H.264 over in Annex B (start codes); Matroska stores 4-byte NAL lengths. Access unit
     * delimiters are dropped. A frame without a leading start code is copied as it is.
     */
    private static void avcc(byte[] d, int off, int len, Buf to) {
        int end = off + len;
        if (!startsWithStartCode(d, off, end)) {
            to.bytes(d, off, len);
            return;
        }
        int p = findStart(d, off, end);
        while (p >= 0 && p < end) {
            int next = findStart(d, p, end);
            int nalEnd = next < 0 ? end : next - 3;
            while (nalEnd > p && d[nalEnd - 1] == 0) nalEnd--;
            if (nalEnd > p && (d[p] & 0x1F) != 9) {
                to.be(nalEnd - p, 4);
                to.bytes(d, p, nalEnd - p);
            }
            p = next;
        }
    }

    private static boolean startsWithStartCode(byte[] d, int off, int end) {
        if (end - off >= 3 && d[off] == 0 && d[off + 1] == 0 && d[off + 2] == 1) return true;
        return end - off >= 4 && d[off] == 0 && d[off + 1] == 0 && d[off + 2] == 0 && d[off + 3] == 1;
    }

    /** The index just past the next 00 00 01 at or after from, or -1. */
    private static int findStart(byte[] d, int from, int end) {
        for (int i = from; i + 2 < end; i++) {
            if ((d[i + 2] & 0xFF) > 1) {
                i += 2;
                continue;
            }
            if (d[i] == 0 && d[i + 1] == 0 && d[i + 2] == 1) return i + 3;
        }
        return -1;
    }

    // ---- EBML ----

    /** A growable byte array with EBML element writers. */
    private static final class Buf {
        byte[] b;
        int n;

        Buf(int capacity) {
            b = new byte[Math.max(16, capacity)];
        }

        private void room(int more) {
            if (n + more > b.length) b = Arrays.copyOf(b, Math.max(b.length * 2, n + more));
        }

        void u8(int v) {
            room(1);
            b[n++] = (byte) v;
        }

        void bytes(byte[] src, int off, int len) {
            room(len);
            System.arraycopy(src, off, b, n, len);
            n += len;
        }

        void be(long v, int len) {
            room(len);
            for (int i = len - 1; i >= 0; i--) b[n++] = (byte) (v >>> (8 * i));
        }

        /** Element IDs carry their own length marker, so they're written as they are. */
        void id(int id) {
            be(id, (id & 0xFF000000) != 0 ? 4 : (id & 0xFF0000) != 0 ? 3 : (id & 0xFF00) != 0 ? 2 : 1);
        }

        /** A size as an EBML variable-length integer; all ones is reserved for "unknown". */
        void size(long s) {
            int len = 1;
            while (len < 8 && s >= (1L << (7 * len)) - 1) len++;
            be(s | (1L << (7 * len)), len);
        }

        void uint(int id, long v) {
            int len = 1;
            while (len < 8 && (v >>> (8 * len)) != 0) len++;
            id(id);
            size(len);
            be(v, len);
        }

        void str(int id, String s) {
            bin(id, s.getBytes(StandardCharsets.UTF_8));
        }

        void bin(int id, byte[] d) {
            id(id);
            size(d.length);
            bytes(d, 0, d.length);
        }

        void flt(int id, double v) {
            id(id);
            size(8);
            be(Double.doubleToLongBits(v), 8);
        }

        void master(int id, Buf child) {
            id(id);
            size(child.n);
            bytes(child.b, 0, child.n);
        }

        /** A Void element exactly total bytes long (at least 2), to hold space. */
        void fill(int total) {
            if (total < 2) throw new IllegalStateException("no room for a Void element");
            id(ID_VOID);
            int body;
            if (total - 2 <= 126) {
                body = total - 2;
                size(body);
            } else {
                body = total - 9;
                be(0x0100000000000000L | body, 8);
            }
            room(body);
            Arrays.fill(b, n, n + body, (byte) 0);
            n += body;
        }
    }
}
