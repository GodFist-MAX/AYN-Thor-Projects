package dev.thorfiles.archive;

import java.io.ByteArrayOutputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.zip.CRC32;

/** Puts a .zip together by hand, also one that no packer would make. Its files aren't compressed. */
final class MadeZip {
    private final ByteArrayOutputStream out = new ByteArrayOutputStream(), list = new ByteArrayOutputStream();
    private Charset names = StandardCharsets.UTF_8;
    private boolean unicode = true;
    private int count, last;
    /** What the next file's line in the list says instead of the truth, or -1. */
    private long size = -1, packed = -1, offset = -1;
    private int maker = 3, mode = 0100644, method;

    MadeZip names(String charset) {
        names = Charset.forName(charset);
        unicode = false;
        return this;
    }

    /** 3 is Unix, 0 is DOS, whose programs use backslashes sometimes. */
    MadeZip maker(int maker) {
        this.maker = maker;
        return this;
    }

    MadeZip mode(int mode) {
        this.mode = mode;
        return this;
    }

    MadeZip claims(long size, long packed) {
        this.size = size;
        this.packed = packed;
        return this;
    }

    MadeZip method(int method) {
        this.method = method;
        return this;
    }

    /** The next line of the list points to this place. */
    MadeZip at(long offset) {
        this.offset = offset;
        return this;
    }

    /** Where the file before starts. */
    int last() {
        return last;
    }

    MadeZip file(String name, String text) {
        return file(name, text.getBytes(StandardCharsets.UTF_8));
    }

    MadeZip file(String name, byte[] data) {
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
        number(list, 0x02014B50L, 4);
        number(list, maker << 8 | 20, 2);
        fields(list, raw, size < 0 ? data.length : size, packed < 0 ? data.length : packed, c.getValue());
        number(list, 0, 2);
        number(list, 0, 2 + 2 + 2);
        number(list, (long) mode << 16, 4);
        number(list, offset < 0 ? last : offset, 4);
        list.writeBytes(raw);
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

    byte[] bytes() {
        return bytes("");
    }

    byte[] bytes(String comment) {
        ByteArrayOutputStream all = new ByteArrayOutputStream();
        all.writeBytes(out.toByteArray());
        all.writeBytes(list.toByteArray());
        number(all, 0x06054B50L, 4);
        number(all, 0, 4);
        number(all, count, 2);
        number(all, count, 2);
        number(all, list.size(), 4);
        number(all, out.size(), 4);
        number(all, comment.length(), 2);
        all.writeBytes(comment.getBytes(StandardCharsets.ISO_8859_1));
        return all.toByteArray();
    }

    /** Little end first. */
    static void number(ByteArrayOutputStream to, long v, int bytes) {
        for (int i = 0; i < bytes; i++) to.write((int) (i < 8 ? v >>> 8 * i : 0));
    }
}
