package dev.thorfiles.nav;

import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.Stop;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.channels.SeekableByteChannel;
import java.nio.charset.Charset;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CoderResult;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;

/** The start of a text file. */
final class Start {
    final String text;
    /** Whether that is all of it. */
    final boolean whole;

    private Start(String text, boolean whole) {
        this.text = text;
        this.whole = whole;
    }

    /** Null if it isn't text. */
    static Start read(FileSource source, String path, int most, Stop stop) throws IOException {
        ByteBuffer b = ByteBuffer.allocate(most + 1);
        try (SeekableByteChannel c = source.open(path, stop)) {
            while (b.hasRemaining() && c.read(b) >= 0) stop.check();
        }
        b.flip();
        boolean whole = b.remaining() <= most;
        if (!whole) b.limit(most);
        byte[] bytes = new byte[b.remaining()];
        b.get(bytes);
        return of(bytes, whole);
    }

    static Start of(byte[] b, boolean whole) {
        Charset marked = mark(b);
        if (marked == null) for (byte x : b) if (x == 0) return null;
        Charset[] tries = {marked != null ? marked : StandardCharsets.UTF_8, Charset.forName("windows-1252"), StandardCharsets.ISO_8859_1};
        for (Charset c : tries) {
            String s = decode(b, c, whole);
            if (s != null) return new Start(s.startsWith("\uFEFF") ? s.substring(1) : s, whole);
        }
        return null;
    }

    /** The encoding that the first bytes name, or null. */
    private static Charset mark(byte[] b) {
        if (b.length > 2 && (b[0] & 255) == 0xEF && (b[1] & 255) == 0xBB && (b[2] & 255) == 0xBF) return StandardCharsets.UTF_8;
        if (b.length > 1 && (b[0] & 255) == 0xFF && (b[1] & 255) == 0xFE) return StandardCharsets.UTF_16LE;
        if (b.length > 1 && (b[0] & 255) == 0xFE && (b[1] & 255) == 0xFF) return StandardCharsets.UTF_16BE;
        return null;
    }

    /** Null if the bytes don't fit. Where the file was cut, half a character at the end is no mistake. */
    private static String decode(byte[] b, Charset c, boolean whole) {
        CharsetDecoder d = c.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT);
        CharBuffer out = CharBuffer.allocate(b.length + 2);
        CoderResult r = d.decode(ByteBuffer.wrap(b), out, whole);
        if (r.isError()) return null;
        out.flip();
        return out.toString();
    }
}
