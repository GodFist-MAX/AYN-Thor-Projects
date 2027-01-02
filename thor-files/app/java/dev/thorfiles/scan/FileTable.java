package dev.thorfiles.scan;

import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.FileSink;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.Kind;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.ops.OneThing;
import dev.thorfiles.ops.Trash;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntConsumer;

/**
 * Many files and folders as columns of plain arrays, because a million objects would be too much for an app. One takes
 * about fifty bytes with its name. It is known by the number of its row, which stays the same for good.
 *
 * <p>Writing needs the lock of the table. Reading needs none: a row is complete before {@link #rows} counts it, and its
 * name never changes. Other values can, and then {@link #changes} goes up. Whoever has used old rows looks at them again.
 */
public final class FileTable {
    public static final int NONE = -1;

    public static final int FOLDER = 1, LINK = 2;
    /** Its name starts with a dot, or the one of a folder that it lies in. The places where the walk began don't count. */
    public static final int HIDDEN = 4;
    /** It isn't there any more. */
    public static final int GONE = 8;
    /** What is in the folder is known. */
    static final int READ = 16;
    /** The folder can't be read. */
    public static final int CLOSED = 32;
    /** A file that was never finished. */
    static final int PART = 64;
    /** It lies in the app's trash. */
    static final int TRASH = 128;
    /** It lies in a folder of games. */
    static final int GAMES = 256;
    /** The folder is one thing, such as the one of a vault. Nothing that is in it is kept here, so that nobody can take a part of it away. */
    public static final int WHOLE = 512;
    /** What is in the folder was read while its time was still going on. So the same time doesn't say that it still holds. */
    private static final int EARLY = 1024;
    private static final int COMES_DOWN = HIDDEN | TRASH | GAMES;

    private static final int BITS = 13, ROWS = 1 << BITS, MASK = ROWS - 1, PAGE = 1 << 16;
    /** How the letters of a name are kept: in two bytes each, with the folded form behind them, and that in two bytes. */
    private static final int WIDE = 1, FOLDED = 2, FOLDED_WIDE = 4;
    private static final Kind[] KINDS = Kind.values();
    /**
     * Blocks that can still be taken. All open tables share a quarter of the memory that an app gets. That is enough for
     * millions of files, and leaves as much again for those who work with the rows, and for the rest of the app.
     */
    private static final AtomicInteger FREE = new AtomicInteger((int) (Math.min(1L << 30, Runtime.getRuntime().maxMemory() / 4) / 60 >> BITS));

    private static final class Block {
        final int[] parent = new int[ROWS], next = new int[ROWS], name = new int[ROWS];
        /** Of a folder, it is the first row in it. */
        final long[] size = new long[ROWS];
        final long[] time = new long[ROWS];
        final byte[] kind = new byte[ROWS];
        final short[] flags = new short[ROWS];
    }

    private final int most;
    private final AtomicInteger free;
    private volatile Block[] blocks = {};
    private volatile byte[][] pages = {};
    private volatile int count, changes, gone, longest;
    private volatile boolean full;
    private boolean over;
    /** Rows that are written, and how much of the last page is. */
    private int end, pageEnd;
    private final Map<Integer, FileSource> tops = new ConcurrentHashMap<>();
    /** By the id of the source. */
    private final Map<String, Ticks> ticks = new HashMap<>();
    private final Map<String, Kind> kinds = new HashMap<>();

    FileTable() {
        this(Integer.MAX_VALUE, FREE);
    }

    FileTable(int most) {
        this(most, new AtomicInteger(most));
    }

    /** So many rows, and only for as long as there are free blocks. */
    FileTable(int most, AtomicInteger free) {
        this.most = most;
        this.free = free;
    }

    // Reading.

    /** So many rows are there, with those that are gone. */
    int rows() {
        return count;
    }

    int gone() {
        return gone;
    }

    /** It goes up when a row that was there already has changed. New rows don't count. */
    int changes() {
        return changes;
    }

    /** Whether there were more files than it takes. */
    boolean isFull() {
        return full;
    }

    /** No name in the rows that {@link #rows} has counted before is longer than this, folded or not. */
    int longest() {
        return longest;
    }

    /**
     * A number that another thread has just written can belong to a row that this one doesn't see yet. Once the rows
     * count it, or once the other one is ready, it is there.
     */
    private int seen(int row) {
        if (row < count) return row;
        synchronized (this) {
            return row;
        }
    }

    public int parent(int row) {
        return seen(blocks[row >> BITS].parent[row & MASK]);
    }

    /** The first row in a folder, or NONE. The order says nothing, and rows that are gone can be among them. */
    int first(int folder) {
        return seen((int) blocks[folder >> BITS].size[folder & MASK]);
    }

    int next(int row) {
        return seen(blocks[row >> BITS].next[row & MASK]);
    }

    int flags(int row) {
        return blocks[row >> BITS].flags[row & MASK];
    }

    public boolean is(int row, int flag) {
        return (flags(row) & flag) != 0;
    }

    public Kind kind(int row) {
        return KINDS[blocks[row >> BITS].kind[row & MASK]];
    }

    public Group group(int row) {
        return Group.of(kind(row), is(row, GAMES));
    }

    /** -1 if it isn't known, and for folders. */
    public long size(int row) {
        return is(row, FOLDER) ? -1 : blocks[row >> BITS].size[row & MASK];
    }

    public long time(int row) {
        return blocks[row >> BITS].time[row & MASK];
    }

    /** For a place where the walk began, this is its whole path. */
    public String name(int row) {
        int at = blocks[row >> BITS].name[row & MASK];
        byte[] p = pages[at >>> 16];
        at &= 0xffff;
        char[] s = new char[length(p, at + 1)];
        copy(p, at + 4, s.length, (p[at] & WIDE) != 0, s);
        return new String(s);
    }

    /** How long the name is. */
    int length(int row) {
        int at = blocks[row >> BITS].name[row & MASK];
        return length(pages[at >>> 16], (at & 0xffff) + 1);
    }

    /** Writes the name into the array, and returns how long it is. Makes no garbage. */
    int letters(int row, char[] into) {
        int at = blocks[row >> BITS].name[row & MASK];
        byte[] p = pages[at >>> 16];
        at &= 0xffff;
        int n = length(p, at + 1);
        copy(p, at + 4, n, (p[at] & WIDE) != 0, into);
        return n;
    }

    /** The same with the name that {@link Fold} makes of it. */
    int folded(int row, char[] into) {
        int at = blocks[row >> BITS].name[row & MASK];
        byte[] p = pages[at >>> 16];
        at &= 0xffff;
        int form = p[at], n = length(p, at + 1);
        at += 4;
        if ((form & FOLDED) != 0) {
            at += (form & WIDE) != 0 ? 2 * n : n;
            n = length(p, at);
            copy(p, at + 3, n, (form & FOLDED_WIDE) != 0, into);
        } else if ((form & WIDE) != 0) {
            copy(p, at, n, true, into);
        } else {
            for (int i = 0; i < n; i++) into[i] = Fold.LATIN[p[at + i] & 255];
        }
        return n;
    }

    private static int length(byte[] p, int at) {
        return (p[at] & 255) << 16 | (p[at + 1] & 255) << 8 | p[at + 2] & 255;
    }

    private static void copy(byte[] p, int at, int n, boolean wide, char[] into) {
        if (wide) for (int i = 0; i < n; i++, at += 2) into[i] = (char) (p[at] << 8 | p[at + 1] & 255);
        else for (int i = 0; i < n; i++) into[i] = (char) (p[at + i] & 255);
    }

    /** The row of the place where the walk began. */
    public int top(int row) {
        for (int p; (p = parent(row)) != NONE; ) row = p;
        return row;
    }

    public FileSource source(int row) {
        return tops.get(top(row));
    }

    public String path(int row) {
        int p = parent(row);
        if (p == NONE) return name(row);
        List<String> names = new ArrayList<>();
        for (names.add(name(row)); p != NONE; p = parent(p)) names.add(name(p));
        StringBuilder s = new StringBuilder(names.get(names.size() - 1));
        for (int i = names.size() - 2; i >= 0; i--) {
            if (s.charAt(s.length() - 1) != '/') s.append('/');
            s.append(names.get(i));
        }
        return s.toString();
    }

    public Spot spot(int row) {
        return new Spot(source(row), path(row));
    }

    public FileItem item(int row) {
        return new FileItem(path(row), is(row, FOLDER), is(row, LINK), size(row), time(row));
    }

    /** Whether the row is the folder or lies in it. */
    public boolean isIn(int row, int folder) {
        for (; row != NONE; row = parent(row)) if (row == folder) return true;
        return false;
    }

    /** What is in the folder, without what is gone. */
    void each(int folder, IntConsumer out) {
        for (int r = first(folder); r != NONE; r = next(r)) if (!is(r, GONE)) out.accept(r);
    }

    /** The folder and everything in it, folders before what is in them. */
    void all(int folder, IntConsumer out) {
        ArrayDeque<Integer> left = new ArrayDeque<>();
        left.push(folder);
        while (!left.isEmpty()) {
            int r = left.pop();
            out.accept(r);
            if (is(r, FOLDER)) each(r, left::push);
        }
    }

    /** The row of a path in one of the places, or NONE. In big folders this takes a while, so it isn't for the main thread. */
    int find(String source, String path) {
        for (Map.Entry<Integer, FileSource> t : tops.entrySet()) {
            int row = t.getValue().id().equals(source) ? find(t.getKey(), path) : NONE;
            if (row != NONE) return row;
        }
        return NONE;
    }

    /** The row of a path in the place with this row, or NONE. */
    int find(int top, String path) {
        return find(top, path, false);
    }

    /** The same, or the deepest folder around it that is there. */
    int near(int top, String path) {
        return find(top, path, true);
    }

    private int find(int top, String path, boolean near) {
        String from = name(top);
        if (is(top, GONE) || !FilePath.isIn(from, path)) return NONE;
        int at = top;
        for (String n : path.substring(from.length()).split("/")) {
            if (n.isEmpty()) continue;
            int in = child(at, n);
            if (in == NONE) return near ? at : NONE;
            at = in;
        }
        return at;
    }

    int child(int folder, String name) {
        if (!is(folder, FOLDER)) return NONE;
        for (int r = first(folder); r != NONE; r = next(r)) if (!is(r, GONE) && isNamed(r, name)) return r;
        return NONE;
    }

    /** Whether both have exactly the same name. Makes no garbage. */
    boolean isSame(int a, int b) {
        int at = blocks[a >> BITS].name[a & MASK], bt = blocks[b >> BITS].name[b & MASK];
        byte[] p = pages[at >>> 16], q = pages[bt >>> 16];
        at &= 0xffff;
        bt &= 0xffff;
        int n = length(p, at + 1);
        if (p[at] != q[bt] || n != length(q, bt + 1)) return false;
        if ((p[at] & WIDE) != 0) n *= 2;
        for (int i = 4; i < n + 4; i++) if (p[at + i] != q[bt + i]) return false;
        return true;
    }

    boolean isNamed(int row, String name) {
        int at = blocks[row >> BITS].name[row & MASK];
        byte[] p = pages[at >>> 16];
        at &= 0xffff;
        int n = length(p, at + 1);
        if (n != name.length()) return false;
        boolean wide = (p[at] & WIDE) != 0;
        at += 4;
        for (int i = 0; i < n; i++) {
            char c = wide ? (char) (p[at + 2 * i] << 8 | p[at + 2 * i + 1] & 255) : (char) (p[at + i] & 255);
            if (c != name.charAt(i)) return false;
        }
        return true;
    }

    // Writing, with the lock.

    private boolean isRoom() {
        return end < most && (end < blocks.length << BITS || !over && free.get() > 0);
    }

    /** Nobody adds anything any more. What it took is there for other tables again, although it can still be read. */
    synchronized void end() {
        if (!over) free.addAndGet(blocks.length);
        over = true;
    }

    /** A place where a walk begins. */
    synchronized int top(Spot s) {
        end = count;
        int row = append(NONE, s.path, Kind.FOLDER, FOLDER, NONE, -1);
        tops.put(row, s.source);
        ticks.putIfAbsent(s.source.id(), new Ticks());
        count = end;
        return row;
    }

    /** Somebody is about to read this folder. */
    synchronized void begin(int folder) {
        flag(folder, ticks(folder).isGoingOn(time(folder)) ? EARLY : 0, EARLY);
    }

    private Ticks ticks(int row) {
        return ticks.get(source(row).id());
    }

    /**
     * What is in this folder now. Rows that are still right stay. Gives back the folders in it that have to be read.
     * Each name has to be in the list only once.
     */
    synchronized List<Integer> fill(int folder, Collection<FileItem> items) {
        if (is(folder, GONE)) return Collections.emptyList();
        Ticks seen = ticks(folder);
        for (FileItem i : items) {
            if (i.folder) seen.saw(i.modified);
            if (!OneThing.marks(i)) continue;
            whole(folder);
            return Collections.emptyList();
        }
        if (is(folder, WHOLE)) changes++;
        flag(folder, READ, CLOSED | WHOLE);
        List<Integer> unread = new ArrayList<>();
        if (first(folder) != NONE) items = merge(folder, items, unread);
        // There are only rows behind those that count if the memory ended in the middle of another folder.
        end = count;
        int down = flags(folder) & COMES_DOWN, first = end;
        for (FileItem i : items) {
            if (!isRoom()) {
                full = true;
                break;
            }
            int flags = down;
            if (i.hidden()) flags |= HIDDEN;
            if (i.link) flags |= LINK;
            if (i.folder) {
                flags |= FOLDER;
                if (Group.isGames(i.name)) flags |= GAMES;
                if (i.name.equals("trash") && Trash.holds(i.path + "/")) flags |= TRASH;
                unread.add(end);
            } else if (FileSink.isPart(i.name)) {
                flags |= PART;
            }
            append(folder, i.name, kind(i), flags, i.folder ? NONE : i.size, i.modified);
        }
        if (end == first) return unread;
        for (int r = first; r < end; r++) blocks[r >> BITS].next[r & MASK] = r + 1 < end ? r + 1 : first(folder);
        count = end;
        // Only now, so that nobody comes to a row that doesn't count yet.
        blocks[folder >> BITS].size[folder & MASK] = first;
        return unread;
    }

    /** Keeps the rows that are still right, and returns the items that have none. */
    private Collection<FileItem> merge(int folder, Collection<FileItem> items, List<Integer> unread) {
        Map<String, FileItem> now = new LinkedHashMap<>();
        for (FileItem i : items) now.put(i.name, i);
        int last = NONE;
        for (int r = first(folder), next; r != NONE; r = next) {
            next = next(r);
            FileItem i = is(r, GONE) ? null : now.get(name(r));
            if (i == null || i.folder != is(r, FOLDER) || i.link != is(r, LINK)) {
                if (last == NONE) blocks[folder >> BITS].size[folder & MASK] = next;
                else blocks[last >> BITS].next[last & MASK] = next;
                drop(r);
                continue;
            }
            last = r;
            now.remove(i.name);
            Block b = blocks[r >> BITS];
            int at = r & MASK;
            // With another time, something in it is different, or it is another folder that has the same name now.
            if (i.folder && (!is(r, READ | CLOSED) || is(r, EARLY) || b.time[at] != i.modified)) {
                unread.add(r);
                // One more look is enough for all that comes until then.
                flag(r, 0, EARLY);
            }
            if (b.time[at] == i.modified && (i.folder || b.size[at] == i.size)) continue;
            if (!i.folder) b.size[at] = i.size;
            b.time[at] = i.modified;
            changes++;
        }
        return now.values();
    }

    /** It is one thing, or belongs to one. */
    synchronized void whole(int folder) {
        if (is(folder, GONE)) return;
        each(folder, this::drop);
        if (!is(folder, WHOLE)) changes++;
        flag(folder, READ | WHOLE, CLOSED);
    }

    /** It is gone with everything in it. */
    synchronized void drop(int row) {
        if (is(row, GONE)) return;
        all(row, r -> {
            flag(r, GONE, 0);
            gone++;
        });
        changes++;
    }

    synchronized void close(int folder) {
        flag(folder, CLOSED, 0);
        changes++;
    }

    /** The folder has to be read again, and whoever reads the one around it says so. */
    synchronized void unread(int folder) {
        flag(folder, 0, READ);
    }

    private void flag(int row, int on, int off) {
        Block b = blocks[row >> BITS];
        b.flags[row & MASK] = (short) (b.flags[row & MASK] & ~off | on);
    }

    /**
     * A folder with everything in it has another name or lies in another folder now. Its own row is a new one, and what is
     * in it stays. Returns that row, or NONE if it can't be.
     */
    synchronized int move(int from, int folder, String name) {
        if (is(from, GONE) || is(folder, GONE) || !is(from, FOLDER) || isIn(folder, from) || parent(from) == NONE || !isRoom()) return NONE;
        end = count;
        int there = child(folder, name);
        if (there == from) return from;
        if (there != NONE) drop(there);
        int own = (Group.isGames(name) ? GAMES : 0) | (name.startsWith(".") ? HIDDEN : 0);
        int row = append(folder, name, Kind.FOLDER, flags(from) & ~COMES_DOWN | flags(folder) & COMES_DOWN | own, first(from), time(from));
        blocks[row >> BITS].next[row & MASK] = first(folder);
        count = end;
        blocks[folder >> BITS].size[folder & MASK] = row;
        for (int r = first(row); r != NONE; r = next(r)) blocks[r >> BITS].parent[r & MASK] = row;
        blocks[from >> BITS].size[from & MASK] = NONE;
        // What comes down from a folder can be different for everything in it. What they have of their own stays.
        all(row, r -> {
            if (r == row) return;
            String n = name(r);
            int down = flags(parent(r)) & COMES_DOWN;
            if (n.startsWith(".")) down |= HIDDEN;
            if (is(r, FOLDER) && Group.isGames(n)) down |= GAMES;
            flag(r, down, COMES_DOWN & ~down);
        });
        drop(from);
        return row;
    }

    private Kind kind(FileItem i) {
        if (i.folder) return Kind.FOLDER;
        int dot = i.name.lastIndexOf('.');
        String ending = dot <= 0 ? "" : i.name.substring(dot);
        // For an ending that it doesn't know, Kind tries a regular expression. That is slow for a million files.
        Kind k = kinds.get(ending);
        if (k == null) {
            k = Kind.of(i.name);
            if (kinds.size() < 2000) kinds.put(ending, k);
        }
        return k == Kind.CODE ? Kind.of(i) : k;
    }

    /** Writes a row that nobody sees before {@link #count} counts it. */
    private int append(int parent, String name, Kind kind, int flags, long size, long time) {
        int row = end++, at = row & MASK;
        Block[] all = blocks;
        if (row >> BITS == all.length) {
            all = Arrays.copyOf(all, all.length + 1);
            all[all.length - 1] = new Block();
            blocks = all;
            if (!over) free.decrementAndGet();
        }
        Block b = all[row >> BITS];
        b.parent[at] = parent;
        b.next[at] = NONE;
        b.name[at] = keep(name);
        b.size[at] = size;
        b.time[at] = time;
        b.kind[at] = (byte) kind.ordinal();
        b.flags[at] = (short) flags;
        return row;
    }

    private int keep(String name) {
        int n = name.length();
        boolean wide = isWide(name);
        String folded = Fold.isPlain(name) ? null : Fold.of(name);
        if (wide && name.equals(folded)) folded = null;
        boolean foldedWide = folded != null && isWide(folded);
        int need = 4 + (wide ? 2 * n : n);
        if (folded != null) need += 3 + (foldedWide ? 2 : 1) * folded.length();
        byte[][] all = pages;
        if (all.length == 0 || pageEnd + need > all[all.length - 1].length) {
            all = Arrays.copyOf(all, all.length + 1);
            all[all.length - 1] = new byte[Math.max(PAGE, need)];
            pages = all;
            pageEnd = 0;
        }
        byte[] p = all[all.length - 1];
        int at = pageEnd;
        pageEnd += need;
        p[at] = (byte) ((wide ? WIDE : 0) | (folded != null ? FOLDED : 0) | (foldedWide ? FOLDED_WIDE : 0));
        int to = write(p, at + 1, name, wide);
        if (folded != null) write(p, to, folded, foldedWide);
        longest = Math.max(longest, Math.max(n, folded == null ? 0 : folded.length()));
        return all.length - 1 << 16 | at;
    }

    private static boolean isWide(String s) {
        for (int i = 0; i < s.length(); i++) if (s.charAt(i) > 255) return true;
        return false;
    }

    private static int write(byte[] p, int at, String s, boolean wide) {
        int n = s.length();
        p[at++] = (byte) (n >> 16);
        p[at++] = (byte) (n >> 8);
        p[at++] = (byte) n;
        for (int i = 0; i < n; i++) {
            if (wide) p[at++] = (byte) (s.charAt(i) >> 8);
            p[at++] = (byte) s.charAt(i);
        }
        return at;
    }
}
