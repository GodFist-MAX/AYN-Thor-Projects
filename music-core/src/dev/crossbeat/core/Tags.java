package dev.crossbeat.core;

import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.io.EOFException;
import java.io.File;
import java.io.FileInputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * Reads the lyrics in a song file's own tags: ID3v2 in MP3, AAC, WAV, and AIFF, Vorbis comments in FLAC, Ogg Vorbis, and
 * Opus, and Apple's in M4A. It skips pictures and sound without reading them, and stops where a file isn't as it should
 * be. What was found until then counts.
 */
final class Tags {
    static final int MAX_TEXT = 1 << 20;
    private static final int MAX_ENTRIES = 5000, MAX_LYRICS = 20;
    /** A picture in an Ogg file has to be read to get past it. */
    private static final int MAX_OGG = 32 << 20, MAX_PAGES = 20_000;
    /** What programs call lyrics where every field has a name. The last one is what ffmpeg writes into an MP3. */
    private static final List<String> NAMES = Arrays.asList("LYRICS", "SYNCEDLYRICS", "SYNCED LYRICS", "UNSYNCEDLYRICS", "UNSYNCED LYRICS", "USLT");

    private String synced, plain;
    private int entries, lyrics;

    private Tags() {
    }

    /** Never null, and empty when the file has no lyrics or can't be read. */
    static Lyrics read(File song) {
        Tags tags = new Tags();
        try (InputStream in = new BufferedInputStream(new FileInputStream(song))) {
            tags.file(in);
        } catch (IOException | RuntimeException e) {
            // The file ends early, or there's nothing more to look for.
        }
        return new Lyrics(tags.synced, tags.plain);
    }

    private void file(InputStream in) throws IOException {
        byte[] start = bytes(in, 4);
        String kind = latin(start);
        if (kind.startsWith("ID3")) {
            id3(in, start[3]);
            // Some FLAC files have both.
            kind = latin(bytes(in, 4));
        }
        if (kind.equals("fLaC")) flac(in);
        else if (kind.equals("OggS")) ogg(in);
        else if (kind.equals("RIFF") || kind.equals("FORM")) chunks(in, kind.equals("RIFF"));
        else if (latin(bytes(in, 4)).equals("ftyp")) {
            skip(in, number(start, 4) - 8);
            atoms(in, Long.MAX_VALUE, "moov");
        }
    }

    /** The first text with times ends the search, and the first without them is there in case that none has any. */
    private void offer(String text) throws IOException {
        if (text.length() > Lyrics.MAX) text = text.substring(0, Lyrics.MAX);
        if (Lrc.isSynced(text)) synced = text;
        else if (plain == null && !text.trim().isEmpty()) plain = text;
        if (synced != null || ++lyrics == MAX_LYRICS) throw new IOException("enough");
    }

    /** Whether there may be another entry. No real file has nearly as many as this allows. */
    private boolean more() {
        return entries++ < MAX_ENTRIES;
    }

    // ID3v2

    /** The rest of a tag, after "ID3" and its version. */
    private void id3(InputStream in, int version) throws IOException {
        bytes(in, 1);
        int flags = byteOf(in);
        InputStream tag = new Limited(in, syncsafe(bytes(in, 4)));
        try {
            boolean unsynced = (flags & 0x80) != 0;
            if (version < 2 || version > 4) return;
            InputStream frames = unsynced && version < 4 ? new Unsynced(tag) : tag;
            if ((flags & 0x40) != 0) {
                if (version == 2) return;
                byte[] size = bytes(frames, 4);
                skip(frames, version == 3 ? number(size, 4) : syncsafe(size) - 4);
            }
            while (more()) {
                byte[] head = head(frames, version == 2 ? 6 : 10);
                // The rest is padding.
                if (head == null || head[0] == 0) return;
                String id = latin(Arrays.copyOf(head, version == 2 ? 3 : 4));
                byte[] size = Arrays.copyOfRange(head, version == 2 ? 3 : 4, version == 2 ? 6 : 8);
                long length = version == 4 ? syncsafe(size) : number(size, size.length);
                boolean words = id.equals("USLT") || id.equals("ULT"), times = id.equals("SYLT") || id.equals("SLT");
                boolean named = id.equals("TXXX") || id.equals("TXX");
                int format = version == 2 ? 0 : head[9];
                // Nobody compresses or encrypts lyrics.
                boolean packed = version == 3 ? (format & 0xc0) != 0 : (format & 0x0c) != 0;
                if (!words && !times && !named || packed || length > MAX_TEXT) {
                    skip(frames, length);
                    continue;
                }
                byte[] data = bytes(frames, (int) length);
                int extra = version == 3 ? (format & 0x20) != 0 ? 1 : 0 : ((format & 0x40) != 0 ? 1 : 0) + ((format & 0x01) != 0 ? 4 : 0);
                if (extra > 0) data = Arrays.copyOfRange(data, Math.min(extra, data.length), data.length);
                if (version == 4 && (unsynced || (format & 0x02) != 0)) data = all(new Unsynced(new ByteArrayInputStream(data)));
                if (times) times(data);
                else words(data, named);
            }
        } finally {
            skip(tag, Long.MAX_VALUE);
        }
    }

    /** The encoding, a language, a description, and the text. Or, in a field that isn't only for lyrics, a name and the text. */
    private void words(byte[] frame, boolean named) throws IOException {
        int name = named ? 1 : 4;
        if (frame.length <= name) return;
        int text = after(frame, name, frame[0]);
        if (text > frame.length || named && !isLyrics(text(frame, name, text, frame[0]).replace("\0", ""))) return;
        offer(text(frame, text, frame.length, frame[0]));
    }

    private static boolean isLyrics(String name) {
        return NAMES.contains(name.toUpperCase(Locale.ROOT));
    }

    /** The first one with a time after each piece of text. They become LRC, so that there's one way to read them. */
    private void times(byte[] frame) throws IOException {
        // Times in milliseconds, and lyrics or another text.
        if (frame.length < 7 || frame[4] != 2 || frame[5] > 2) return;
        List<String> pieces = new ArrayList<>();
        List<Long> starts = new ArrayList<>();
        boolean breaks = false;
        for (int at = after(frame, 6, frame[0]); at < frame.length && pieces.size() < MAX_ENTRIES; ) {
            int next = after(frame, at, frame[0]);
            if (next + 4 > frame.length) break;
            String piece = text(frame, at, next, frame[0]).replace("\0", "").replace("\r\n", "\n").replace('\r', '\n');
            breaks |= piece.indexOf('\n') >= 0;
            pieces.add(piece);
            starts.add(number(Arrays.copyOfRange(frame, next, next + 4), 4));
            at = next + 4;
        }
        StringBuilder lrc = new StringBuilder(), line = new StringBuilder();
        long start = -1;
        for (int i = 0; i < pieces.size(); i++) {
            // A line break is before a new line or after the old one. When there are none, each piece is a line.
            String[] parts = pieces.get(i).split("\n", -1);
            for (int p = 0; p < parts.length; p++) {
                if (p > 0) start = endLine(lrc, start, line);
                if (start < 0 && (!breaks || !parts[p].isEmpty())) start = starts.get(i);
                line.append(parts[p]);
            }
            if (!breaks) start = endLine(lrc, start, line);
        }
        endLine(lrc, start, line);
        offer(lrc.toString());
    }

    private static long endLine(StringBuilder lrc, long start, StringBuilder line) {
        if (start >= 0) lrc.append(String.format(Locale.ROOT, "[%02d:%02d.%03d]%s\n", start / 60_000, start / 1000 % 60, start % 1000, line));
        line.setLength(0);
        return -1;
    }

    /** Where the text that starts here ends, with the zero after it. Past the end when there's no zero. */
    private static int after(byte[] data, int from, int encoding) {
        int step = encoding == 1 || encoding == 2 ? 2 : 1;
        for (int i = from; i + step <= data.length; i += step) if (data[i] == 0 && data[i + step - 1] == 0) return i + step;
        return data.length + 1;
    }

    private static String text(byte[] data, int from, int to, int encoding) {
        byte[] text = Arrays.copyOfRange(data, from, Math.max(from, Math.min(to, data.length)));
        switch (encoding) {
            case 1:
                boolean big = text.length > 1 && text[0] == (byte) 0xfe && text[1] == (byte) 0xff;
                String s = new String(text, big ? StandardCharsets.UTF_16BE : StandardCharsets.UTF_16LE);
                return s.startsWith("\ufeff") ? s.substring(1) : s;
            case 2:
                return new String(text, StandardCharsets.UTF_16BE);
            case 3:
                return new String(text, StandardCharsets.UTF_8);
            default:
                // Officially ISO 8859-1, but older files have whatever their computer used.
                return Encoding.decode(text);
        }
    }

    // Vorbis comments

    private void flac(InputStream in) throws IOException {
        for (boolean last = false; !last && more(); ) {
            int kind = byteOf(in);
            last = (kind & 0x80) != 0;
            long length = number(bytes(in, 3), 3);
            if ((kind & 0x7f) == 4) comments(new Limited(in, length));
            else skip(in, length);
        }
    }

    private void ogg(InputStream in) throws IOException {
        Packets packets = new Packets(in);
        skip(packets, Long.MAX_VALUE);
        packets.next();
        InputStream packet = new Limited(packets, MAX_OGG);
        byte[] kind = bytes(packet, 4);
        if (latin(kind).equals("\3vor")) skip(packet, 3);
        else if (latin(kind).equals("Opus")) skip(packet, 4);
        else if ((kind[0] & 0x7f) != 4) return;
        comments(packet);
    }

    private void comments(InputStream in) throws IOException {
        skip(in, little(in));
        for (long left = little(in); left > 0 && more(); left--) {
            long length = little(in);
            if (length > MAX_TEXT) {
                skip(in, length);
                continue;
            }
            String comment = new String(bytes(in, (int) length), StandardCharsets.UTF_8);
            int is = comment.indexOf('=');
            if (is > 0 && isLyrics(comment.substring(0, is))) offer(comment.substring(is + 1));
        }
        skip(in, Long.MAX_VALUE);
    }

    // WAV and AIFF, which can have an ID3 tag among their chunks

    private void chunks(InputStream in, boolean little) throws IOException {
        bytes(in, 8);
        while (more()) {
            String id = latin(bytes(in, 4));
            long length = little ? little(in) : number(bytes(in, 4), 4);
            InputStream chunk = new Limited(in, length + (length & 1));
            if (id.equalsIgnoreCase("ID3 ")) {
                byte[] start = bytes(chunk, 4);
                if (latin(start).startsWith("ID3")) id3(chunk, start[3]);
                return;
            }
            skip(chunk, Long.MAX_VALUE);
        }
    }

    // MP4

    /** Goes through the atoms in this one, and into those on the way to the lyrics. */
    private void atoms(InputStream in, long length, String... wanted) throws IOException {
        List<String> names = Arrays.asList(wanted);
        InputStream inside = new Limited(in, length);
        while (more()) {
            byte[] head = head(inside, 8);
            if (head == null) return;
            long size = number(head, 4) - 8;
            String name = latin(Arrays.copyOfRange(head, 4, 8));
            if (size == -7) size = number(bytes(inside, 8), 8) - 16;
            else if (size == -8) size = Long.MAX_VALUE;
            if (size < 0) return;
            InputStream atom = new Limited(inside, size);
            if (names.contains(name)) {
                if (name.equals("moov")) atoms(atom, size, "udta");
                else if (name.equals("udta")) atoms(atom, size, "meta");
                else if (name.equals("meta")) {
                    // Zero, except in QuickTime's form, where the first atom begins right here.
                    skip(atom, number(bytes(atom, 4), 4) - 4);
                    atoms(atom, size, "ilst");
                } else if (name.equals("ilst")) atoms(atom, size, "\u00a9lyr", "----");
                else item(atom, name.equals("----"));
                // Each is there once, except for the entries of the list.
                if (names.size() == 1) return;
            }
            skip(atom, Long.MAX_VALUE);
        }
    }

    /** One entry of the list. Those with a name of their own say it in an atom before the data. */
    private void item(InputStream in, boolean named) throws IOException {
        boolean lyrics = !named;
        while (more()) {
            byte[] head = head(in, 8);
            long size = head == null ? -1 : number(head, 4) - 8;
            if (size < 0) return;
            InputStream atom = new Limited(in, size);
            String name = latin(Arrays.copyOfRange(head, 4, 8));
            if (size <= MAX_TEXT && (name.equals("name") || name.equals("data") && lyrics)) {
                byte[] data = all(atom);
                if (name.equals("name")) lyrics = data.length > 4 && isLyrics(new String(data, 4, data.length - 4, StandardCharsets.UTF_8));
                else if (data.length > 8) offer(text(data, 8, data.length, data[3] == 2 ? 2 : 3));
            }
            skip(atom, Long.MAX_VALUE);
        }
    }

    // Reading

    private static int byteOf(InputStream in) throws IOException {
        int b = in.read();
        if (b < 0) throw new EOFException();
        return b;
    }

    private static byte[] bytes(InputStream in, int count) throws IOException {
        byte[] out = new byte[count];
        for (int at = 0, n; at < count; at += n) if ((n = in.read(out, at, count - at)) < 0) throw new EOFException();
        return out;
    }

    /** The next entry's first bytes, or null when there's no other. */
    private static byte[] head(InputStream in, int count) throws IOException {
        int first = in.read();
        if (first < 0) return null;
        byte[] out = new byte[count];
        out[0] = (byte) first;
        System.arraycopy(bytes(in, count - 1), 0, out, 1, count - 1);
        return out;
    }

    private static byte[] all(InputStream in) throws IOException {
        return Disk.read(in, MAX_TEXT);
    }

    /** Skips so many bytes, or as many as there are. */
    private static void skip(InputStream in, long count) throws IOException {
        while (count > 0) {
            long n = in.skip(count);
            if (n <= 0) {
                if (in.read() < 0) return;
                n = 1;
            }
            count -= n;
        }
    }

    private static long number(byte[] data, int count) {
        long n = 0;
        for (int i = 0; i < count; i++) n = n << 8 | data[i] & 255;
        return n;
    }

    private static long little(InputStream in) throws IOException {
        byte[] b = bytes(in, 4);
        return (b[3] & 255L) << 24 | (b[2] & 255) << 16 | (b[1] & 255) << 8 | b[0] & 255;
    }

    /** Seven bits in each byte. Older versions of iTunes wrote ordinary numbers instead. */
    private static long syncsafe(byte[] b) {
        if ((b[0] | b[1] | b[2] | b[3]) < 0) return number(b, 4);
        return (long) b[0] << 21 | b[1] << 14 | b[2] << 7 | b[3];
    }

    private static String latin(byte[] data) {
        return new String(data, StandardCharsets.ISO_8859_1);
    }

    /** Ends after so many bytes. */
    private static final class Limited extends FilterInputStream {
        private long left;

        Limited(InputStream in, long length) {
            super(in);
            left = Math.max(0, length);
        }

        @Override
        public int read() throws IOException {
            if (left == 0) return -1;
            int b = in.read();
            if (b >= 0) left--;
            return b;
        }

        @Override
        public int read(byte[] b, int from, int count) throws IOException {
            if (left == 0) return -1;
            int n = in.read(b, from, (int) Math.min(count, left));
            if (n > 0) left -= n;
            return n;
        }

        @Override
        public long skip(long count) throws IOException {
            long n = in.skip(Math.min(count, left));
            left -= Math.max(0, n);
            return n;
        }

        @Override
        public boolean markSupported() {
            return false;
        }
    }

    /** Leaves out the zeros that ID3 can put after each 0xff. */
    private static final class Unsynced extends FilterInputStream {
        private boolean marked;

        Unsynced(InputStream in) {
            super(in);
        }

        @Override
        public int read() throws IOException {
            int b = in.read();
            if (marked && b == 0) b = in.read();
            marked = b == 255;
            return b;
        }

        @Override
        public int read(byte[] b, int from, int count) throws IOException {
            for (int i = 0; i < count; i++) {
                int x = read();
                if (x < 0) return i == 0 ? -1 : i;
                b[from + i] = (byte) x;
            }
            return count;
        }

        /** The zeros count for nothing, so what's skipped has to be read. */
        @Override
        public long skip(long count) throws IOException {
            long n = 0;
            while (n < count && read() >= 0) n++;
            return n;
        }
    }

    /** One packet of an Ogg file after the other. They are cut into pages, and other streams can be between those. */
    private static final class Packets extends InputStream {
        private final InputStream in;
        private long stream = -1;
        private byte[] pieces = {};
        private int piece, left, pages;
        private boolean last;

        /** @param in after the first page's "OggS" */
        Packets(InputStream in) {
            this.in = in;
        }

        void next() {
            last = false;
        }

        @Override
        public int read() throws IOException {
            byte[] one = new byte[1];
            return read(one, 0, 1) < 0 ? -1 : one[0] & 255;
        }

        @Override
        public int read(byte[] b, int from, int count) throws IOException {
            while (left == 0) {
                if (last) return -1;
                while (piece == pieces.length) page();
                left = pieces[piece++] & 255;
                // Only a packet's last piece is shorter than this.
                last = left < 255;
            }
            int n = in.read(b, from, Math.min(count, left));
            if (n < 0) throw new EOFException();
            left -= n;
            return n;
        }

        private void page() throws IOException {
            if (pages > 0 && !latin(bytes(in, 4)).equals("OggS") || ++pages > MAX_PAGES) throw new IOException("no page");
            byte[] head = bytes(in, 23);
            long number = number(Arrays.copyOfRange(head, 10, 14), 4);
            byte[] table = bytes(in, head[22] & 255);
            if (stream == -1) stream = number;
            if (stream == number) {
                pieces = table;
                piece = 0;
                return;
            }
            long length = 0;
            for (byte x : table) length += x & 255;
            Tags.skip(in, length);
        }
    }
}
