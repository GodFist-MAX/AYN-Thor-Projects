package dev.thorfiles.cloud;

import dev.thorfiles.fs.Can;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.FileSink;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.SourceException.Kind;
import dev.thorfiles.fs.Space;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.fs.StopSwitch;

import java.io.Closeable;
import java.io.File;
import java.io.IOException;
import java.nio.channels.SeekableByteChannel;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * The tree of one account. It finds what is at a path name by name, and gives each item a path that leads to nothing
 * else. Google Drive can have several items with the same name in one folder; they get the end of their ID, such as
 * "report [x7Kd2a].pdf".
 */
final class Branch implements FileSource {
    /** So long the app takes a folder's ID for right without asking. */
    private static final long FRESH = TimeUnit.MINUTES.toNanos(10);
    /** If something isn't found, only folders that were seen in this time aren't asked for again. */
    private static final long JUST_NOW = TimeUnit.MINUTES.toNanos(1);
    private static final long RIGHT_AFTER = TimeUnit.SECONDS.toNanos(10);
    private static final int KEPT = 10_000, MARK = 6, DEEPEST = 200;
    /** So many milliseconds a change that is on its way may go on after a stop. Tests make it shorter. */
    static long late = 10_000;

    private static final class Seen {
        final Node node;
        final long at = System.nanoTime();
        /** When a whole list of this folder had no other folder in it, or null. */
        Long flat;

        Seen(Node node, Seen before) {
            this.node = node;
            flat = before != null && before.node.id.equals(node.id) ? before.flat : null;
        }

        boolean older(long nanos) {
            return System.nanoTime() - at > nanos;
        }
    }

    final Remote remote;
    private final String id;
    private final File spool;
    /** What was last seen at which path. The ID also says which one a plain name means when a second one turns up. */
    private final Map<String, Seen> seen = new LinkedHashMap<String, Seen>(64, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Seen> eldest) {
            return size() > KEPT;
        }
    };
    private Space space;
    private long spaceAt;

    /** Spool: where a file waits whose size the service wants to know first. */
    Branch(Remote remote, String id, File spool) {
        this.remote = remote;
        this.id = id;
        this.spool = spool;
    }

    @Override
    public String id() {
        return id;
    }

    @Override
    public String name() {
        return remote.api.service.name;
    }

    @Override
    public Set<Can> can() {
        Set<Can> all = EnumSet.of(Can.WRITE, Can.MOVE, Can.COPY_INSIDE, Can.SPACE, Can.TRASH, Can.FAR);
        if (remote.canSetTime()) all.add(Can.SET_TIME);
        return all;
    }

    // What was seen

    private String key(String path) {
        return remote.anyCase() ? path.toLowerCase(Locale.ROOT) : path;
    }

    private Seen seen(String path) {
        synchronized (seen) {
            return seen.get(key(path));
        }
    }

    private Node keep(String path, Node n) {
        synchronized (seen) {
            if (n.sure) seen.put(key(path), new Seen(n, seen.get(key(path))));
        }
        return n;
    }

    /** Forgets a path and all below it. */
    private void forget(String path) {
        String gone = key(path);
        synchronized (seen) {
            seen.keySet().removeIf(p -> FilePath.isIn(gone, p));
            space = null;
        }
    }

    /** Forgets the folders on the way to a path that weren't seen just now. Says whether there were any. */
    private boolean forgetOld(String path) {
        boolean some = false;
        for (String p : FilePath.chain(path)) {
            Seen s = seen(p);
            if (s == null || !s.older(JUST_NOW)) continue;
            synchronized (seen) {
                seen.remove(key(p));
            }
            some = true;
        }
        return some;
    }

    /** After a whole list: what was in the folder before and isn't in the list has gone. */
    private void forgetGone(String folder, long start) {
        String in = key(folder), from = in.equals("/") ? "/" : in + "/";
        synchronized (seen) {
            Set<String> gone = new HashSet<>();
            seen.forEach((p, s) -> {
                if (s.at - start < 0 && !p.equals("/") && FilePath.parent(p).equals(in)) gone.add(p);
            });
            if (gone.isEmpty()) return;
            seen.keySet().removeIf(p -> {
                if (!p.startsWith(from)) return false;
                int end = p.indexOf('/', from.length());
                return gone.contains(end < 0 ? p : p.substring(0, end));
            });
        }
    }

    // Finding

    /** Only what the app can open and may change, see {@link Node#sealed}. */
    private Node free(Node n) throws SourceException {
        if (n.sealed) throw new SourceException(Kind.DENIED, "Only " + name() + "'s own app can open this.");
        return n;
    }

    /** The folder at a path, for what is in it, or null. Sure: somebody has to have seen that it is there. */
    private Node folder(String path, boolean sure, Stop stop) throws IOException {
        if (path.equals("/")) return remote.root(stop);
        Seen s = seen(path);
        if (s != null && s.node.folder && !s.older(FRESH)) return free(s.node);
        if (path.length() > 8_000) return null;
        Node above = folder(FilePath.parent(path), false, stop);
        if (above == null) return null;
        String name = FilePath.name(path);
        if (!sure && !remote.twins() && !Names.strange(name, false)) {
            Node n = remote.way(above, name, stop);
            return n == null ? null : free(keep(path, n));
        }
        List<Node> all = new ArrayList<>(named(above, name, stop));
        all.removeIf(n -> !n.folder);
        if (all.isEmpty()) return null;
        return free(keep(path, only(path, all)));
    }

    /** What has a name in a folder, as it shows here. */
    private List<Node> named(Node folder, String shown, Stop stop) throws IOException {
        List<Node> all = new ArrayList<>();
        try {
            all.addAll(remote.named(folder, shown, stop));
            if (Names.strange(shown, remote.twins())) {
                for (Node n : remote.named(folder, Names.plain(shown, remote.twins()), stop)) if (Names.shown(n.name).equals(shown)) all.add(n);
                // Some of its signs may be real and others not.
                if (all.isEmpty()) remote.list(folder, n -> {
                    if (Names.shown(n.name).equals(shown)) all.add(n);
                }, stop);
            }
            String[] m = all.isEmpty() && remote.twins() ? Names.unmarked(shown) : null;
            if (m != null) for (Node n : named(folder, m[0], stop)) if (n.id.endsWith(m[1])) all.add(n);
        } catch (ApiException e) {
            if (e.kind != Kind.NOT_FOUND) throw e;
        }
        return all;
    }

    /** What is at a path now. Several only for a plain name that doesn't say which one it means. */
    private List<Node> look(String path, Stop stop) throws IOException {
        if (path.equals("/")) return Collections.singletonList(remote.root(stop));
        String above = FilePath.parent(path);
        for (boolean again = false; ; again = true) {
            Node folder = folder(above, false, stop);
            List<Node> all = folder == null ? Collections.emptyList() : named(folder, FilePath.name(path), stop);
            if (!all.isEmpty()) {
                Node one = clear(path, all);
                return one == null ? all : Collections.singletonList(keep(path, one));
            }
            // Maybe somebody has moved a folder on the way and made a new one.
            if (again || !forgetOld(above)) {
                forget(path);
                return all;
            }
        }
    }

    /** The one that a path means, or null if that isn't clear. */
    private Node clear(String path, List<Node> all) {
        if (all.size() == 1) return all.get(0);
        // A document of Google's own only has its ending here, so a file that really has this name comes first.
        Node real = null;
        int count = 0;
        for (Node n : all) {
            if (!n.extra.isEmpty()) continue;
            real = n;
            count++;
        }
        if (count == 1) return real;
        Seen s = seen(path);
        if (s != null) for (Node n : all) if (remote.same(n, s.node)) return n;
        return null;
    }

    private Node only(String path, List<Node> all) throws SourceException {
        Node n = clear(path, all);
        if (n != null) return n;
        throw new SourceException(Kind.UNSUPPORTED, "Several items are called “" + FilePath.name(path) + "”. Refresh the folder to see them one by one.");
    }

    private Node one(String path, Stop stop) throws IOException {
        List<Node> all = look(path, stop);
        if (all.isEmpty()) throw remote.no(Kind.NOT_FOUND, FilePath.name(path));
        return only(path, all);
    }

    /** The folder that something new goes into. */
    private Node into(String path, Stop stop) throws IOException {
        String above = FilePath.parent(path);
        if (above == null) throw remote.no(Kind.EXISTS, name());
        Node n = folder(above, true, stop);
        if (n == null && forgetOld(above)) n = folder(above, true, stop);
        if (n == null) throw noFolder(path);
        return n;
    }

    private static SourceException noFolder(String path) {
        return new SourceException(Kind.NOT_FOUND, "The folder for “" + FilePath.name(path) + "” isn't there any more.");
    }

    private static FileItem item(String path, Node n) {
        return new FileItem(path, n.folder, n.link(), n.size, n.modified);
    }

    @Override
    public FileItem stat(String path, Stop stop) throws IOException {
        stop.check();
        List<Node> all = look(path, stop);
        return all.isEmpty() ? null : item(path, all.get(0));
    }

    // Lists

    @Override
    public void list(String folder, Consumer<FileItem> out, Stop stop) throws IOException {
        stop.check();
        Seen before = seen(folder);
        Node n = folder(folder, false, stop);
        if (n == null && forgetOld(folder)) n = folder(folder, false, stop);
        if (n == null) throw remote.no(Kind.NOT_FOUND, FilePath.name(folder));
        long start = System.nanoTime();
        boolean some = list(n, folder, out, stop);
        if (!some && before != null && before.older(JUST_NOW)) {
            // A folder that somebody has put into the trash looks like an empty one.
            forget(folder);
            Node now = folder(folder, true, stop);
            if (now == null) throw remote.no(Kind.NOT_FOUND, FilePath.name(folder));
            if (!remote.same(now, n)) some = list(now, folder, out, stop);
            n = now;
        }
        if (!some && remote.hides(n, stop)) throw remote.hidden(n);
        forgetGone(folder, start);
    }

    private boolean list(Node n, String folder, Consumer<FileItem> out, Stop stop) throws IOException {
        Paths paths = new Paths(folder, out);
        remote.list(n, paths::take, stop);
        paths.end();
        Seen s = seen(folder);
        if (s != null) s.flat = paths.folders ? null : Long.valueOf(System.nanoTime());
        return paths.some;
    }

    /** Gives the items of one folder their paths while they arrive, in the order of their names. */
    private final class Paths {
        private final String folder;
        private final Consumer<FileItem> out;
        /** Items with the same name, until one with another name comes. */
        private final List<Node> held = new ArrayList<>();
        /** Google's own documents, which come last, because a real file with that name has to have it. */
        private final List<Node> documents = new ArrayList<>();
        /** The names that files have here, and the ID behind each path. */
        private final Set<String> names = new HashSet<>();
        private final Map<String, Node> given = new HashMap<>();
        boolean some, folders;

        Paths(String folder, Consumer<FileItem> out) {
            this.folder = folder;
            this.out = out;
        }

        void take(Node n) {
            some = true;
            folders |= n.folder;
            if (!remote.twins()) {
                give(FilePath.join(folder, Names.shown(n.name)), n);
            } else if (!n.extra.isEmpty()) {
                documents.add(n);
            } else {
                if (!held.isEmpty() && !Names.shown(held.get(0).name).equalsIgnoreCase(Names.shown(n.name))) flush(held);
                held.add(n);
            }
        }

        void end() {
            flush(held);
            documents.sort((a, b) -> a.name.compareTo(b.name));
            flush(documents);
        }

        private void flush(List<Node> all) {
            Map<String, Map<String, Node>> groups = new LinkedHashMap<>();
            for (Node n : all) groups.computeIfAbsent(Names.shown(n.name), k -> new LinkedHashMap<>()).put(n.id, n);
            all.clear();
            groups.forEach((name, group) -> {
                // The second test is for a list that isn't in order after all. Then the first one keeps the plain name.
                boolean alone = group.size() == 1 && !names.contains(name);
                names.add(name);
                for (Node n : group.values()) twin(alone ? FilePath.join(folder, name) : null, name, n);
            });
        }

        private void twin(String path, String name, Node n) {
            for (int length = MARK; path == null; length++) {
                String p = FilePath.join(folder, Names.marked(name, n.folder, n.id, length));
                Node there = given.get(p);
                if (there == null || there.id.equals(n.id) || length >= n.id.length()) path = p;
            }
            Node there = given.put(path, n);
            give(path, n);
            // A file can really be called like another one's marked name. Then that one gets a longer mark.
            String[] m = there == null || there.id.equals(n.id) ? null : Names.unmarked(FilePath.name(path));
            if (m == null) return;
            path = FilePath.join(folder, Names.marked(m[0], there.folder, there.id, m[1].length() + 1));
            given.put(path, there);
            give(path, there);
        }

        private void give(String path, Node n) {
            keep(path, n);
            out.accept(item(path, n));
        }
    }

    // Content

    private SourceException isFolder(String path) {
        return new SourceException(Kind.UNSUPPORTED, "“" + FilePath.name(path) + "” is a folder.");
    }

    @Override
    public SeekableByteChannel open(String path, Stop stop) throws IOException {
        stop.check();
        Seen s = seen(path);
        Node n = s == null || s.older(FRESH) ? null : s.node;
        if (n != null && !n.folder && !n.link() && !n.sealed && n.size > 0 && n.size <= CloudChannel.FIRST) {
            // Small files come at once. That also shows whether it is still the one from the list, so nobody has to ask.
            try {
                return new CloudChannel(remote, n, stop).loaded();
            } catch (SourceException e) {
                if (e.kind != Kind.NOT_FOUND && e.kind != Kind.DAMAGED) throw e;
            }
        }
        n = one(path, stop);
        if (n.link()) n = target(path, n, stop);
        if (n.folder) throw isFolder(path);
        return new CloudChannel(remote, free(n), stop);
    }

    private Node target(String path, Node link, Stop stop) throws IOException {
        Node n = remote.byId(link.target, stop);
        if (n == null || n.link()) throw new SourceException(Kind.NOT_FOUND, "What “" + FilePath.name(path) + "” leads to isn't there any more.");
        return n;
    }

    @Override
    public String follow(String link, Stop stop) throws IOException {
        Node n = one(link, stop);
        if (!n.link()) return null;
        n = remote.byId(n.target, stop);
        if (n == null) return null;
        // From the target up to the top folder, and then down again with the names that the items have here.
        List<Node> up = new ArrayList<>();
        Node root = remote.root(stop), above = null;
        for (; n != null && up.size() < DEEPEST; n = n.parent.isEmpty() ? null : remote.byId(n.parent, stop)) {
            if (remote.same(n, root)) {
                above = root;
                break;
            }
            up.add(0, n);
        }
        String path = "/";
        if (above == null) {
            above = remote.shared();
            if (above == null) return null;
            path = one("/" + above.name, stop) == above ? "/" + above.name : null;
            if (path == null) path = "/" + Names.marked(above.name, true, above.id, MARK);
        }
        for (Node next : up) {
            path = pathOf(path, above, next, stop);
            if (path == null) return null;
            above = next;
        }
        return path;
    }

    /** The path of an item in a folder, or null if it isn't there. */
    private String pathOf(String folder, Node above, Node n, Stop stop) throws IOException {
        String name = Names.shown(n.name), path = FilePath.join(folder, name);
        List<Node> all = named(above, name, stop);
        if (all.stream().noneMatch(o -> remote.same(o, n))) return null;
        Node clear = clear(path, all);
        if (clear == null || !remote.same(clear, n)) path = FilePath.join(folder, Names.marked(name, n.folder, n.id, MARK));
        keep(path, n);
        return path;
    }

    // Changes

    interface Change<T> {
        T run(Stop late) throws IOException;
    }

    /**
     * Changes something at the service. The stop comes some seconds later there, because a request that is cut off may
     * have been done or not, and then nobody knows what there is to take back.
     */
    static <T> T change(Stop stop, Change<T> change) throws IOException {
        stop.check();
        StopSwitch last = new StopSwitch();
        Runnable soon = () -> Sending.WATCHDOG.schedule(last::stop, late, TimeUnit.MILLISECONDS);
        stop.onStop(soon);
        try {
            return change.run(last);
        } finally {
            stop.forget(soon);
        }
    }

    private void checkName(String name) throws SourceException {
        String why = remote.badName(name);
        if (why != null) throw new SourceException(Kind.BAD_NAME, why);
    }

    @Override
    public FileSink write(String path, long size, boolean replace, Stop stop) throws IOException {
        return write("", path, size, replace, stop);
    }

    /** Top: the folder that this tree is in, if it is part of a bigger one. {@link FileSink#part} starts with it. */
    FileSink write(String top, String path, long size, boolean replace, Stop stop) throws IOException {
        stop.check();
        Node folder = into(path, stop);
        List<Node> all = look(path, stop);
        String name = FilePath.name(path);
        if (!all.isEmpty() && (!replace || all.get(0).folder)) throw remote.no(Kind.EXISTS, name);
        Node old = all.isEmpty() ? null : free(only(path, all)), link = old != null && old.link() ? old : null;
        if (old == null) checkName(name);
        if (size < 0 && remote.needsSize()) return new Spool(spool, now -> write(top, path, now, replace, stop));
        Upload up = remote.upload(folder, old == null ? name : old.name, link == null ? old : null, size);
        String part = up.part() == null ? null : top + FilePath.join(FilePath.parent(path), up.part());
        return new CloudSink(remote, up, size, old != null && link == null, part, stop, made -> {
            forget(path);
            keep(path, made);
            if (link != null) remote.trash(link, Stop.NEVER);
        });
    }

    @Override
    public void makeFolder(String path, Stop stop) throws IOException {
        stop.check();
        Node folder = into(path, stop);
        String name = FilePath.name(path);
        if (!look(path, stop).isEmpty()) throw remote.no(Kind.EXISTS, name);
        checkName(name);
        keep(path, change(stop, late -> remote.makeFolder(folder, name, late)));
    }

    /** The name that an item gets in the service when its path ends with this one. */
    private String realName(String from, String to, Node n) {
        if (to.equals(from)) return n.name;
        String[] m = Names.unmarked(to);
        // The mark isn't part of its name, so it stays out of it.
        if (m != null && n.id.endsWith(m[1]) && !Names.shown(n.name).equals(from)) to = m[0];
        return Names.shown(n.name).equals(n.name) ? to : Names.plain(to, remote.twins());
    }

    /** Throws if something else is at the path. */
    private void vacant(String path, Node but, Stop stop) throws IOException {
        for (Node n : look(path, stop)) if (!remote.same(n, but)) throw remote.no(Kind.EXISTS, FilePath.name(path));
    }

    @Override
    public void move(String from, String to, Stop stop) throws IOException {
        stop.check();
        if (from.equals("/")) throw remote.no(Kind.DENIED, name());
        if (from.equals(to)) return;
        if (FilePath.isIn(from, to)) throw new SourceException(Kind.UNSUPPORTED, "A folder can't go into itself.");
        Node n = free(one(from, stop)), folder = into(to, stop);
        vacant(to, n, stop);
        String name = realName(FilePath.name(from), FilePath.name(to), n);
        if (!name.equals(n.name)) checkName(name);
        Node now = change(stop, late -> remote.move(n, folder, name, late));
        forget(from);
        forget(to);
        keep(to, now);
    }

    @Override
    public boolean copyInside(String from, String to, Stop stop) throws IOException {
        stop.check();
        if (from.equals("/") || FilePath.isIn(from, to)) return false;
        Node n = free(one(from, stop)), folder = into(to, stop);
        for (Node there : look(to, stop)) throw remote.no(Kind.EXISTS, there.name);
        String name = realName(FilePath.name(from), FilePath.name(to), n);
        checkName(name);
        Node made = change(stop, late -> remote.copy(n, folder, name, late));
        if (made == null) return false;
        forget(to);
        keep(to, made);
        return true;
    }

    @Override
    public void delete(String path, Stop stop) throws IOException {
        stop.check();
        if (path.equals("/")) throw remote.no(Kind.DENIED, name());
        Node n = free(one(path, stop));
        change(stop, late -> {
            // For a folder that somebody shares, this only takes the way to it out of the user's own drive.
            if (n.folder && n.entry == null) remote.trashEmpty(n, late);
            else remote.trash(n, late);
            return null;
        });
        forget(path);
    }

    @Override
    public String trash(String path, Stop stop) throws IOException {
        stop.check();
        if (path.equals("/")) throw remote.no(Kind.DENIED, name());
        Node n = free(one(path, stop)), own = n.own();
        Seen s = seen(path);
        // Right after a list nobody has to ask, so there is no time in which somebody could put something in there.
        if (n.folder && (s == null || s.flat == null || System.nanoTime() - s.flat > RIGHT_AFTER)) remote.checkTrash(n, stop);
        boolean back = remote.restores(own, stop);
        change(stop, late -> {
            remote.trash(n, late);
            return null;
        });
        forget(path);
        return !back ? null : Json.write(Json.of("path", path, "id", own.id, "drive", own.drive, "parent", own.parent, "name", own.name, "folder", own.folder,
                "version", own.version));
    }

    @Override
    public void restore(String note, Stop stop) throws IOException {
        stop.check();
        Json j = Json.parse(note);
        String path = j.text("path");
        Node n = new Node(j.text("id"), j.text("name"), j.yes("folder")), above = new Node(j.text("parent"), "", true);
        n.drive = above.drive = j.text("drive");
        n.parent = above.id;
        n.version = j.text("version");
        // It goes back to the folder that it was in, even if that one is somewhere else by now and another one has its name.
        if (!remote.same(into(path, stop), above)) throw noFolder(path);
        if (!look(path, stop).isEmpty()) throw remote.no(Kind.EXISTS, FilePath.name(path));
        change(stop, late -> {
            remote.restore(n, late);
            return null;
        });
        forget(path);
    }

    @Override
    public void setTime(String path, long modified, Stop stop) throws IOException {
        stop.check();
        Node n = free(one(path, stop));
        if (!remote.canSetTime() || n.folder) throw remote.no(Kind.UNSUPPORTED, FilePath.name(path));
        keep(path, change(stop, late -> remote.setTime(n, modified, late)));
    }

    /** The page of an item on the service's website, or null. */
    String page(String path, Stop stop) throws IOException {
        return remote.page(one(path, stop), stop);
    }

    @Override
    public Space space(String path, Stop stop) throws IOException {
        synchronized (seen) {
            if (space != null && System.nanoTime() - spaceAt < JUST_NOW) return space;
        }
        Space now = remote.space(stop);
        synchronized (seen) {
            space = now;
            spaceAt = System.nanoTime();
        }
        return now;
    }

    /** Whether something has changed here since the last answer of {@link #space}, or there was none. */
    boolean spaceOld() {
        synchronized (seen) {
            return space == null;
        }
    }

    @Override
    public Closeable watch(String folder, Runnable changed) {
        return null;
    }

    /** Whether only the service's own app can open what is there, as far as somebody has seen it. */
    boolean sealed(String path) {
        Seen s = seen(path);
        return s != null && s.node.sealed;
    }

    /** For a test: as if the app had just started. */
    void forgetAll() {
        forget("/");
    }
}
