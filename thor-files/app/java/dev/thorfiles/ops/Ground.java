package dev.thorfiles.ops;

import dev.thorfiles.fs.Can;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.FileSink;
import dev.thorfiles.fs.FileSource;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** What is possible at a place: whether a move is only a new name there, whether it has a trash, and whether two folders are one. */
final class Ground {
    /** Folders of one volume between which a move turned out to be impossible. A retry copies instead. */
    private static final Set<String> APART = ConcurrentHashMap.newKeySet();

    private final Map<String, Boolean> tried = new HashMap<>();

    static boolean writable(FileSource s) {
        return s.can().contains(Can.WRITE);
    }

    static boolean moves(FileSource s) {
        return writable(s) && s.can().contains(Can.MOVE);
    }

    static boolean secret(FileSource s) {
        return s.can().contains(Can.PRIVATE);
    }

    /** Whether move() works from one folder into another one of the same source. */
    boolean movable(FileSource s, String from, String to, Halt halt) throws IOException {
        if (!moves(s) || !s.volume(from).equals(s.volume(to)) || APART.contains(pair(s, from, to))) return false;
        // A server can have several disks below one folder without knowing it. Only trying tells.
        return from.equals(to) || !s.can().contains(Can.FAR) || probe(s, from, to, halt);
    }

    static void apart(FileSource s, String from, String to) {
        APART.add(pair(s, from, to));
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
            touch(s, a, halt);
            try {
                s.move(a, b);
            } catch (IOException e) {
                works = Problem.why(e) != Problem.Why.UNSUPPORTED;
                s.delete(a);
                if (Problem.blocks(Problem.why(e))) throw e;
                return tried(key, works);
            }
            s.delete(b);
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
        if (!moves(s) || Trash.holds(folder + "/")) return false;
        String home = Trash.home(s.volume(folder));
        try {
            Trash.ensure(s, home, halt);
            return movable(s, folder, home, halt);
        } catch (IOException e) {
            halt.rest();
            Problem.Why why = Problem.why(e);
            // On a full volume there is no room for a trash either, and deleting for good is what the user may need.
            if (Problem.blocks(why) && why != Problem.Why.NO_SPACE) throw e;
            return false;
        }
    }

    /**
     * Whether two folders are the same one under two names, such as a place that root shows a second time. A file in the
     * one then shows in the other.
     */
    boolean one(FileSource a, String folderA, FileSource b, String folderB, Halt halt) throws IOException {
        if (a == b && folderA.equals(folderB)) return true;
        if (!writable(a) || !writable(b)) return false;
        String key = "one\n" + a.id() + "\n" + folderA + "\n" + b.id() + "\n" + folderB;
        Boolean known = tried(key);
        if (known != null) return known;
        String name = FileSink.partName();
        touch(b, FilePath.join(folderB, name), halt);
        boolean same;
        try {
            same = stat(a, FilePath.join(folderA, name), halt) != null;
        } finally {
            b.delete(FilePath.join(folderB, name));
        }
        return tried(key, same);
    }

    private static void touch(FileSource s, String path, Halt halt) throws IOException {
        try (Halt.Call call = halt.call(); FileSink out = s.write(path, 0, false, call)) {
            out.commit();
        }
    }

    private synchronized Boolean tried(String key) {
        return tried.get(key);
    }

    private synchronized boolean tried(String key, boolean answer) {
        tried.put(key, answer);
        return answer;
    }

    /** Everything in a folder except for unfinished files. */
    static List<FileItem> children(FileSource s, String folder, Halt halt) throws IOException {
        List<FileItem> all = new ArrayList<>();
        try (Halt.Call call = halt.call()) {
            s.list(folder, i -> {
                if (!FileSink.isPart(i.name)) all.add(i);
            }, call);
        }
        halt.rest();
        return all;
    }

    static FileItem stat(FileSource s, String path, Halt halt) throws IOException {
        try (Halt.Call call = halt.call()) {
            return s.stat(path, call);
        }
    }

    /** The name as its folder has it. Storage that doesn't tell "a" from "A" finds both, but has only one of them. */
    static boolean hasExactly(FileSource s, String path, Halt halt) throws IOException {
        String name = FilePath.name(path);
        for (FileItem i : children(s, FilePath.parent(path), halt)) if (i.name.equals(name)) return true;
        return false;
    }
}
