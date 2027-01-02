package dev.thorfiles.rules;

import java.util.ArrayList;
import java.util.List;

/** One time that a rule did something. */
final class Run {
    /** What happened with one file. */
    static final class Entry {
        /** ON_ITS_WAY: the app ended before it knew. */
        enum State { ON_ITS_WAY, DONE, STAYED, BACK }

        /** Where the file was, and where it went, each as a saved spot. */
        final String from;
        String to;
        final long size;
        /** Its time where it was, and the one that it has at the target. */
        final long time;
        long modified;
        /**
         * The place of the rule's copy from before, which this one is meant for. It arrives beside it first, and once
         * {@link #to} is the same, that is settled. "" if nothing has to make room.
         */
        String instead = "";
        /** What brings the copy from before back out of the trash, or "". */
        String trashed = "";
        State state = State.ON_ITS_WAY;
        /** Its place in the run. */
        int n;
        /** Why it stayed, or why it didn't come back. */
        String why = "";

        Entry(String from, String to, long size, long modified) {
            this.from = from;
            this.to = to;
            this.size = size;
            time = this.modified = modified;
        }

        /** Whether it has taken the place of an older copy. */
        boolean replaces() {
            return state == State.DONE && !instead.isEmpty() && instead.equals(to);
        }

        /** Whether the older copy has its place again. */
        boolean isOlderBack() {
            return state == State.BACK && !instead.isEmpty() && trashed.isEmpty() && why.isEmpty();
        }

        /** Whether it has arrived, but not at its place yet. */
        boolean waits() {
            return state == State.DONE && isOpen();
        }

        /** Whether it isn't known for sure what became of it, or something is left to do. */
        boolean isOpen() {
            return state == State.ON_ITS_WAY || state != State.BACK && !instead.isEmpty() && !instead.equals(to);
        }
    }

    final String id, rule, name;
    final Rule.Act act;
    final long start;
    /** Somebody has started it. Otherwise it was its time. */
    final boolean byHand;
    /** 0: it still runs, or the app ended while it did. */
    long end;
    /** How many files went, stayed although they were about to go, and came back later. */
    int done, stayed, back;
    long bytes;
    /** Why it ended early, or "". */
    String why = "";
    /** Null in a list of runs. {@link Log#read} fills it. */
    List<Entry> entries;
    /** Folders that weren't there before, each as a saved spot and after the one that it is in. */
    final List<String> made = new ArrayList<>();

    Run(String id, String rule, String name, Rule.Act act, long start, boolean byHand) {
        this.id = id;
        this.rule = rule;
        this.name = name;
        this.act = act;
        this.start = start;
        this.byHand = byHand;
    }

    String write() {
        return Fields.write(id, rule, name, act, start, byHand, end, done, stayed, back, bytes, why);
    }

    static Run read(List<String> f) {
        Rule.Act act = Fields.one(Rule.Act.class, Fields.at(f, 3), null);
        if (act == null || !f.get(0).matches("[0-9]+")) return null;
        Run r = new Run(f.get(0), f.get(1), f.get(2), act, Fields.number(Fields.at(f, 4), 0), Fields.at(f, 5).equals("true"));
        r.end = Fields.number(Fields.at(f, 6), 0);
        r.done = (int) Fields.number(Fields.at(f, 7), 0);
        r.stayed = (int) Fields.number(Fields.at(f, 8), 0);
        r.back = (int) Fields.number(Fields.at(f, 9), 0);
        r.bytes = Fields.number(Fields.at(f, 10), 0);
        r.why = Fields.at(f, 11);
        return r;
    }

    /** Whether every file is still where it was. */
    boolean nothing() {
        for (Entry e : entries) if (e.state != Entry.State.STAYED || e.isOpen()) return false;
        return true;
    }

    /** Counts again after entries have changed. */
    void count() {
        done = stayed = back = 0;
        bytes = 0;
        for (Entry e : entries) {
            if (e.state == Entry.State.STAYED) stayed++;
            if (e.state == Entry.State.BACK) back++;
            if (e.state == Entry.State.DONE || e.state == Entry.State.BACK) {
                done++;
                bytes += e.size;
            }
        }
    }
}
