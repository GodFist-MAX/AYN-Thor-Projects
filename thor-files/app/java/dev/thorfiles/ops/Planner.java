package dev.thorfiles.ops;

import dev.thorfiles.fs.Can;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.FileSource;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Works out every step of a job before the first file is touched, so that all questions come at the beginning. */
final class Planner {
    /** From this many names in one folder on, one listing is cheaper than asking for each. */
    private static final int LIST_FROM = 16;
    /** No path is long enough for more. Only a made-up archive has that many folders inside each other. */
    private static final int DEEPEST = 1000;

    private final Job job;
    private final Access access;
    private final Ground ground;
    private final List<Job> before;
    private final Halt halt;
    private Plan.Writer out;
    private final Map<String, Integer> perFolder = new HashMap<>();
    private final Map<String, Folder> looked = new HashMap<>();
    /** Folders that are missing and get made before something goes into them. */
    private final Set<String> made = new HashSet<>();
    /** What is planned at this moment. */
    private Order.Item now;
    private Earlier earlier;

    /** "before" are the jobs that didn't get through with everything, from the last try to the first one. */
    Planner(Job job, Access access, Ground ground, List<Job> before) {
        this.job = job;
        this.access = access;
        this.ground = ground;
        this.before = before;
        halt = job.halt;
    }

    void plan() throws IOException {
        job.progress.phase(Progress.Phase.COUNTING);
        job.progress.total(0, 0, 0);
        job.clearProblems();
        try (Plan.Writer w = job.plan.new Writer()) {
            out = w;
            for (Order.Item i : job.order.items) {
                if (i.from != null) perFolder.merge(i.a + String.valueOf(FilePath.parent(i.from)), 1, Integer::sum);
                if (i.to != null) perFolder.merge(i.b + String.valueOf(i.into ? i.to : FilePath.parent(i.to)), 1, Integer::sum);
            }
            switch (job.kind) {
                case COPY: case MOVE: case RESTORE: for (Order.Item i : job.order.items) each(i, this::transfer); break;
                case RENAME: renames(); break;
                case TRASH: case DELETE: {
                    Set<String> picked = new HashSet<>();
                    for (Order.Item i : job.order.items) picked.add(i.a + i.from);
                    for (Order.Item i : job.order.items) if (!insidePicked(i, picked)) each(i, this::discard);
                    break;
                }
                case NEW_FOLDER: for (Order.Item i : job.order.items) each(i, x -> create(x, Entry.Act.MAKE)); break;
                case NEW_FILE: for (Order.Item i : job.order.items) each(i, x -> create(x, Entry.Act.EMPTY)); break;
                default: throw new IllegalStateException(job.kind.name());
            }
            tidy();
            w.finish();
        }
    }

    /** A second try empties folders that the first one had to leave. */
    private void tidy() throws IOException {
        Set<String> seen = new HashSet<>();
        List<Entry> all = new ArrayList<>();
        for (Order.Item i : job.order.items) {
            if (i.tidy == null) continue;
            for (String f = FilePath.parent(i.from); f != null && FilePath.isIn(i.tidy, f) && seen.add(i.a + f); f = FilePath.parent(f)) {
                all.add(new Entry(Entry.Act.UNMAKE).from(i.a, f));
            }
        }
        all.sort(Comparator.comparingInt((Entry e) -> FilePath.chain(e.from).size()).reversed());
        for (Entry e : all) add(e);
    }

    private interface Step {
        void plan(Order.Item i) throws IOException;
    }

    /** One bad item doesn't stop the others. A place that is away stops them all. */
    private void each(Order.Item i, Step step) throws IOException {
        halt.rest();
        now = i;
        try {
            step.plan(i);
        } catch (IOException | RuntimeException e) {
            halt.rest();
            IOException x = access.judge(e, null, halt);
            Problem.Why why = Problem.why(x);
            if (Problem.blocks(why)) throw x;
            job.problem(why, i.a, i.from == null ? i.to : i.from, i.b, i.to == null ? null : i.target(), Problem.detail(x));
        }
    }

    private void add(Entry e) throws IOException {
        out.add(e);
        if (e.act != Entry.Act.END) job.progress.counted(1, e.bytes(), e.checked());
    }

    /** What is in a folder by name. Most storage takes "A" and "a" for the same name, and only the place itself knows. */
    private final class Folder {
        private final FileSource s;
        private final String path;
        private Map<String, FileItem> exact;
        private Set<String> folded;

        Folder(FileSource s, String path, int names) throws IOException {
            this.s = s;
            this.path = path;
            if (names < LIST_FROM) return;
            exact = new HashMap<>();
            folded = new HashSet<>();
            if (Reach.stat(s, path, halt) == null) return;
            for (FileItem i : Reach.children(s, path, halt)) {
                exact.put(FilePath.name(i.path), i);
                folded.add(FilePath.name(i.path).toLowerCase(Locale.ROOT));
            }
        }

        FileItem get(String name) throws IOException {
            if (exact != null) {
                FileItem i = exact.get(name);
                if (i != null || !folded.contains(name.toLowerCase(Locale.ROOT))) return i;
            }
            return Reach.stat(s, FilePath.join(path, name), halt);
        }
    }

    private FileItem look(int source, String path) throws IOException {
        String parent = FilePath.parent(path);
        if (parent == null) return Reach.stat(access.get(source), path, halt);
        String key = source + parent;
        Folder f = looked.get(key);
        if (f == null) {
            f = new Folder(access.get(source), parent, perFolder.getOrDefault(key, 1));
            looked.put(key, f);
        }
        return f.get(FilePath.name(path));
    }

    private static Problem.Trouble trouble(Problem.Why why) {
        return new Problem.Trouble(why);
    }

    /** For work that was prepared earlier: leaves alone what has changed since. */
    private void unchanged(Order.Item i, FileItem item) throws IOException {
        boolean timed = i.modified < 0 || Desk.asListed(access.get(i.a), item.modified, i.modified);
        if (i.size >= 0 && item.size != i.size || !timed) throw trouble(Problem.Why.CHANGED);
    }

    // Copy and move

    private void transfer(Order.Item i) throws IOException {
        if (i.note != null) {
            giveBack(i);
            return;
        }
        boolean move = job.kind != Job.Kind.COPY;
        FileSource a = access.get(i.a), b = access.get(i.b);
        FileItem item = look(i.a, i.from);
        if (item == null) throw trouble(Problem.Why.NOT_FOUND);
        unchanged(i, item);
        if (i.into && !FilePath.isName(item.name)) throw trouble(Problem.Why.BAD_NAME);
        String to = i.into ? FilePath.join(i.to, item.name) : i.to, parent = FilePath.parent(to);
        if (parent == null || move && FilePath.parent(i.from) == null) throw trouble(Problem.Why.UNSUPPORTED);
        boolean here = i.a == i.b;
        if (here && i.from.equals(to) && (move || job.order.fixed == Choice.SKIP)) return;
        if (here && item.folder && FilePath.isIn(i.from, to) && !to.equals(i.from)) throw trouble(Problem.Why.INTO_ITSELF);
        if (!Ground.writable(b) || move && !Ground.writable(a)) throw trouble(Problem.Why.DENIED);
        if (move && item.folder && Trash.around(i.from, a.volume(i.from))) throw trouble(Problem.Why.HOLDS_TRASH);
        String above = parents(i.b, parent);
        FileItem there = look(i.b, to);
        if (there != null && here && move && onlyCase(a, i.from, to)) there = null;
        if (!move) tree(i.a, item, i.b, to, there, true, Entry.Act.COPY, 0);
        else if (here && ground.movable(a, FilePath.parent(i.from), above, halt)) inside(i.a, item, to, there, true);
        else away(i.a, item, i.b, to, there, true);
    }

    /** Out of the trash of the place itself, which knows the folder that it was in. A new one with the same name is another one. */
    private void giveBack(Order.Item i) throws IOException {
        if (!Ground.writable(access.get(i.b))) throw trouble(Problem.Why.DENIED);
        Entry e = new Entry(Entry.Act.RESTORE).to(i.b, i.to);
        e.note = i.note;
        add(e);
    }

    /** Plans to make the folder if it isn't there, and returns the lowest one that is. */
    private String parents(int source, String folder) throws IOException {
        FileItem there = look(source, folder);
        if (there != null) {
            // A link to a folder is fine as well: the place itself goes where it leads.
            if (!there.folder && !there.link) throw trouble(Problem.Why.EXISTS);
            return folder;
        }
        String up = FilePath.parent(folder);
        if (up == null) throw trouble(Problem.Why.NOT_FOUND);
        String above = parents(source, up);
        if (made.add(source + folder)) add(new Entry(Entry.Act.MAKE).to(source, folder));
        return above;
    }

    /** Whether both paths mean the same file because only upper and lower case differ. */
    private boolean onlyCase(FileSource s, String from, String to) throws IOException {
        return !from.equals(to) && from.equalsIgnoreCase(to) && FilePath.parent(from).equals(FilePath.parent(to)) && !Ground.hasExactly(s, to, halt);
    }

    private Entry with(Entry e, FileItem item, FileItem there, boolean root) {
        e.folder = item.folder;
        // A link's own size says nothing about the file behind it.
        e.size = item.link ? -1 : item.size;
        e.modified = item.modified;
        e.root = root;
        if (there != null && !(root && now.second && item.folder && there.folder)) {
            e.there = true;
            e.thereFolder = there.folder;
            e.thereSize = there.size;
            e.thereModified = there.modified;
        }
        return e;
    }

    /** Within a volume: only new names. Folders that are there on both sides are gone through. */
    private void inside(int a, FileItem item, String to, FileItem there, boolean root) throws IOException {
        if (there == null || !there.folder || !item.folder) {
            add(with(new Entry(Entry.Act.MOVE).from(a, item.path).to(a, to), item, there, root));
            return;
        }
        boolean whole = true;
        FileSource s = access.get(a);
        if (Ground.keeps(s) && Ground.areApart(s, item.path, to)) {
            away(a, item, a, to, there, root);
            return;
        }
        List<FileItem> kids = kids(s, item.path);
        Entry e = with(new Entry(Entry.Act.MERGE).from(a, item.path).to(a, to), item, there, root);
        e.remove = true;
        add(e);
        Folder target = new Folder(s, to, kids.size());
        for (FileItem k : kids) {
            if (named(a, k, a, to)) inside(a, k, FilePath.join(to, k.name), target.get(k.name), false);
            else whole = false;
        }
        end(whole);
    }

    private void end(boolean whole) throws IOException {
        Entry e = new Entry(Entry.Act.END);
        e.remove = whole;
        add(e);
    }

    /** Something from outside can call a file "..", which must not lead out of the target. */
    private boolean named(int a, FileItem item, int b, String to) {
        if (FilePath.isName(item.name)) return true;
        job.problem(Problem.Why.BAD_NAME, a, item.path, b, to, null);
        return false;
    }

    /** A move to another place. A folder in a place with a trash of its own goes there as a whole when all of it was copied. */
    private void away(int a, FileItem item, int b, String to, FileItem there, boolean root) throws IOException {
        if (!item.folder || !Ground.keeps(access.get(a))) {
            tree(a, item, b, to, there, root, Entry.Act.CARRY, 0);
            return;
        }
        Entry e = new Entry(Entry.Act.GIVE).from(a, item.path).to(b, to);
        e.folder = true;
        e.before = out.count();
        e.remove = tree(a, item, b, to, there, root, Entry.Act.BRING, 0);
        add(e);
    }

    /** The copy of this file that an earlier job has made, if both are still as they were then. */
    private Entry known(int a, FileItem item, int b, String to, FileItem there) throws IOException {
        if (earlier == null) earlier = new Earlier(job, before);
        String from = job.order.sources.get(a), at = earlier.path(from, item, to);
        FileItem copy = at.equals(to) ? there : Reach.stat(access.get(b), at, halt);
        if (copy == null || copy.folder || !earlier.has(from, item, job.order.sources.get(b), copy)) return null;
        int code = (item.size < 0 ? Record.FROM_UNSIZED : 0) | (copy.size < 0 ? Record.TO_UNSIZED : 0);
        return new Entry(Entry.Act.SAME).from(a, item.path).to(b, at).times(Math.max(item.size, copy.size), copy.modified, item.modified).code(code);
    }

    /** To another place, or as a copy: every file by itself. Returns false if something is left out, which the user is told. */
    private boolean tree(int a, FileItem item, int b, String to, FileItem there, boolean root, Entry.Act act, int depth) throws IOException {
        FileSource s = access.get(a);
        if (item.size < 0 && item.modified < 0 && !item.folder && !item.link && !s.can().contains(Can.FAR)) {
            // Its folder couldn't look at it, as while a card is being pulled out. It may even be a folder itself.
            String path = item.path;
            try {
                item = Reach.stat(s, path, halt);
                if (item == null) throw trouble(Problem.Why.NOT_FOUND);
            } catch (IOException | RuntimeException y) {
                halt.rest();
                IOException x = access.judge(y, s, halt);
                if (root || Problem.blocks(Problem.why(x))) throw x;
                job.problem(Problem.why(x), a, path, b, to, Problem.detail(x));
                return false;
            }
        }
        Entry e = with(new Entry(act).from(a, item.path).to(b, to), item, there, root);
        if (item.link && !behind(s, item, e)) {
            job.problem(Problem.Why.LINK, a, item.path, b, to, null);
            return false;
        }
        if (!item.folder) {
            Entry known = act == Entry.Act.BRING && now.second ? known(a, item, b, to, there) : null;
            add(known != null ? known : e);
            return true;
        }
        List<FileItem> kids;
        try {
            if (depth == DEEPEST) throw trouble(Problem.Why.TOO_DEEP);
            kids = kids(s, item.path);
        } catch (IOException | RuntimeException y) {
            halt.rest();
            IOException x = access.judge(y, s, halt);
            Problem.Why why = Problem.why(x);
            if (root || Problem.blocks(why)) throw x;
            job.problem(why, a, item.path, b, to, Problem.detail(x));
            return false;
        }
        boolean whole = true;
        e.act = Entry.Act.FOLDER;
        e.remove = act == Entry.Act.CARRY;
        add(e);
        Folder target = there != null && there.folder ? new Folder(access.get(b), to, kids.size()) : null;
        for (FileItem k : kids) {
            whole &= named(a, k, b, to)
                    && tree(a, k, b, FilePath.join(to, k.name), target == null ? null : target.get(k.name), false, act, depth + 1);
        }
        end(whole);
        return whole;
    }

    /** Whether a link can be copied as the file that it leads to. Moving it away would leave a copy and lose the link. */
    private boolean behind(FileSource s, FileItem link, Entry e) throws IOException {
        if (e.checks()) return false;
        String path;
        FileItem real;
        try (Halt.Call call = halt.call()) {
            path = s.follow(link.path, call);
            real = path == null ? null : s.stat(path, call);
        }
        if (real == null) return path == null; // Not every place can say where a link leads. Opening it tells.
        e.size = real.size;
        return !real.folder;
    }

    /**
     * By name, so that a copy that is stopped halfway has the first episodes and not any. Archives keep their own order:
     * reading them in any other one can mean to unpack everything before each file.
     */
    private List<FileItem> kids(FileSource s, String folder) throws IOException {
        List<FileItem> all = Reach.children(s, folder, halt);
        if (Ground.writable(s)) all.sort(Comparator.comparing((FileItem i) -> i.folder).thenComparing(i -> i.name));
        return all;
    }

    // Delete

    private static boolean insidePicked(Order.Item i, Set<String> picked) {
        for (String p = FilePath.parent(i.from); p != null; p = FilePath.parent(p)) if (picked.contains(i.a + p)) return true;
        return false;
    }

    private void discard(Order.Item i) throws IOException {
        FileSource s = access.get(i.a);
        FileItem item = look(i.a, i.from);
        if (item == null) {
            job.problem(Problem.Why.ALREADY_GONE, i.a, i.from, 0, null, null);
            return;
        }
        unchanged(i, item);
        String parent = FilePath.parent(i.from), volume = s.volume(i.from);
        if (!Ground.writable(s) || parent == null || i.from.equals(volume)) throw trouble(Problem.Why.DENIED);
        // Where the place has a trash of its own, that is the only way: nothing there is deleted file by file.
        boolean keeps = Ground.keeps(s), trash = keeps || job.kind == Job.Kind.TRASH && !Trash.holds(i.from);
        if (trash && !keeps && item.folder && Trash.around(i.from, volume)) throw trouble(Problem.Why.HOLDS_TRASH);
        trash = trash && ground.trash(s, parent, halt);
        if (!trash && job.quiet() && job.kind == Job.Kind.TRASH) throw trouble(Problem.Why.NO_TRASH);
        if (trash || i.keepers != null) {
            Entry e = with(new Entry(i.keepers == null ? Entry.Act.TRASH : Entry.Act.DROP).from(i.a, i.from), item, null, true);
            if (i.keepers != null) {
                // What it was like when its content was compared, not what it is like now.
                e.size = i.size;
                e.modified = i.modified;
                e.keepers = i.keepers;
                e.remove = !trash;
            }
            add(e);
            return;
        }
        gone(i.a, item, true);
    }

    /** For good: everything in it first. */
    private void gone(int a, FileItem item, boolean root) throws IOException {
        if (!item.folder) {
            add(with(new Entry(Entry.Act.DELETE).from(a, item.path), item, null, root));
            return;
        }
        List<FileItem> kids = Reach.all(access.get(a), item.path, halt);
        Entry e = with(new Entry(Entry.Act.FOLDER).from(a, item.path), item, null, root);
        e.remove = true;
        add(e);
        for (FileItem k : kids) gone(a, k, false);
        end(true);
    }

    // New things

    private void create(Order.Item i, Entry.Act act) throws IOException {
        String parent = FilePath.parent(i.to);
        if (parent == null || look(i.b, i.to) != null) throw trouble(Problem.Why.EXISTS);
        if (!Ground.writable(access.get(i.b))) throw trouble(Problem.Why.DENIED);
        parents(i.b, parent);
        Entry e = new Entry(act).to(i.b, i.to);
        e.root = true;
        add(e);
    }

    // Rename many

    /**
     * Orders renames so that each new name is free when its turn comes, also when files swap their names.
     * In a circle, the first file gets a free name for a moment.
     */
    private void renames() throws IOException {
        Map<String, Order.Item> byOld = new HashMap<>();
        Set<String> given = new HashSet<>();
        for (Order.Item i : job.order.items) {
            // Where "a" and "A" are two files, each of them counts for its own name.
            byOld.put(i.a + i.from, i);
            byOld.putIfAbsent(fold(i.a, i.from), i);
            given.add(fold(i.b, i.to));
        }
        Set<Order.Item> planned = new HashSet<>(), open = new HashSet<>();
        for (Order.Item first : job.order.items) {
            List<Order.Item> chain = new ArrayList<>();
            Order.Item i = first;
            while (i != null && !planned.contains(i) && open.add(i)) {
                chain.add(i);
                i = owner(byOld, i);
            }
            open.clear();
            if (chain.isEmpty()) continue;
            // Where the chain comes back to, if it does. Mostly that is its beginning.
            int back = chain.indexOf(i);
            now = back < 0 ? first : i;
            FileItem item = back < 0 || back == chain.size() - 1 ? null : look(i.a, i.from);
            String aside = item == null ? null : free(i.a, i.from, given);
            if (aside != null) add(with(new Entry(Entry.Act.MOVE).from(i.a, i.from).to(i.a, aside), item, null, false));
            for (int n = chain.size() - 1; n >= 0; n--) {
                Order.Item c = chain.get(n);
                planned.add(c);
                String from = aside != null && n == back ? aside : c.from;
                each(c, x -> rename(x, from, byOld));
            }
        }
    }

    private static String fold(int source, String path) {
        return source + path.toLowerCase(Locale.ROOT);
    }

    /** The item that has the new name of this one at the moment, or null. */
    private static Order.Item owner(Map<String, Order.Item> byOld, Order.Item i) {
        Order.Item exactly = byOld.get(i.b + i.to);
        return exactly != null ? exactly : byOld.get(fold(i.b, i.to));
    }

    /** A name that nobody has and that this job gives to nobody. */
    private String free(int source, String path, Set<String> given) throws IOException {
        for (int n = 1; ; n++) {
            String p = FilePath.join(FilePath.parent(path), Names.numbered(FilePath.name(path), n, false));
            if (!given.contains(fold(source, p)) && Reach.stat(access.get(source), p, halt) == null) return p;
        }
    }

    private void rename(Order.Item i, String from, Map<String, Order.Item> byOld) throws IOException {
        if (i.from.equals(i.to)) return;
        FileItem item = look(i.a, i.from);
        if (item == null) throw trouble(Problem.Why.NOT_FOUND);
        unchanged(i, item);
        FileSource s = access.get(i.a);
        if (!Ground.writable(s)) throw trouble(Problem.Why.DENIED);
        if (item.folder && FilePath.isIn(i.from, i.to)) throw trouble(Problem.Why.INTO_ITSELF);
        parents(i.b, FilePath.parent(i.to));
        // A name that is given away in this job is not a conflict.
        FileItem there = owner(byOld, i) != null ? null : look(i.b, i.to);
        FileItem now = from.equals(i.from) ? item : new FileItem(from, item.folder, item.link, item.size, item.modified);
        if (Ground.moves(s)) inside(i.a, now, i.to, there, true);
        else away(i.a, item, i.b, i.to, there, true);
    }
}
