package dev.thorfiles.fs;

import java.io.IOException;

/** A file or a folder and the source that it is in. */
public final class Spot {
    public final FileSource source;
    public final String path;

    public Spot(FileSource source, String path) {
        this.source = source;
        this.path = path;
    }

    public String name() {
        return path.equals("/") ? source.name() : FilePath.name(path);
    }

    /**
     * The folder above. From the top folder of an archive it is the folder that holds the archive. Null at the very top.
     */
    public Spot up() {
        String p = FilePath.parent(path);
        if (p != null) return new Spot(source, p);
        Spot in = source.inside();
        return in == null ? null : in.up();
    }

    public Spot child(String name) {
        return new Spot(source, FilePath.join(path, name));
    }

    /** Whether it lies in a private place, also in an archive that lies in one. Then nothing about it is written down. */
    public boolean isPrivate() {
        for (Spot s = this; s != null; s = s.source.inside()) if (s.source.can().contains(Can.PRIVATE)) return true;
        return false;
    }

    /** Whether it lies in the source with this id, also in an archive that lies in it. */
    public boolean isIn(String source) {
        for (Spot s = this; s != null; s = s.source.inside()) if (s.source.id().equals(source)) return true;
        return false;
    }

    /** One text that {@link #parse} turns back into the spot, also after a restart. */
    public String save() {
        return save(source.id(), path);
    }

    /** The same for a source that isn't open. */
    public static String save(String source, String path) {
        return source.length() + ":" + source + path;
    }

    /** The spot that {@link #save} wrote down. Throws NOT_FOUND if nothing makes its source any more. */
    public static Spot parse(String saved) throws IOException {
        try {
            int i = saved.indexOf(':');
            int n = Integer.parseInt(saved.substring(0, i));
            return new Spot(Sources.get(saved.substring(i + 1, i + 1 + n)), saved.substring(i + 1 + n));
        } catch (IndexOutOfBoundsException | NumberFormatException e) {
            throw new SourceException(SourceException.Kind.NOT_FOUND, "That place can't be found any more.", e);
        }
    }

    /**
     * What {@link #save} would write now, after a file or folder got another path: see {@link Events.Listener#moved}. That
     * can be the file itself, something in the folder, or something in an archive that lies there. Otherwise it is the same
     * text as before.
     */
    public static String moved(String saved, String source, String from, String toSource, String to) {
        if (!saved.contains(from)) return saved;
        try {
            int i = saved.indexOf(':');
            int n = Integer.parseInt(saved.substring(0, i));
            String id = saved.substring(i + 1, i + 1 + n), path = saved.substring(i + 1 + n);
            if (id.equals(source)) return FilePath.isIn(from, path) ? save(toSource, to + path.substring(from.length())) : saved;
            int start = Sources.prefix(id).length() + 1;
            String file = id.substring(start), now = moved(file, source, from, toSource, to);
            return now.equals(file) ? saved : save(id.substring(0, start) + now, path);
        } catch (IndexOutOfBoundsException | NumberFormatException e) {
            // Its source isn't inside a file.
            return saved;
        }
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof Spot && ((Spot) o).path.equals(path) && ((Spot) o).source.id().equals(source.id());
    }

    @Override
    public int hashCode() {
        return source.id().hashCode() * 31 + path.hashCode();
    }

    @Override
    public String toString() {
        return source.id() + ":" + path;
    }

    /** The same spot with its source held, see {@link Sources#hold}. Its {@link #release} gives it back. */
    public Spot hold() throws IOException {
        FileSource held = Sources.hold(source);
        return held == source ? this : new Spot(held, path);
    }

    public void release() {
        Sources.release(source);
    }
}
