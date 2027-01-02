package dev.thorfiles.archive;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.zip.CRC32;

/** Bytes that are put together in memory, with the numbers that archives are made of. */
final class Buf extends ByteArrayOutputStream {
    Buf(int size) {
        super(size);
    }

    /** The bytes themselves, and more behind them. */
    byte[] array() {
        return buf;
    }

    /** Around the first bytes of this array, without a copy. */
    static Buf of(byte[] b, int len) {
        Buf all = new Buf(0);
        all.buf = b;
        all.count = len;
        return all;
    }

    Buf add(byte[] b) {
        write(b, 0, b.length);
        return this;
    }

    Buf u8(int v) {
        write(v);
        return this;
    }

    /** Little end first. */
    Buf number(long v, int bytes) {
        for (int i = 0; i < bytes; i++) write((int) (v >>> 8 * i));
        return this;
    }

    Buf u16(int v) {
        return number(v, 2);
    }

    Buf u32(long v) {
        return number(v, 4);
    }

    Buf u64(long v) {
        return number(v, 8);
    }

    /** Takes back the last bytes. */
    void cut(int n) {
        count -= n;
    }

    long crc() {
        CRC32 c = new CRC32();
        c.update(buf, 0, count);
        return c.getValue();
    }

    void to(Output out) throws IOException {
        out.write(buf, 0, count);
    }
}
