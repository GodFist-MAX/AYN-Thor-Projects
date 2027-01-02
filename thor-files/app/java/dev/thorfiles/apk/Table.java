package dev.thorfiles.apk;

import dev.thorfiles.fs.SourceException;

import java.util.ArrayList;
import java.util.List;

/** The resources of an app: what a number such as 0x7f100023 in its other files stands for. They can come from several files. */
final class Table {
    private static final int TEXTS = 0x0001, PACKAGE = 0x0200, TYPE = 0x0201;
    private static final int SPARSE = 1, SHORT = 2;
    private static final int COMPLEX = 1, COMPACT = 8;
    private static final int MOST_STEPS = 20;

    /** One of the values that a resource has. */
    static final class Choice {
        final Config config;
        final Value value;

        Choice(Config config, Value value) {
            this.config = config;
            this.value = value;
        }
    }

    private static final class Pack {
        int id, firstType;
        /** Values are numbers in the first one, which all packs of a file share. */
        Strings texts, types, keys;
        final List<Type> all = new ArrayList<>();
    }

    /** The values of one type, such as "string", for one kind of device. */
    private static final class Type {
        Raw r;
        int id, flags, count, head;
        long entries;
        Config config;
    }

    private final List<Pack> packs = new ArrayList<>();

    Table(byte[] file) throws SourceException {
        add(file);
    }

    /** What another part of the same app has, such as its texts in one language. */
    void add(byte[] file) throws SourceException {
        Raw all = new Raw(file);
        List<Pack> some = new ArrayList<>();
        Strings texts = null;
        for (long at = all.u16(2), end = Math.min(all.size(), all.u32(4)); at + 8 <= end; ) {
            Raw chunk = chunk(all, at, end);
            at += chunk.size();
            if (chunk.u16(0) == TEXTS && texts == null) texts = new Strings(chunk);
            else if (chunk.u16(0) == PACKAGE) some.add(pack(chunk));
        }
        for (Pack p : some) p.texts = texts;
        packs.addAll(some);
    }

    private static Raw chunk(Raw in, long at, long end) throws SourceException {
        long size = in.u32(at + 4);
        if (size < 8 || in.u16(at + 2) > size || size > end - at) throw Raw.damaged();
        return in.piece(at, size);
    }

    private static Pack pack(Raw r) throws SourceException {
        Pack p = new Pack();
        p.id = r.i32(8);
        long types = r.u32(268), keys = r.u32(276);
        p.firstType = r.u16(2) >= 288 ? r.i32(284) : 0;
        for (long at = r.u16(2); at + 8 <= r.size(); ) {
            Raw chunk = chunk(r, at, r.size());
            int type = chunk.u16(0);
            if (type == TEXTS && at == types) p.types = new Strings(chunk);
            else if (type == TEXTS && at == keys) p.keys = new Strings(chunk);
            else if (type == TYPE) p.all.add(type(chunk));
            at += chunk.size();
        }
        return p;
    }

    private static Type type(Raw r) throws SourceException {
        Type t = new Type();
        t.r = r;
        t.head = r.u16(2);
        t.id = r.u8(8);
        t.flags = r.u8(9);
        t.entries = r.u32(16);
        t.config = new Config(r.piece(20, Math.min(r.u32(20), r.size() - 20)));
        long n = r.u32(12), room = (r.size() - t.head) / ((t.flags & SHORT) != 0 ? 2 : 4);
        if (n > room) throw Raw.damaged();
        t.count = (int) n;
        return t;
    }

    /** Where the value stands in the chunk, or -1 if there is none for this kind of device. */
    private static long entry(Type t, int i) throws SourceException {
        if ((t.flags & SPARSE) != 0) {
            for (int a = 0, b = t.count - 1; a <= b; ) {
                int m = (a + b) >>> 1, k = t.r.u16(t.head + 4L * m);
                if (k == i) return t.entries + 4L * t.r.u16(t.head + 4L * m + 2);
                if (k < i) a = m + 1;
                else b = m - 1;
            }
            return -1;
        }
        if (i >= t.count) return -1;
        if ((t.flags & SHORT) != 0) {
            int k = t.r.u16(t.head + 2L * i);
            return k == 0xFFFF ? -1 : t.entries + 4L * k;
        }
        long k = t.r.u32(t.head + 4L * i);
        return k == 0xFFFFFFFFL ? -1 : t.entries + k;
    }

    /** The value at this place, or null if it is a whole group of them, such as a style. */
    private static Value value(Pack p, Raw r, long at) throws SourceException {
        int flags = r.u16(at + 2);
        if ((flags & COMPACT) != 0) return value(p, flags >> 8, r.i32(at + 4));
        if ((flags & COMPLEX) != 0) return null;
        long v = at + r.u16(at);
        return value(p, r.u8(v + 3), r.i32(v + 4));
    }

    private static Value value(Pack p, int type, int data) throws SourceException {
        return new Value(type, data, type == Value.TEXT && p.texts != null ? p.texts.get(data) : null);
    }

    /** All values of this resource. */
    List<Choice> all(int id) throws SourceException {
        List<Choice> some = new ArrayList<>();
        for (Pack p : packs) {
            if (p.id != id >>> 24) continue;
            for (Type t : p.all) {
                if (t.id != (id >> 16 & 0xFF)) continue;
                long at = entry(t, id & 0xFFFF);
                Value v = at < 0 ? null : value(p, t.r, at);
                if (v != null) some.add(new Choice(t.config, v));
            }
        }
        return some;
    }

    /** The value that fits best, or null. It can be a reference itself. */
    Value find(int id, Config.Want want) throws SourceException {
        Choice best = null;
        List<Choice> all = all(id);
        for (Choice c : all) if (c.config.beats(best == null ? null : best.config, want)) best = c;
        // Some apps have a text or a picture only for special devices. That is still better than nothing.
        return best != null ? best.value : all.isEmpty() ? null : all.get(0).value;
    }

    /** Follows references until something else comes. What is Android's own stays a reference. */
    Value solve(Value v, Config.Want want) throws SourceException {
        for (int i = 0; v != null && v.isReference(); i++) {
            if (i == MOST_STEPS) return null;
            Value next = find(v.data, want);
            if (next == null) return v;
            v = next;
        }
        return v;
    }

    /** Such as "string/app_name", or null. */
    String name(int id) throws SourceException {
        for (Pack p : packs) {
            if (p.id != id >>> 24 || p.types == null || p.keys == null) continue;
            for (Type t : p.all) {
                if (t.id != (id >> 16 & 0xFF)) continue;
                long at = entry(t, id & 0xFFFF);
                if (at < 0) continue;
                boolean compact = (t.r.u16(at + 2) & COMPACT) != 0;
                String type = p.types.get(t.id - 1 - p.firstType), key = p.keys.get(compact ? t.r.u16(at) : t.r.i32(at + 4));
                return type == null || key == null ? null : type + "/" + key;
            }
        }
        return null;
    }
}
