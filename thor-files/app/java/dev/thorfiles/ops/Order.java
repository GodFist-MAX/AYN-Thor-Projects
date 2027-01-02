package dev.thorfiles.ops;

import dev.thorfiles.fs.FilePath;

import java.io.DataInputStream;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** What somebody asked for. It is on disk before the work begins. */
final class Order {
    /** One thing that was picked, and where it goes. */
    static final class Item {
        /** Which of the order's sources "from" and "to" belong to. */
        final int a, b;
        final String from, to;
        /** "to" is the folder that it goes into, under its own name. */
        final boolean into;
        /** What it has to be like, or -1. Something else is left alone. */
        long size = -1, modified = -1;
        /** The copies of the same content that stay. */
        List<Entry.Keeper> keepers;
        /** A second try of something in this folder, which was to be removed. Afterwards it goes as well, if it is empty. */
        String tidy;
        /** A second try. If it is a folder, the first one has made the one at the target, or has asked about it. */
        boolean second;
        /** RESTORE: what the place calls it in its own trash. Then it has no "from". */
        String note;

        Item(int a, String from, int b, String to, boolean into) {
            this.a = a;
            this.from = from;
            this.b = b;
            this.to = to;
            this.into = into;
        }

        /** The path that it gets, as far as one can say beforehand. */
        String target() {
            return into ? FilePath.join(to, FilePath.name(from)) : to;
        }
    }

    final Job.Kind kind;
    long created = System.currentTimeMillis();
    final List<String> sources = new ArrayList<>();
    final List<Item> items = new ArrayList<>();
    /** UNDO: the job that it takes back, and what that did in the first place. */
    long undoes;
    Job.Kind of;
    /** The job that did not get through with everything, and whose rest this one does. */
    long again;
    /** UNDO: it takes back an undo, so that the work is done again. */
    boolean redo;
    /** The user already knows that it can't be undone. */
    boolean confirmed;
    /** What to do with every conflict, for work that nobody watches. Such a job asks nothing. Null: ask. */
    Choice fixed;
    /** WORK: what it is called. */
    String title;
    Errand work;
    /** The job whose work asked for this and waits for it, or null. */
    Job outer;

    Order(Job.Kind kind) {
        this.kind = kind;
    }

    int source(String id) {
        int i = sources.indexOf(id);
        if (i >= 0) return i;
        if (sources.size() == 255) throw new IllegalArgumentException("too many places for one job");
        sources.add(id);
        return sources.size() - 1;
    }

    Item add(Way p) {
        Item i = new Item(p.source == null ? 0 : source(p.source), p.path, p.toSource == null ? 0 : source(p.toSource), p.to, p.into);
        i.size = p.size;
        i.modified = p.modified;
        i.note = p.note;
        items.add(i);
        return i;
    }

    void write(File f) throws IOException {
        SmallFile.write(f, out -> {
            out.writeByte(kind.ordinal());
            out.writeLong(created);
            out.writeLong(undoes);
            out.writeLong(again);
            out.writeBoolean(redo);
            out.writeBoolean(confirmed);
            out.writeByte(fixed == null ? -1 : fixed.ordinal());
            out.writeByte(of == null ? -1 : of.ordinal());
            SmallFile.text(out, title);
            out.writeInt(sources.size());
            for (String s : sources) out.writeUTF(s);
            out.writeInt(items.size());
            for (Item i : items) {
                out.writeByte(i.a);
                out.writeByte(i.b);
                SmallFile.text(out, i.from);
                SmallFile.text(out, i.to);
                out.writeBoolean(i.into);
                out.writeLong(i.size);
                out.writeLong(i.modified);
                SmallFile.text(out, i.tidy);
                out.writeBoolean(i.second);
                out.writeInt(i.keepers == null ? 0 : i.keepers.size());
                if (i.keepers == null) continue;
                for (Entry.Keeper k : i.keepers) {
                    out.writeByte(k.source);
                    out.writeUTF(k.path);
                    out.writeLong(k.size);
                    out.writeLong(k.modified);
                }
            }
            for (Item i : items) if (i.note != null) out.writeUTF(i.note);
        });
    }

    static Order read(File f) throws IOException {
        try (DataInputStream in = SmallFile.read(f)) {
            Order o = new Order(Job.Kind.values()[in.readUnsignedByte()]);
            o.created = in.readLong();
            o.undoes = in.readLong();
            o.again = in.readLong();
            o.redo = in.readBoolean();
            o.confirmed = in.readBoolean();
            int fixed = in.readByte();
            o.fixed = fixed < 0 ? null : Choice.values()[fixed];
            int of = in.readByte();
            o.of = of < 0 ? null : Job.Kind.values()[of];
            o.title = SmallFile.text(in);
            for (int n = in.readInt(); n > 0; n--) o.sources.add(in.readUTF());
            for (int n = in.readInt(); n > 0; n--) {
                int a = in.readUnsignedByte(), b = in.readUnsignedByte();
                Item i = new Item(a, SmallFile.text(in), b, SmallFile.text(in), in.readBoolean());
                i.size = in.readLong();
                i.modified = in.readLong();
                i.tidy = SmallFile.text(in);
                i.second = in.readBoolean();
                int keepers = in.readInt();
                if (keepers > 0) i.keepers = new ArrayList<>();
                for (; keepers > 0; keepers--) {
                    i.keepers.add(new Entry.Keeper(in.readUnsignedByte(), in.readUTF(), in.readLong(), in.readLong()));
                }
                o.items.add(i);
            }
            if (o.kind == Job.Kind.RESTORE) for (Item i : o.items) if (i.from == null) i.note = in.readUTF();
            return o;
        }
    }
}
