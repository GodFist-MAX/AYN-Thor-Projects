package dev.thorfiles.apk;

import dev.thorfiles.fs.SourceException;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** An XML file as the app packer compiles it: a tree of tags. The one at the top may be missing its name only in damaged files. */
final class Xml {
    static final String ANDROID = "http://schemas.android.com/apk/res/android";
    private static final int TEXTS = 0x0001, FILE = 0x0003, SPACE = 0x0100, TAG = 0x0102, END = 0x0103, TEXT = 0x0104, NUMBERS = 0x0180;
    private static final int DEEPEST = 200, MOST = 300_000;

    /** What it starts with. */
    private static final int HEAD = 0x0008_0003;

    static final class Attribute {
        /** Android knows its own attributes by this number alone. 0 if it has none. */
        final int id;
        final String space, name;
        final Value value;
        /** The text that the value was made from, or null. Android reads some attributes from this one. */
        final String raw;

        Attribute(int id, String space, String name, Value value, String raw) {
            this.id = id;
            this.space = space;
            this.name = name;
            this.value = value;
            this.raw = raw;
        }
    }

    final String space, name;
    final List<Attribute> attributes = new ArrayList<>();
    final List<Xml> children = new ArrayList<>();
    /** The text between its tags, or null. */
    String text;
    /** The short names of namespaces, by their addresses. Only the top tag has them. */
    Map<String, String> spaces;

    private Xml(String space, String name) {
        this.space = space;
        this.name = name == null ? "" : name;
    }

    /** Whether a file that starts like this is one of these. */
    static boolean fits(byte[] head) throws SourceException {
        return head.length >= 8 && new Raw(head).i32(0) == HEAD;
    }

    static Xml read(byte[] file) throws SourceException {
        Raw all = new Raw(file);
        Strings texts = null;
        int[] ids = {};
        Xml top = null;
        Map<String, String> spaces = new LinkedHashMap<>();
        ArrayDeque<Xml> open = new ArrayDeque<>();
        int count = 0;
        for (long at = all.u16(2), end = Math.min(all.size(), all.u32(4)); at + 8 <= end; ) {
            int type = all.u16(at), head = all.u16(at + 2);
            long size = all.u32(at + 4);
            if (size < 8 || head > size || size > end - at) throw Raw.damaged();
            Raw chunk = all.piece(at, size);
            at += size;
            if (type == TEXTS) {
                if (texts == null) texts = new Strings(chunk);
                continue;
            }
            if (type == NUMBERS) {
                ids = new int[(int) ((size - head) / 4)];
                for (int i = 0; i < ids.length; i++) ids[i] = chunk.i32(head + 4L * i);
                continue;
            }
            if (type < SPACE || type > TEXT) continue;
            if (texts == null) throw Raw.damaged();
            switch (type) {
                case SPACE:
                    spaces.putIfAbsent(texts.get(chunk.i32(head + 4)), texts.get(chunk.i32(head)));
                    break;
                case TAG:
                    Xml tag = tag(chunk, head, texts, ids);
                    if (++count > MOST || open.size() >= DEEPEST) {
                        throw new SourceException(SourceException.Kind.UNSUPPORTED, "A list in this app package is far too long. It looks like a trap.");
                    }
                    if (!open.isEmpty()) open.peek().children.add(tag);
                    else if (top == null) top = tag;
                    open.push(tag);
                    break;
                case END:
                    if (!open.isEmpty()) open.pop();
                    break;
                case TEXT:
                    String s = texts.get(chunk.i32(head));
                    if (s != null && !open.isEmpty()) open.peek().text = open.peek().text == null ? s : open.peek().text + s;
                    break;
                default:
                    break;
            }
        }
        if (top == null) throw Raw.damaged();
        top.spaces = spaces;
        return top;
    }

    private static Xml tag(Raw r, int at, Strings texts, int[] ids) throws SourceException {
        Xml x = new Xml(texts.get(r.i32(at)), texts.get(r.i32(at + 4)));
        int first = at + r.u16(at + 8), step = r.u16(at + 10), n = r.u16(at + 12);
        if (n > 0 && step < 20) throw Raw.damaged();
        for (int i = 0; i < n; i++) {
            long a = first + (long) i * step;
            int name = r.i32(a + 4), type = r.u8(a + 15), data = r.i32(a + 16);
            x.attributes.add(new Attribute(name >= 0 && name < ids.length ? ids[name] : 0, texts.get(r.i32(a)), texts.get(name),
                    new Value(type, data, type == Value.TEXT ? texts.get(data) : null), texts.get(r.i32(a + 8))));
        }
        return x;
    }

    /** One of Android's own attributes, or null. */
    Value android(int id) {
        for (Attribute a : attributes) if (a.id == id) return a.value;
        return null;
    }

    /** An attribute without a namespace, or null. */
    String plain(String name) {
        for (Attribute a : attributes) {
            if (name.equals(a.name) && (a.space == null || a.space.isEmpty())) return a.raw != null ? a.raw : a.value.toString();
        }
        return null;
    }

    /** The tags with this name right below this one. */
    List<Xml> all(String name) {
        List<Xml> some = new ArrayList<>();
        for (Xml x : children) if (x.name.equals(name)) some.add(x);
        return some;
    }

    /** The first tag with this name right below this one, or null. */
    Xml one(String name) {
        for (Xml x : children) if (x.name.equals(name)) return x;
        return null;
    }
}
