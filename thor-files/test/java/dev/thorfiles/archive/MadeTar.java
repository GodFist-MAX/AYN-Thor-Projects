package dev.thorfiles.archive;

import java.io.ByteArrayOutputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/** Puts a .tar together by hand, also one that no packer would make. */
final class MadeTar {
    private final ByteArrayOutputStream out = new ByteArrayOutputStream();
    private Charset names = StandardCharsets.UTF_8;
    /** The size field of the next head instead of the right one, or null. */
    private byte[] size;

    MadeTar names(String charset) {
        names = Charset.forName(charset);
        return this;
    }

    MadeTar claims(byte[] size) {
        this.size = size;
        return this;
    }

    MadeTar file(String name, String text) {
        return add('0', name, "", text.getBytes(StandardCharsets.UTF_8));
    }

    MadeTar file(String name, byte[] data) {
        return add('0', name, "", data);
    }

    MadeTar add(char kind, String name, String target, byte[] data) {
        byte[] h = new byte[512];
        put(h, 0, name.getBytes(names), 100);
        put(h, 100, "0000644".getBytes(StandardCharsets.US_ASCII), 8);
        put(h, 124, size != null ? size : octal(data.length, 11), 12);
        put(h, 136, octal(1_714_979_290L, 11), 12);
        h[156] = (byte) kind;
        put(h, 157, target.getBytes(names), 100);
        put(h, 257, "ustar".getBytes(StandardCharsets.US_ASCII), 6);
        put(h, 263, "00".getBytes(StandardCharsets.US_ASCII), 2);
        Arrays.fill(h, 148, 156, (byte) ' ');
        int sum = 0;
        for (byte b : h) sum += b & 0xFF;
        put(h, 148, octal(sum, 6), 7);
        out.writeBytes(h);
        out.writeBytes(data);
        out.writeBytes(new byte[-data.length & 511]);
        size = null;
        return this;
    }

    static byte[] octal(long v, int digits) {
        return String.format("%0" + digits + "o", v).getBytes(StandardCharsets.US_ASCII);
    }

    private static void put(byte[] h, int at, byte[] what, int most) {
        System.arraycopy(what, 0, h, at, Math.min(what.length, most));
        if (what.length < most) h[at + what.length] = 0;
    }

    /** Without the zeros that end an archive. */
    byte[] open() {
        return out.toByteArray();
    }

    byte[] bytes() {
        return Mem.join(out.toByteArray(), new byte[1024]);
    }
}
