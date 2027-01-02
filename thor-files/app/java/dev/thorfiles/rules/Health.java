package dev.thorfiles.rules;

import java.time.ZoneId;
import java.util.List;

/** How a rule got on at its last time. */
final class Health {
    /** When it ran last, or when it was switched on. */
    long last;
    /** Tries again at this time, before the schedule says so. 0: no. */
    long retry;
    /** The start of the last run that went through, 0 if there was none, how many files went, and how many had to stay. */
    long ran;
    int done, stay;
    /** Why the last run ended early or had files that couldn't go, or "". */
    String why = "";
    /** Files that took longer than Android gives an app in the background, see {@link Seen#mark}. */
    String slow = "";
    /** The run that goes on at the moment, or that ended before all of its files were where they belong. Otherwise "". */
    String open = "";

    boolean isSlow(long mark) {
        return (" " + slow + " ").contains(" " + mark + " ");
    }

    /** When the rule is to run the next time, or -1 for never by itself. */
    long due(Rule r, long now, ZoneId zone) {
        long next = r.runs() ? r.when.next(last, now, zone) : -1;
        return retry == 0 ? next : Math.min(next, retry);
    }

    String write(String id) {
        return Fields.write(id, last, retry, ran, done, stay, why, slow, open);
    }

    static Health read(List<String> f) {
        Health h = new Health();
        h.last = Fields.number(Fields.at(f, 1), 0);
        h.retry = Fields.number(Fields.at(f, 2), 0);
        h.ran = Fields.number(Fields.at(f, 3), 0);
        h.done = (int) Fields.number(Fields.at(f, 4), 0);
        h.stay = (int) Fields.number(Fields.at(f, 5), 0);
        h.why = Fields.at(f, 6);
        h.slow = Fields.at(f, 7);
        h.open = Fields.at(f, 8);
        return h;
    }
}
