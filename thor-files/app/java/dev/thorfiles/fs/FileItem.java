package dev.thorfiles.fs;

/**
 * A file or a folder in a {@link FileSource}. Size and modified (milliseconds since 1970) are -1 if not known.
 * For a link, folder is always false, so nothing that walks through folders runs in circles; {@link FileSource#follow}
 * says where it leads.
 */
public final class FileItem {
    public final String path, name;
    public final boolean folder, link;
    public final long size, modified;

    public FileItem(String path, boolean folder, boolean link, long size, long modified) {
        this.path = path;
        this.name = FilePath.name(path);
        this.folder = folder && !link;
        this.link = link;
        this.size = folder ? -1 : size;
        this.modified = modified;
    }

    public static FileItem file(String path, long size, long modified) {
        return new FileItem(path, false, false, size, modified);
    }

    public static FileItem folder(String path, long modified) {
        return new FileItem(path, true, false, -1, modified);
    }

    /** Names that start with a dot are hidden. */
    public boolean hidden() {
        return name.startsWith(".");
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof FileItem && ((FileItem) o).path.equals(path) && ((FileItem) o).folder == folder
                && ((FileItem) o).link == link && ((FileItem) o).size == size && ((FileItem) o).modified == modified;
    }

    @Override
    public int hashCode() {
        return path.hashCode() * 31 + Long.hashCode(size) * 7 + Long.hashCode(modified);
    }

    @Override
    public String toString() {
        return path + (folder ? "/" : link ? "@" : " " + size);
    }
}
