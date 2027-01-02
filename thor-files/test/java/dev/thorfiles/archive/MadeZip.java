package dev.thorfiles.archive;

import java.io.ByteArrayOutputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.zip.CRC32;

/** Puts a .zip together by hand, also one that no packer would make. Its files aren't compressed. */
public final class MadeZip {
    private final ByteArrayOutputStream out = new ByteArrayOutputStream(), list = new ByteArrayOutputStream();
    private Charset names = StandardCharsets.UTF_8;
    private boolean unicode = true;
    private int count, last;
    /** What the next file's line in the list says instead of the truth, or -1. */
    private long size = -1, packed = -1, offset = -1;
    private int maker = 3, mode = 0100644, method;
    private boolean large;

    public MadeZip names(String charset) {
        names = Charset.forName(charset);
        unicode = false;
        return this;
    }

    /** 3 is Unix, 0 is DOS, whose programs use backslashes sometimes. */
    public MadeZip maker(int maker) {
        this.maker = maker;
        return this;
    }

    public MadeZip mode(int mode) {
        this.mode = mode;
        return this;
    }

    public MadeZip claims(long size, long packed) {
        this.size = size;
        this.packed = packed;
        return this;
    }

    /** All numbers in the list and at its end stand in the longer fields, as if they were too large for the short ones. */
    public MadeZip large() {
        large = true;
        return this;
    }

    public MadeZip method(int method) {
        this.method = method;
        return this;
    }

    /** The next line of the list points to this place. */
    public MadeZip at(long offset) {
        this.offset = offset;
        return this;
    }

    /** Where the file before starts. */
    public int last() {
        return last;
    }

    public MadeZip file(String name, String text) {
        return file(name, text.getBytes(StandardCharsets.UTF_8));
    }

    public MadeZip file(String name, byte[] data) {
        byte[] raw = name.getBytes(names);
        CRC32 c = new CRC32();
        c.update(data);
        last = out.size();
        if (offset < 0) {
            number(out, 0x04034B50L, 4);
            fields(out, raw, data.length, data.length, c.getValue());
            number(out, 0, 2);
            out.writeBytes(raw);
            out.writeBytes(data);
        }
        long realSize = size < 0 ? data.length : size, realPacked = packed < 0 ? data.length : packed, place = offset < 0 ? last : offset;
        number(list, 0x02014B50L, 4);
        number(list, maker << 8 | 20, 2);
        fields(list, raw, large ? 0xFFFFFFFFL : realSize, large ? 0xFFFFFFFFL : realPacked, c.getValue());
        number(list, large ? 32 : 0, 2);
        number(list, 0, 2);
        number(list, large ? 0xFFFF : 0, 2);
        number(list, 0, 2);
        number(list, (long) mode << 16, 4);
        number(list, large ? 0xFFFFFFFFL : place, 4);
        list.writeBytes(raw);
        if (large) {
            number(list, 1, 2);
            number(list, 28, 2);
            number(list, realSize, 8);
            number(list, realPacked, 8);
            number(list, place, 8);
            number(list, 0, 4);
        }
        count++;
        size = packed = offset = -1;
        mode = 0100644;
        method = 0;
        return this;
    }

    private void fields(ByteArrayOutputStream to, byte[] name, long size, long packed, long crc) {
        number(to, 20, 2);
        number(to, unicode ? 2048 : 0, 2);
        number(to, method, 2);
        number(to, 7 << 11 | 8 << 5 | 5, 2);
        number(to, 44 << 9 | 5 << 5 | 6, 2);
        number(to, crc, 4);
        number(to, packed, 4);
        number(to, size, 4);
        number(to, name.length, 2);
    }

    public byte[] bytes() {
        return bytes("");
    }

    public byte[] bytes(String comment) {
        ByteArrayOutputStream all = new ByteArrayOutputStream();
        all.writeBytes(out.toByteArray());
        all.writeBytes(list.toByteArray());
        if (large) {
            number(all, 0x06064B50L, 4);
            number(all, 44, 8);
            number(all, 45 << 16 | 45, 4);
            number(all, 0, 4 + 4);
            number(all, count, 8);
            number(all, count, 8);
            number(all, list.size(), 8);
            number(all, out.size(), 8);
            number(all, 0x07064B50L, 4);
            number(all, 0, 4);
            number(all, out.size() + list.size(), 8);
            number(all, 1, 4);
        }
        number(all, 0x06054B50L, 4);
        number(all, 0, 4);
        number(all, large ? 0xFFFF : count, 2);
        number(all, large ? 0xFFFF : count, 2);
        number(all, large ? 0xFFFFFFFFL : list.size(), 4);
        number(all, large ? 0xFFFFFFFFL : out.size(), 4);
        number(all, comment.length(), 2);
        all.writeBytes(comment.getBytes(StandardCharsets.ISO_8859_1));
        return all.toByteArray();
    }

    /** Little end first. */
    public static void number(ByteArrayOutputStream to, long v, int bytes) {
        for (int i = 0; i < bytes; i++) to.write((int) (i < 8 ? v >>> 8 * i : 0));
    }
}
