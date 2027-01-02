package dev.thorfiles.archive;

import dev.thorfiles.fs.FileItem;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The folders and files of an archive. It grows while the archive is being read, and others look at it meanwhile, so
 * every call holds its lock.
 */
final class Tree {
    /** More levels than any real archive has. Android can't reach a path of more than 4,096 bytes anyway. */
    static final int DEEPEST = 200, LONGEST = 4000;
    private static final int FEW = 12;

    /** A file, a link or a folder. The readers add to it what they need to find its bytes. */
    static class Node {
        String name;
        Node up;
        long size = -1, modified = -1;
        boolean link;
        /** What is in a folder. Null for anything else. */
        private Kids kids;
        private int place;

        final boolean folder() {
            return kids != null;
        }

        /**
         * Stands for what the archive itself calls this file, in an archive where a later file can be a newer version of an earlier one.
         * 0 in all others: there, a name that comes again is that of another file.
         */
        long id() {
            return 0;
        }
    }

    private static final class Kids {
        /** In the order in which they came. One that was replaced or renamed leaves a gap. */
        final List<Node> all = new ArrayList<>(4);
        Map<String, Node> names;
        /** The next number for a name that is taken. */
        Map<String, Integer> numbers;
    }

    final Node root = new Node();
    private final long most;
    /** Files that couldn't get their own name here, because something else has it. By their ids. */
    private final Map<Long, Node> moved = new HashMap<>();
    private long count, replaced;
    /** Goes up with every change. */
    private long changes;

    Tree() {
        this(Runtime.getRuntime().maxMemory() / 600);
    }

    /** With at most so many files and folders. */
    Tree(long most) {
        this.most = most;
        root.name = "";
        root.kids = new Kids();
    }

    synchronized long changes() {
        return changes;
    }

    synchronized boolean full() {
        return count >= most;
    }

    /** Files and folders, without the top one. */
    synchronized long count() {
        return count;
    }

    /** How many files made room for a newer version of themselves. */
    synchronized long replaced() {
        return replaced;
    }

    /** The folder with this path below the top one. What is missing of it is made. */
    synchronized Node folder(List<String> path, int depth) {
        Node at = root;
        for (int i = 0; i < depth; i++) {
            Node next = find(at, path.get(i));
            if (next == null || next.kids == null) {
                Node made = new Node();
                made.kids = new Kids();
                // A folder keeps its name, because the names of what is in it build on that. A file can have another one.
                if (next != null) rename(next);
                put(at, path.get(i), made);
                next = made;
            }
            at = next;
        }
        return at;
    }

    /** Adds a file or a link. It takes the place of an older version of itself. If something else has its name, it gets a number. */
    synchronized void add(Node folder, String name, Node file) {
        Node there = find(folder, name), old = file.id() == 0 ? null : moved.get(file.id());
        // Somebody can make two names that have the same id. Then only one of them is known by it.
        if (old != null && old.up != folder) old = null;
        if (old == null && there != null && file.id() != 0 && there.id() == file.id()) old = there;
        if (old != null) {
            remove(old);
            replaced++;
        }
        put(folder, old != null ? old.name : there != null ? free(folder, name) : name, file);
        if (!file.name.equals(name)) moved(file);
    }

    private void moved(Node file) {
        if (file.id() != 0) moved.put(file.id(), file);
    }

    private void put(Node folder, String name, Node n) {
        Kids k = folder.kids;
        n.name = name;
        n.up = folder;
        n.place = k.all.size();
        k.all.add(n);
        if (k.names != null) {
            k.names.put(name, n);
        } else if (k.all.size() > FEW) {
            k.names = new HashMap<>();
            for (Node x : k.all) if (x != null) k.names.put(x.name, x);
        }
        count++;
        changes++;
        notifyAll();
    }

    /** Whoever has been given this file gets it again, because more is known about it now. */
    synchronized void changed(Node n) {
        List<Node> all = n.up.kids.all;
        all.set(n.place, null);
        n.place = all.size();
        all.add(n);
        changes++;
        notifyAll();
    }

    private void remove(Node n) {
        Kids k = n.up.kids;
        k.all.set(n.place, null);
        if (k.names != null) k.names.remove(n.name);
        count--;
    }

    private void rename(Node file) {
        Node folder = file.up;
        String name = free(folder, file.name);
        remove(file);
        put(folder, name, file);
        moved(file);
    }

    private String free(Node folder, String name) {
        Kids k = folder.kids;
        if (k.numbers == null) k.numbers = new HashMap<>();
        int n = k.numbers.getOrDefault(name, 2);
        String s;
        do s = Names.numbered(name, n++); while (find(folder, s) != null);
        k.numbers.put(name, n);
        return s;
    }

    private static Node find(Node folder, String name) {
        Kids k = folder.kids;
        if (k.names != null) return k.names.get(name);
        for (Node n : k.all) if (n != null && n.name.equals(name)) return n;
        return null;
    }

    /** What is at this path, or null. */
    synchronized Node find(String path) {
        Node at = root;
        for (int i = 1, end; i < path.length(); i = end + 1) {
            end = path.indexOf('/', i);
            if (end < 0) end = path.length();
            if (at.kids == null) return null;
            at = find(at, path.substring(i, end));
            if (at == null) return null;
        }
        return at;
    }

    /** The file with this id, or null. The path is the one that it has if nothing else took its name. */
    synchronized Node find(String path, long id) {
        Node n = moved.get(id);
        if (n == null) n = find(path);
        return n != null && n.id() == id ? n : null;
    }

    static String path(Node n) {
        List<String> names = new ArrayList<>();
        for (Node at = n; at.up != null; at = at.up) names.add(at.name);
        StringBuilder b = new StringBuilder();
        for (int i = names.size() - 1; i >= 0; i--) b.append('/').append(names.get(i));
        return b.length() == 0 ? "/" : b.toString();
    }

    static FileItem item(Node n, String path) {
        return new FileItem(path, n.kids != null, n.link, n.size, n.modified);
    }

    /** Adds the folder's items from this place on, and returns the place to go on from. At most a few hundred at once. */
    synchronized int items(Node folder, String path, int from, List<FileItem> to) {
        String base = path.equals("/") ? "/" : path + "/";
        List<Node> all = folder.kids.all;
        int i = from;
        for (; i < all.size() && to.size() < 500; i++) {
            Node n = all.get(i);
            if (n != null) to.add(item(n, base + n.name));
        }
        return i;
    }

    /** All files, with links but without folders. */
    List<Node> files() {
        return files(root);
    }

    /** The same for what is in this folder, or the file itself. */
    synchronized List<Node> files(Node from) {
        List<Node> all = new ArrayList<>();
        if (from.kids == null) {
            all.add(from);
            return all;
        }
        ArrayDeque<Node> folders = new ArrayDeque<>();
        folders.add(from);
        while (!folders.isEmpty()) {
            for (Node n : folders.poll().kids.all) {
                if (n == null) continue;
                if (n.kids != null) folders.add(n);
                else all.add(n);
            }
        }
        return all;
    }

    /** What is in the folder itself. */
    synchronized List<Node> in(Node folder) {
        List<Node> all = new ArrayList<>();
        for (Node n : folder.kids.all) if (n != null) all.add(n);
        return all;
    }
}
