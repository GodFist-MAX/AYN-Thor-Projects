package dev.thorfiles.fs;

/** The room on a volume, in bytes. */
public final class Space {
    public final long total, free;
    /** The biggest file that fits into its file system, such as 4 GB minus one byte on FAT32. -1 if not known. */
    public final long biggestFile;

    public Space(long total, long free) {
        this(total, free, -1);
    }

    public Space(long total, long free, long biggestFile) {
        this.total = total;
        this.free = free;
        this.biggestFile = biggestFile;
    }

    public long used() {
        return Math.max(0, total - free);
    }
}
