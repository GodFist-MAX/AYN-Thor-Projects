package dev.thorfiles.scan;

/**
 * One folder in a {@link SizeTree}: how much is in it and in everything below. Rows look at it without a lock, also in
 * the middle of a count. That is why those fields are volatile, and why the list of its folders is never changed, only
 * replaced. Everything else here belongs to the lock of the tree.
 */
final class SizeNode {
    static final SizeNode[] NONE = {};

    volatile String name;
    SizeNode parent;
    /** In the order of their names. */
    volatile SizeNode[] kids = NONE;
    volatile long bytes;
    volatile int files;
    /** So many folders in here were never read, itself included. */
    volatile int unread = 1;
    /** So many of them no thread reads at the moment. */
    int waiting = 1;
    /** What lies right in it. If it is {@link #whole}, with everything below. */
    long ownBytes;
    int ownFiles;
    /** Somebody looks at this folder. */
    SizeTree.Root root;
    /** The folder in it where {@link SizeTree} goes on. */
    int at;
    /** When it was read, and how long that took, in milliseconds. */
    long time;
    int took;
    /** It was read, or it turned out that it can't be, and then it is closed. */
    boolean read, closed;
    boolean busy;
    /** Only its sum is known, and not the folders in it. */
    boolean whole;
    /** News about it waits already. */
    volatile boolean heard;

    SizeNode(SizeNode parent, String name) {
        this.parent = parent;
        this.name = name;
    }

    /** The folder with the name that stands at this place of a path, or null. */
    SizeNode kid(String path, int from, int to) {
        SizeNode[] all = kids;
        int low = 0, high = all.length - 1;
        while (low <= high) {
            int mid = (low + high) >>> 1, c = compare(all[mid].name, path, from, to);
            if (c == 0) return all[mid];
            if (c < 0) low = mid + 1;
            else high = mid - 1;
        }
        return null;
    }

    SizeNode kid(String name) {
        return kid(name, 0, name.length());
    }

    /** Like {@link String#compareTo}, but with a part of a path, so that a row which asks for its size makes no garbage. */
    private static int compare(String name, String path, int from, int to) {
        int n = Math.min(name.length(), to - from);
        for (int i = 0; i < n; i++) {
            int c = name.charAt(i) - path.charAt(from + i);
            if (c != 0) return c;
        }
        return name.length() - (to - from);
    }

    /** Nobody has read it or reads it now. Folders in it can be known already, if somebody went there directly. */
    boolean waits() {
        return !read && !busy;
    }

    int depth() {
        int d = 0;
        for (SizeNode n = parent; n != null; n = n.parent) d++;
        return d;
    }

    boolean isIn(SizeNode folder) {
        for (SizeNode n = this; n != null; n = n.parent) if (n == folder) return true;
        return false;
    }

    String path() {
        if (parent == null) return "/";
        StringBuilder s = new StringBuilder();
        for (SizeNode n = this; n.parent != null; n = n.parent) s.insert(0, n.name).insert(0, '/');
        return s.toString();
    }

    @Override
    public String toString() {
        return path() + " " + bytes + " in " + files + (unread > 0 ? ", " + unread + " unread" : "");
    }
}
