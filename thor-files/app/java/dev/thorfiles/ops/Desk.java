package dev.thorfiles.ops;

import dev.thorfiles.fs.Can;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FileSource;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Locale;

/** What everything that works on one job shares. {@link Repair}, {@link Steps} and {@link Runner} build on each other. */
abstract class Desk {
    static final long DAY = 24 * 60 * 60_000L;

    final Job job;
    final Access access;
    final Ground ground;
    final History history;
    final Ops ops;
    final Progress progress;
    /** Stops and pauses the work. Cleaning up after a stop gets another one that isn't stopped. */
    Halt halt;

    Desk(Job job, Access access, Ground ground, History history, Ops ops) {
        this.job = job;
        this.access = access;
        this.ground = ground;
        this.history = history;
        this.ops = ops;
        progress = job.progress;
        halt = job.halt;
        access.onDamage(i -> {
            if (!history.damaged(i)) log(new Record(Record.Type.DAMAGED, -1).from(i, null));
        });
    }

    void log(Record r) throws IOException {
        job.log.add(r);
        history.add(r);
    }

    static Record record(Record.Type type, int i, OpenFolder in) {
        return new Record(type, i).in(in == null ? -1 : in.entry);
    }

    /** There was nothing to do. */
    void pass(int i) throws IOException {
        log(new Record(Record.Type.PASSED, i).last());
    }

    /** The user wants it to stay as it is, or both paths are one file, so its original has to stay. */
    void skip(int i) throws IOException {
        log(new Record(Record.Type.PASSED, i).code(1).last());
    }

    /** Something for the user to read at the end. It is in the log as well, so that it outlives a crash. */
    void tell(Problem.Why why, Entry e, String to, String detail) throws IOException {
        tell(why, e.from == null ? e.b : e.a, e.from == null ? e.to : e.from, e.b, to, detail);
    }

    void tell(Problem.Why why, int a, String path, int b, String to, String detail) throws IOException {
        job.problem(why, a, path, b, to, detail);
        log(told(why, detail).from(a, path).to(b, to));
    }

    private static Record told(Problem.Why why, String detail) {
        String rest = detail == null ? "" : "\n" + detail;
        return new Record(Record.Type.TOLD, -1).text(why.name() + (rest.length() > 2000 ? rest.substring(0, 2000) : rest));
    }

    /** What the plan has already found out. */
    void log(Problem p) throws IOException {
        int a = job.order.sources.indexOf(p.source), b = Math.max(0, job.order.sources.indexOf(p.toSource));
        log(told(p.why, p.detail).from(a, p.path).to(b, p.to));
    }

    void note(Problem.Why why, Entry e, String to) throws IOException {
        tell(why, e, to, null);
    }

    static Problem.Trouble trouble(Problem.Why why) {
        return new Problem.Trouble(why);
    }

    /**
     * Linux leaves out of a FAT32 folder what it can't read, and deletes it with the folder, as if that were empty. So once a
     * place has said that it is damaged, no folder of it goes any more. The user hears of that once.
     */
    synchronized boolean stays(int source) throws IOException {
        if (!history.damaged(source)) return false;
        if (!history.staying(source)) tell(Problem.Why.FOLDERS_STAY, source, null, source, null, null);
        return true;
    }

    /** Opens a file of this job. What goes wrong with it is about its own place, and not about the one that the bytes go to. */
    Reading read(FileSource s, String path, Halt.Call call) throws IOException {
        try {
            return new Reading(s, path, call) {
                @Override
                int read(ByteBuffer to) throws IOException {
                    try {
                        return super.read(to);
                    } catch (IOException x) {
                        throw of(s, x);
                    }
                }
            };
        } catch (IOException x) {
            throw of(s, x);
        }
    }

    private IOException of(FileSource s, IOException x) throws IOException {
        halt.rest();
        return access.judge(x, s, halt);
    }

    FileItem stat(FileSource s, String path) throws IOException {
        return Reach.stat(s, path, halt);
    }

    void makeFolder(FileSource s, String path) throws IOException {
        Reach.makeFolder(s, path, halt);
    }

    void move(FileSource s, String from, String to) throws IOException {
        Reach.move(s, from, to, halt);
    }

    void delete(FileSource s, String path) throws IOException {
        Reach.delete(s, path, halt);
    }

    /**
     * Puts something into the trash of the place itself. Returns what it is called there, or null if this app can't bring
     * it back. The user hears about that once for each place, unless a question has said it before.
     */
    String giveAway(int source, String path, boolean folder) throws IOException {
        boolean[] lost = {false};
        String note = give(source, path, lost);
        if (lost[0]) lostNote(source, path);
        else if (note == null && ground.silent(access.get(source), path, folder)) tell(Problem.Why.OWN_TRASH, source, null, source, null, null);
        return note;
    }

    /** The same for the original of a checked copy. With the copy there is always a way back, so nobody has to hear about it. */
    String giveOriginal(int source, String path) throws IOException {
        return give(source, path, new boolean[1]);
    }

    private String give(int source, String path, boolean[] lost) throws IOException {
        FileSource s = access.get(source);
        try {
            return Reach.trash(s, path, halt);
        } catch (IOException x) {
            halt.rest();
            if (stat(s, path) != null) throw x;
            lost[0] = true;
            return null;
        }
    }

    /** The answer of the place got lost, so this app doesn't know what the thing is called in its trash. */
    void lostNote(int source, String path) throws IOException {
        tell(Problem.Why.OWN_TRASH, source, path, source, null, null);
    }

    static String fold(String path) {
        return path.toLowerCase(Locale.ROOT);
    }

    /** Cards keep times in steps of two seconds. */
    static boolean sameTime(long a, long b) {
        return a == b || a >= 0 && b >= 0 && Math.abs(a - b) <= 2000;
    }

    /**
     * Whether a file still has the time that a list gave for it. Some FTP servers list only the minute, or only the day of
     * an old file, and say the exact time of a single one. What was changed in the meantime has a time of today.
     */
    static boolean asListed(FileSource s, long now, long listed) {
        if (now == listed) return true;
        if (!s.can().contains(Can.FAR)) return false;
        if (now < 0 || listed < 0) return true;
        long apart = Math.abs(now - listed);
        return listed % 60_000 == 0 && (apart < 60_000 || apart < 2 * DAY && System.currentTimeMillis() - listed > 30 * DAY);
    }
}
