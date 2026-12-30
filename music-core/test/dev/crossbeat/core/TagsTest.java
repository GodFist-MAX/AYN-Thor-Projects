package dev.crossbeat.core;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Random;

/** Lyrics in the tags of made-up song files, which are as small as their formats allow. */
final class TagsTest extends Test {
    private static final String WORDS = "Paper boats\nGo by", TIMED = "[00:01.00]Paper boats\n[00:04.00]Go by";
    /** Larger than what is read at once. */
    private static final byte[] PICTURE = new byte[100_000];

    /** Everything after another: bytes as they are, a number as one byte, and text in ISO 8859-1. */
    private static byte[] join(Object... parts) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (Object p : parts) {
            if (p instanceof Integer) {
                out.write((Integer) p);
                continue;
            }
            byte[] b = p instanceof byte[] ? (byte[]) p : ((String) p).getBytes(StandardCharsets.ISO_8859_1);
            out.write(b, 0, b.length);
        }
        return out.toByteArray();
    }

    private static byte[] big(long n, int bytes) {
        byte[] out = new byte[bytes];
        for (int i = bytes - 1; i >= 0; i--, n >>= 8) out[i] = (byte) n;
        return out;
    }

    private static byte[] little(long n) {
        return new byte[]{(byte) n, (byte) (n >> 8), (byte) (n >> 16), (byte) (n >> 24)};
    }

    private static byte[] syncsafe(int n) {
        return new byte[]{(byte) (n >> 21 & 127), (byte) (n >> 14 & 127), (byte) (n >> 7 & 127), (byte) (n & 127)};
    }

    private static byte[] tag(int version, int flags, Object... frames) {
        byte[] all = join(join(frames), new byte[50]);
        return join("ID3", version, 0, flags, syncsafe(all.length), all);
    }

    private static byte[] frame(int version, String id, Object... data) {
        byte[] d = join(data);
        return version == 2 ? join(id, big(d.length, 3), d) : join(id, version == 4 ? syncsafe(d.length) : big(d.length, 4), 0, 0, d);
    }

    private static byte[] atom(String name, Object... data) {
        byte[] d = join(data);
        return join(big(d.length + 8, 4), name, d);
    }

    private static byte[] comments(String... comments) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] head = join(little(4), "Test", little(comments.length));
        out.write(head, 0, head.length);
        for (String c : comments) {
            byte[] one = join(little(utf8(c).length), utf8(c));
            out.write(one, 0, one.length);
        }
        return out.toByteArray();
    }

    /** Packets in pages of an Ogg file. Each begins on a page of its own. */
    private static byte[] ogg(byte[]... packets) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (byte[] packet : packets) {
            int pieces = packet.length / 255 + 1;
            for (int piece = 0; piece < pieces; piece += 255) {
                int count = Math.min(255, pieces - piece);
                byte[] sizes = new byte[count];
                Arrays.fill(sizes, (byte) 255);
                if (piece + count == pieces) sizes[count - 1] = (byte) (packet.length % 255);
                byte[] page = join("OggS", new byte[22], count, sizes, Arrays.copyOfRange(packet, piece * 255, Math.min(packet.length, (piece + count) * 255)));
                out.write(page, 0, page.length);
            }
        }
        return out.toByteArray();
    }

    private Lyrics read(byte[] file) throws IOException {
        File f = new File(dir, "song");
        Files.write(f.toPath(), file);
        return Tags.read(f);
    }

    private void has(String synced, String plain, Object... file) throws IOException {
        Lyrics l = read(join(file));
        eq(synced, l.syncedLyrics);
        eq(plain, l.plainLyrics);
    }

    void mp3FilesOfEveryVersion() throws Exception {
        for (int v = 2; v <= 4; v++) {
            byte[] picture = frame(v, v == 2 ? "PIC" : "APIC", PICTURE), title = frame(v, v == 2 ? "TT2" : "TIT2", 0, "Paper Boats");
            String id = v == 2 ? "ULT" : "USLT";
            has(null, WORDS, tag(v, 0, title, picture, frame(v, id, 0, "eng", 0, WORDS)), 0xff, 0xfb, PICTURE);
            // Many programs put synced lyrics into the field for the others.
            has(TIMED, null, tag(v, 0, frame(v, id, 3, "eng", "lyrics", 0, TIMED)));
            has(TIMED, WORDS, tag(v, 0, frame(v, id, 0, "eng", 0, WORDS), picture, frame(v, id, 0, "eng", "synced", 0, TIMED)));
            has(null, null, tag(v, 0, title, picture), 0xff, 0xfb, PICTURE);
            // And some take a field with a name of its own.
            String own = v == 2 ? "TXX" : "TXXX";
            has(TIMED, null, tag(v, 0, frame(v, own, 0, "comment", 0, "[00:01.00]Not this"), frame(v, own, 3), frame(v, own, 3, "USLT", 0, TIMED)));
            has(null, WORDS, tag(v, 0, frame(v, own, 1, "\u00ff\u00fe", "Lyrics".getBytes(StandardCharsets.UTF_16LE), 0, 0, "\u00ff\u00fe", WORDS.getBytes(StandardCharsets.UTF_16LE))));
        }
    }

    void mp3FilesInEveryEncoding() throws Exception {
        String text = "\u7d19\u306e\u821f\n\u304c\u5ddd\u3092\u3086\u304f \u00e9";
        for (Object[] a : new Object[][]{{1, "UTF-16LE", "\u00ff\u00fe"}, {1, "UTF-16BE", "\u00fe\u00ff"}, {2, "UTF-16BE", ""}, {3, "UTF-8", ""}}) {
            byte[] end = new byte[a[0].equals(3) ? 1 : 2];
            has(null, text, tag(4, 0, frame(4, "USLT", a[0], "jpn", a[2], "d".getBytes((String) a[1]), end, a[2], text.getBytes((String) a[1]))));
        }
        // Officially this is ISO 8859-1, and never was.
        has(null, text.replace(" \u00e9", ""), tag(3, 0, frame(3, "USLT", 0, "jpn", 0, text.replace(" \u00e9", "").getBytes("Shift_JIS"))));
    }

    void timesInTheirOwnFrame() throws Exception {
        for (int v = 2; v <= 4; v++) {
            String id = v == 2 ? "SLT" : "SYLT";
            // A break before each line, after each line, between syllables, and none at all.
            Object[][] all = {{"\nPaper boats", 0, big(1000, 4), "\nGo by", 0, big(4000, 4)}, {"Paper boats\n", 0, big(1000, 4), "Go by\n", 0, big(4000, 4)},
                    {"\nPa", 0, big(1000, 4), "per ", 0, big(1200, 4), "boats", 0, big(1500, 4), "\nGo ", 0, big(4000, 4), "by", 0, big(4100, 4)},
                    {"Paper boats", 0, big(1000, 4), "Go by", 0, big(4000, 4)}};
            for (Object[] pieces : all)
                eq("1000 Paper boats|4000 Go by", LrcTest.lines(Lrc.lines(read(tag(v, 0, frame(v, id, 0, "eng", 2, 1, 0, join(pieces)))))));
            byte[] chords = frame(v, id, 0, "eng", 2, 5, 0, "Am", 0, big(1000, 4)), frames = frame(v, id, 0, "eng", 1, 1, 0, "Paper", 0, big(40, 4));
            has(null, WORDS, tag(v, 0, chords, frames, frame(v, id, 0, "eng", 2, 1, 0, "cut off"), frame(v, v == 2 ? "ULT" : "USLT", 0, "eng", 0, WORDS)));
        }
    }

    void mp3FilesWithEveryOption() throws Exception {
        byte[] text = "\u00ff\u00e0\u00e9 Paper boats".getBytes(StandardCharsets.UTF_16LE);
        // After each 0xff there's a zero that doesn't belong to the text.
        byte[] stuffed = join(1, "eng", 0xff, 0, 0xfe, 0, 0, 0xff, 0, 0xfe, 0xff, 0, 0, Arrays.copyOfRange(text, 2, text.length));
        String want = "\u00ff\u00e0\u00e9 Paper boats";
        has(null, want, tag(3, 0x80, join("USLT", big(stuffed.length - 3, 4), 0, 0, stuffed)));
        has(null, want, tag(4, 0x80, frame(4, "USLT", stuffed)));
        has(null, want, tag(4, 0, join("USLT", syncsafe(stuffed.length + 4), 0, 3, syncsafe(stuffed.length - 3), stuffed)));
        // More about the tag before its frames, and a frame that belongs to a group.
        has(null, WORDS, tag(3, 0x40, big(6, 4), new byte[6], frame(3, "USLT", 0, "eng", 0, WORDS)));
        has(null, WORDS, tag(4, 0x40, syncsafe(6), 1, 0, frame(4, "USLT", 0, "eng", 0, WORDS)));
        has(null, WORDS, tag(3, 0, join("USLT", big(WORDS.length() + 6, 4), 0, 0x20, 7, 0, "eng", 0, WORDS)));
        has(null, null, tag(3, 0, join("USLT", big(WORDS.length() + 9, 4), 0, 0x80, big(99, 4), 0, "eng", 0, WORDS)));
        has(null, null, tag(5, 0, frame(4, "USLT", 0, "eng", 0, WORDS)));
    }

    void flacFiles() throws Exception {
        byte[] info = join(0, big(34, 3), new byte[34]), picture = join(6, big(PICTURE.length, 3), PICTURE);
        for (String name : new String[]{"LYRICS", "UnsyncedLyrics", "unsynced lyrics", "SYNCEDLYRICS"}) {
            byte[] c = comments("TITLE=Paper Boats", "LYRICIST=Ann", name + "=" + WORDS + " \u00e9", "no name");
            has(null, WORDS + " \u00e9", "fLaC", info, picture, join(4 | 0x80, big(c.length, 3), c), PICTURE);
        }
        byte[] c = comments("LYRICS=" + WORDS, "SYNCEDLYRICS=" + TIMED);
        has(TIMED, WORDS, "fLaC", info, join(4, big(c.length, 3), c), picture);
        has(TIMED, WORDS, tag(4, 0, frame(4, "TIT2", 0, "Paper Boats")), "fLaC", info, join(4, big(c.length, 3), c));
    }

    void oggFiles() throws Exception {
        String art = "METADATA_BLOCK_PICTURE=" + "A".repeat(200_000);
        byte[] c = comments(art, "LYRICS=" + TIMED);
        has(TIMED, null, (Object) ogg(join("\1vorbis", new byte[23]), join("\3vorbis", c, 1), PICTURE));
        has(TIMED, null, (Object) ogg(join("OpusHead", new byte[11]), join("OpusTags", c), PICTURE));
        has(TIMED, null, (Object) ogg(join("\177FLAC", new byte[47]), join(4, big(c.length, 3), c), PICTURE));
        has(null, null, (Object) ogg(join("Speex   ", new byte[72]), join(c), PICTURE));
    }

    void appleFiles() throws Exception {
        byte[] type = atom("ftyp", "M4A ", new byte[4]), sound = atom("mdat", PICTURE), cover = atom("covr", atom("data", big(13, 4), big(0, 4), PICTURE));
        byte[] words = atom("\u00a9lyr", atom("data", big(1, 4), big(0, 4), WORDS));
        byte[] own = atom("----", atom("mean", big(0, 4), "com.apple.iTunes"), atom("name", big(0, 4), "SYNCEDLYRICS"), atom("data", big(1, 4), big(0, 4), TIMED));
        byte[] other = atom("----", atom("mean", big(0, 4), "com.apple.iTunes"), atom("name", big(0, 4), "ENCODER"), atom("data", big(1, 4), big(0, 4), "Someone's"));
        byte[] handler = atom("hdlr", new byte[25]), track = atom("trak", atom("udta", atom("name", "x")));
        for (byte[] meta : new byte[][]{atom("meta", big(0, 4), handler, atom("ilst", cover, words, other, own)), atom("meta", handler, atom("ilst", cover, words, other, own))}) {
            byte[] movie = atom("moov", atom("mvhd", new byte[100]), track, atom("udta", meta));
            has(TIMED, WORDS, type, movie, sound);
            has(TIMED, WORDS, type, atom("free"), sound, movie);
        }
        has(null, WORDS, type, big(1, 4), "mdat", big(16 + PICTURE.length, 8), PICTURE, atom("moov", atom("udta", atom("meta", big(0, 4), atom("ilst", words)))));
        has(null, null, type, big(0, 4), "mdat", PICTURE);
    }

    void soundAsItIsWithATag() throws Exception {
        byte[] tag = tag(3, 0, frame(3, "USLT", 0, "eng", 0, WORDS));
        has(null, WORDS, "RIFF", little(0), "WAVE", "fmt ", little(3), new byte[4], "data", little(PICTURE.length), PICTURE, "id3 ", little(tag.length), tag);
        has(null, WORDS, "FORM", big(0, 4), "AIFF", "COMM", big(18, 4), new byte[18], "SSND", big(PICTURE.length, 4), PICTURE, "ID3 ", big(tag.length, 4), tag);
        has(null, null, "RIFF", little(0), "WAVE", "data", little(PICTURE.length), PICTURE);
    }

    /** A large file is only read where its tags are. This one is mostly a hole. */
    void largeFilesAreQuick() throws Exception {
        File f = new File(dir, "large.m4a");
        long hole = 3L << 30;
        try (RandomAccessFile out = new RandomAccessFile(f, "rw")) {
            out.write(join(atom("ftyp", "M4A ", new byte[4]), big(1, 4), "mdat", big(hole, 8)));
            out.seek(20 + hole - 4);
            out.write(atom("moov", atom("udta", atom("meta", big(0, 4), atom("ilst", atom("\u00a9lyr", atom("data", big(1, 4), big(0, 4), WORDS)))))));
        }
        long start = System.nanoTime();
        eq(WORDS, Tags.read(f).plainLyrics);
        between(0, 2, (System.nanoTime() - start) / 1e9);
    }

    void brokenFilesHaveNone() throws Exception {
        for (Object[] file : new Object[][]{{""}, {"ID3"}, {"fLaC"}, {"OggS"}, {"Paper boats"}, {big(20, 4), "ftyp"},
                {"ID3", 4, 0, 0, syncsafe(200_000_000), "USLT", syncsafe(150_000_000), 0, 0, 0, "eng", 0, WORDS},
                {"ID3", 3, 0, 0, syncsafe(500), "USLT", big(0xffffffffL, 4), 0, 0, 0, "eng", 0, WORDS},
                {"fLaC", 4 | 0x80, big(0xffffff, 3), little(0xffffffffL), "Test"},
                {"fLaC", 4 | 0x80, big(0xffffff, 3), little(0), little(0xffffffffL), little(0xffffffffL), "LYRICS=" + WORDS},
                {atom("ftyp", "M4A "), big(8, 4), "moov", big(3, 4), "udta"}, {atom("ftyp", "M4A "), "\0\0\0\1moov", big(-1, 8)}}) has(null, null, file);
        eq(true, Tags.read(new File(dir, "missing.mp3")).isEmpty());
        eq(true, Tags.read(dir).isEmpty());
        has(null, null, tag(3, 0, frame(3, "USLT", 0, "eng", 0, "x".repeat(Tags.MAX_TEXT + 1))));
        eq(Lyrics.MAX, read(tag(3, 0, frame(3, "USLT", 0, "eng", 0, "x".repeat(Lyrics.MAX + 50)))).plainLyrics.length());

        // Whatever is wrong in a file, it ends, and nothing is thrown.
        byte[] c = comments("LYRICS=" + TIMED);
        byte[][] good = {tag(4, 0, frame(4, "USLT", 0, "eng", 0, TIMED)), tag(3, 0x80, frame(3, "SYLT", 0, "eng", 2, 1, 0, "Paper", 0, big(1000, 4))),
                join("fLaC", 0, big(34, 3), new byte[34], 4, big(c.length, 3), c), ogg(join("OpusHead", new byte[11]), join("OpusTags", c)),
                join(atom("ftyp", "M4A "), atom("moov", atom("udta", atom("meta", big(0, 4), atom("ilst", atom("\u00a9lyr", atom("data", big(1, 4), big(0, 4), TIMED)))))))};
        Random random = new Random(7);
        for (byte[] file : good) {
            no(read(file).isEmpty());
            for (int i = 0; i < 400; i++) {
                byte[] bad = Arrays.copyOf(file, i % 2 == 0 ? file.length : random.nextInt(file.length));
                for (int n = random.nextInt(4); n >= 0 && bad.length > 0; n--) bad[random.nextInt(bad.length)] = (byte) random.nextInt(256);
                read(bad);
            }
        }
    }
}
