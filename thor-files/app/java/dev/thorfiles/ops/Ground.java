package dev.thorfiles.ops;

import dev.thorfiles.fs.Can;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.FileSink;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.Spot;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** What is possible at a place: whether a move is only a new name there, whether it has a trash, and whether two folders are one. */
final class Ground {
    /** Folders of one volume between which a move turned out to be impossible. A retry copies instead. */
    private static final Set<String> APART = ConcurrentHashMap.newKeySet();

    /**
     * Places whose own trash doesn't say how to bring something back, each for files or for folders. That shows with the
     * first thing that goes there.
     */
    private static final Set<String> SILENT = ConcurrentHashMap.newKeySet();

    private final Job job;
    private final Access access;
    private final History history;
    private final Map<String, Boolean> tried = new HashMap<>();
    /** Places of which the user knows that only their own app can bring something back. */
    private final Set<String> told = ConcurrentHashMap.newKeySet();

    Ground(Job job, Access access, History history) {
        this.job = job;
        this.access = access;
        this.history = history;
    }

    static boolean writable(FileSource s) {
        return s.can().contains(Can.WRITE);
    }

    static boolean moves(FileSource s) {
        return writable(s) && s.can().contains(Can.MOVE);
    }

    /** Also an archive that lies in a private place. */
    static boolean secret(FileSource s) {
        return new Spot(s, "/").isPrivate();
    }

    /** Whether the place itself keeps what is deleted. Then it goes there, and not into a trash of ours. */
    static boolean keeps(FileSource s) {
        return s.can().contains(Can.TRASH);
    }

    /** Whether only the place's own app can bring back what is deleted there. Whoever asks says so to the user. */
    boolean theirs(FileSource s, String path, boolean folder) {
        if (!keeps(s) || !SILENT.contains(sort(s, path, folder))) return false;
        told.add(trash(s, path));
        return true;
    }

    /** Its trash took something and didn't say how to bring it back. Returns whether the user has to be told. */
    boolean silent(FileSource s, String path, boolean folder) {
        SILENT.add(sort(s, path, folder));
        return told.add(trash(s, path));
    }

    /** What is private now still lies in the trash of this place. Returns whether the user has to be told. */
    boolean leftovers(FileSource s, String path) {
        return told.add("private\n" + trash(s, path));
    }

    private static String trash(FileSource s, String path) {
        return s.id() + "\n" + s.volume(path);
    }

    private static String sort(FileSource s, String path, boolean folder) {
        return folder + "\n" + trash(s, path);
    }

    /** Whether move() works from one folder into another one of the same source. */
    boolean movable(FileSource s, String from, String to, Halt halt) throws IOException {
        if (!moves(s) || !s.volume(from).equals(s.volume(to)) || areApart(s, from, to)) return false;
        // A server can have several disks below one folder without knowing it. Only trying tells.
        return from.equals(to) || !s.can().contains(Can.FAR) || probe(s, from, to, halt);
    }

    static void apart(FileSource s, String from, String to) {
        APART.add(pair(s, from, to));
    }

    static boolean areApart(FileSource s, String from, String to) {
        return APART.contains(pair(s, from, to));
    }

    private static String pair(FileSource s, String from, String to) {
        return s.id() + "\n" + from + "\n" + to;
    }

    private boolean probe(FileSource s, String from, String to, Halt halt) throws IOException {
        String key = "move\n" + pair(s, from, to);
        Boolean known = tried(key);
        if (known != null) return known;
        String name = FileSink.partName();
        String a = FilePath.join(from, name), b = FilePath.join(to, name);
        boolean works = true;
        try {
            make(s, a, halt);
            log(s, b);
            try {
                Reach.move(s, a, b, halt);
            } catch (IOException e) {
                works = Problem.why(e) != Problem.Why.UNSUPPORTED;
                Reach.delete(s, a, halt);
                if (Problem.blocks(Problem.why(e))) throw e;
                return tried(key, works);
            }
            Reach.delete(s, b, halt);
        } catch (IOException e) {
            halt.rest();
            if (Problem.blocks(Problem.why(e))) throw e;
            // Whatever else is wrong there, the move itself gives the reason.
        }
        return tried(key, works);
    }

    /**
     * Whether what is in this folder can go to a trash on its volume. Makes the trash, so that a full or locked volume
     * shows now and not halfway.
     */
    boolean trash(FileSource s, String folder, Halt halt) throws IOException {
        if (keeps(s)) return writable(s);
        if (!moves(s) || Trash.holds(folder + "/")) return false;
        String home = Trash.home(s.volume(folder));
        try {
            Trash.ensure(s, home, halt);
            return movable(s, folder, home, halt);
        } catch (IOException x) {
            halt.rest();
            IOException e = access.judge(x, s, halt);
            Problem.Why why = Problem.why(e);
            // On a full volume there is no room for a trash either, and deleting for good is what the user may need.
            if (Problem.blocks(why) && why != Problem.Why.NO_SPACE) throw e;
            return false;
        }
    }

    /**
     * Whether two folders are the same one under two names, such as a place that root shows a second time. What is made in
     * the one then shows in the other.
     */
    boolean one(FileSource a, String folderA, FileSource b, String folderB, Halt halt) throws IOException {
        if (a == b && folderA.equals(folderB)) return true;
        if (!writable(a) || !writable(b)) return false;
        String key = "one\n" + a.id() + "\n" + folderA + "\n" + b.id() + "\n" + folderB;
        Boolean known = tried(key);
        if (known != null) return known;
        String name = FileSink.partName();
        make(b, FilePath.join(folderB, name), halt);
        boolean same;
        try {
            same = Reach.stat(a, FilePath.join(folderA, name), halt) != null;
        } finally {
            Reach.delete(b, FilePath.join(folderB, name), halt);
        }
        return tried(key, same);
    }

    /**
     * An empty folder to try something out with. Unlike a file, it has this name from its first moment on, and some
     * servers that can't move a folder to another disk copy a file there and say nothing.
     */
    private void make(FileSource s, String path, Halt halt) throws IOException {
        log(s, path);
        Reach.makeFolder(s, path, halt);
    }

    /** If the place goes away in the middle of it, this is how the folder is found again. */
    private void log(FileSource s, String path) throws IOException {
        Record r = new Record(Record.Type.PART, -1).to(job.order.sources.indexOf(s.id()), path);
        job.log.add(r);
        history.add(r);
    }

    private synchronized Boolean tried(String key) {
        return tried.get(key);
    }

    private synchronized boolean tried(String key, boolean answer) {
        tried.put(key, answer);
        return answer;
    }

    /** The name as its folder has it. Storage that doesn't tell "a" from "A" finds both, but has only one of them. */
    static boolean hasExactly(FileSource s, String path, Halt halt) throws IOException {
        String name = FilePath.name(path);
        for (FileItem i : Reach.children(s, FilePath.parent(path), halt)) if (i.name.equals(name)) return true;
        return false;
    }
}
