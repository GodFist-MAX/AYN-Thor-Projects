package dev.thorfiles.vault;

import java.util.Arrays;

/** The 16 bytes that name an item for good, and the letters that stand for them on the storage. */
final class Id {
    static final int SIZE = 16, LETTERS = 26;

    final byte[] bytes;
    final String text;

    Id(byte[] bytes) {
        this.bytes = bytes;
        this.text = Crypto.base32(bytes, SIZE);
    }

    static Id random() {
        return new Id(Crypto.random(SIZE));
    }

    /** Null if these letters aren't an id. */
    static Id read(String text) {
        byte[] b = Crypto.fromBase32(text, SIZE);
        return b == null ? null : new Id(b);
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof Id && Arrays.equals(bytes, ((Id) o).bytes);
    }

    @Override
    public int hashCode() {
        return Arrays.hashCode(bytes);
    }

    @Override
    public String toString() {
        return text;
    }
}
