package dev.thorfiles.ops;

import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FileSource;

import java.io.IOException;
import java.util.Locale;

/** What everything that works on one job shares. {@link Repair}, {@link Steps} and {@link Runner} build on each other. */
abstract class Desk {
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
    }

    void log(Record r) throws IOException {
        job.log.add(r);
        history.add(r);
    }

    static Record record(Record.Type type, int i, OpenFolder in) {
        return new Record(type, i).in(in == null ? -1 : in.entry);
    }

    void pass(int i) throws IOException {
        log(new Record(Record.Type.PASSED, i).last());
    }

    /** Something for the user to read at the end. It is in the log as well, so that it outlives a crash. */
    void tell(Problem.Why why, Entry e, String to, String detail) throws IOException {
        int a = e.from == null ? e.b : e.a;
        String path = e.from == null ? e.to : e.from;
        job.problem(why, a, path, e.b, to, detail);
        log(told(why, detail).from(a, path).to(e.b, to));
    }

    private static Record told(Problem.Why why, String detail) {
        return new Record(Record.Type.TOLD, -1).text(why.name() + (detail == null ? "" : "\n" + detail));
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

    FileItem stat(FileSource s, String path) throws IOException {
        return Ground.stat(s, path, halt);
    }

    static String fold(String path) {
        return path.toLowerCase(Locale.ROOT);
    }

    /** Cards keep times in steps of two seconds. */
    static boolean sameTime(long a, long b) {
        return a == b || a >= 0 && b >= 0 && Math.abs(a - b) <= 2000;
    }
}
