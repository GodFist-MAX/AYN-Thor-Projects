package dev.thorfiles.apk;

import dev.thorfiles.fs.SourceException;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** A message in Google's format for protocols. Its fields have numbers instead of names. */
final class Proto {
    private static final int NUMBER = 0, EIGHT_BYTES = 1, BYTES = 2, FOUR_BYTES = 5;

    private final Raw r;
    private final List<Integer> fields = new ArrayList<>();
    /** Numbers as they are, and everything else as a piece of bytes. */
    private final List<Object> values = new ArrayList<>();
    private int at;

    Proto(Raw message) throws SourceException {
        r = message;
        while (at < r.size()) {
            long head = number();
            fields.add((int) (head >>> 3));
            switch ((int) (head & 7)) {
                case NUMBER:
                    values.add(number());
                    break;
                case EIGHT_BYTES:
                    values.add(piece(8));
                    break;
                case BYTES:
                    values.add(piece(number()));
                    break;
                case FOUR_BYTES:
                    values.add(piece(4));
                    break;
                default:
                    throw Raw.damaged();
            }
        }
    }

    private long number() throws SourceException {
        long n = 0;
        for (int shift = 0; shift < 64; shift += 7) {
            int b = r.u8(at++);
            n |= (long) (b & 0x7F) << shift;
            if (b < 0x80) return n;
        }
        throw Raw.damaged();
    }

    private Raw piece(long n) throws SourceException {
        Raw p = r.piece(at, n);
        at += p.size();
        return p;
    }

    /** All messages in a field, in their order. */
    List<Proto> all(int field) throws SourceException {
        List<Proto> some = new ArrayList<>();
        for (int i = 0; i < values.size(); i++) if (fields.get(i) == field && values.get(i) instanceof Raw) some.add(new Proto((Raw) values.get(i)));
        return some;
    }

    /** The message in a field. An empty one if there is none, as the format wants it. */
    Proto one(int field) throws SourceException {
        List<Proto> all = all(field);
        return all.isEmpty() ? new Proto(new Raw(new byte[0])) : all.get(all.size() - 1);
    }

    boolean has(int field) {
        return fields.contains(field);
    }

    List<String> texts(int field) {
        List<String> some = new ArrayList<>();
        for (int i = 0; i < values.size(); i++) {
            if (fields.get(i) == field && values.get(i) instanceof Raw) some.add(new String(((Raw) values.get(i)).bytes(), StandardCharsets.UTF_8));
        }
        return some;
    }

    String text(int field) {
        List<String> all = texts(field);
        return all.isEmpty() ? "" : all.get(all.size() - 1);
    }

    /** The number in a field, or 0 if there is none. */
    long number(int field) {
        long n = 0;
        for (int i = 0; i < values.size(); i++) if (fields.get(i) == field && values.get(i) instanceof Long) n = (Long) values.get(i);
        return n;
    }
}
