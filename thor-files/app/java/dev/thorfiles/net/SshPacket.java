package dev.thorfiles.net;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/** The numbers and texts in a message of SSH's file transfer, to write and to read. Nothing in a received one is trusted. */
final class SshPacket {
    byte[] bytes;
    int at;
    int end;

    /** To write. The first four bytes are for the length. */
    SshPacket(int type, int room) {
        bytes = new byte[room + 16];
        at = 4;
        put8(type);
    }

    /** To read. */
    SshPacket(byte[] bytes, int from, int end) {
        this.bytes = bytes;
        this.at = from;
        this.end = end;
    }

    private void room(int n) {
        if (bytes.length - at < n) bytes = Arrays.copyOf(bytes, Math.max(at + n, bytes.length * 2));
    }

    SshPacket put8(int v) {
        room(1);
        bytes[at++] = (byte) v;
        return this;
    }

    SshPacket put32(long v) {
        room(4);
        for (int s = 24; s >= 0; s -= 8) bytes[at++] = (byte) (v >> s);
        return this;
    }

    SshPacket put64(long v) {
        return put32(v >>> 32).put32(v);
    }

    SshPacket put(byte[] b, int from, int length) {
        put32(length);
        room(length);
        System.arraycopy(b, from, bytes, at, length);
        at += length;
        return this;
    }

    SshPacket put(byte[] b) {
        return put(b, 0, b.length);
    }

    SshPacket put(String ascii) {
        return put(ascii.getBytes(StandardCharsets.US_ASCII));
    }

    /** Writes the length to its place. The message is complete then. */
    SshPacket done() {
        int length = at - 4;
        for (int i = 0; i < 4; i++) bytes[i] = (byte) (length >> 24 - 8 * i);
        return this;
    }

    boolean more() {
        return at < end;
    }

    private void need(long n) throws IOException {
        if (n < 0 || n > end - at) throw new IOException("An answer of the server is broken.");
    }

    int get8() throws IOException {
        need(1);
        return bytes[at++] & 0xff;
    }

    long get32() throws IOException {
        need(4);
        long v = 0;
        for (int i = 0; i < 4; i++) v = v << 8 | bytes[at++] & 0xff;
        return v;
    }

    long get64() throws IOException {
        long high = get32();
        return high << 32 | get32();
    }

    byte[] get() throws IOException {
        long n = get32();
        need(n);
        byte[] b = Arrays.copyOfRange(bytes, at, at + (int) n);
        at += (int) n;
        return b;
    }

    String text() throws IOException {
        return Names.decode(get());
    }
}
