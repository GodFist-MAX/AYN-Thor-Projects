package dev.thorfiles.rules;

import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.Kind;
import dev.thorfiles.fs.Sources;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.ui.Texts;

import java.io.IOException;
import java.text.DateFormat;
import java.time.DayOfWeek;
import java.time.ZoneId;
import java.time.format.TextStyle;
import java.util.ArrayList;
import java.util.Date;
import java.util.GregorianCalendar;
import java.util.List;
import java.util.Locale;

/** Rules in words, for the list, the log and messages. */
final class Words {
    /** What the subfolders for the kinds are called. The names stay the same in every language, because they are on the storage. */
    static String kinds(Kind k) {
        switch (k) {
            case IMAGE: return "Pictures";
            case VIDEO: return "Videos";
            case AUDIO: return "Music";
            case TEXT: return "Texts";
            case CODE: return "Code";
            case PDF: return "PDF";
            case DOCUMENT: return "Documents";
            case SHEET: return "Sheets";
            case SLIDES: return "Slides";
            case BOOK: return "Books";
            case ARCHIVE: return "Archives";
            case APP: return "Apps";
            case GAME: return "Games";
            case DISC: return "Disc images";
            case FONT: return "Fonts";
            case DATABASE: return "Databases";
            case FOLDER: case OTHER: return "Other";
            default: throw new AssertionError(k);
        }
    }

    private Words() {
    }

    /** "a, b and c" */
    static String and(List<String> all) {
        int n = all.size();
        return n < 2 ? String.join("", all) : String.join(", ", all.subList(0, n - 1)) + " and " + all.get(n - 1);
    }

    /** "pictures, PDF and .psd", or "files" for all types. */
    static String types(Rule r) {
        List<String> all = new ArrayList<>();
        for (Kind k : r.kinds) all.add(k == Kind.PDF ? "PDF" : k == Kind.OTHER ? "unknown types" : kinds(k).toLowerCase(Locale.ROOT));
        for (String e : Rule.endings(r.endings)) all.add("." + e);
        return all.isEmpty() ? "files" : and(all);
    }

    static String big(String s) {
        return s.isEmpty() ? s : s.substring(0, 1).toUpperCase(Locale.ROOT) + s.substring(1);
    }

    /** The name that somebody gave it, or what it does. */
    static String name(Rule r) {
        if (!r.name.trim().isEmpty()) return r.name.trim();
        String types = r.kinds.size() + Rule.endings(r.endings).size() > 3 ? "files" : types(r);
        switch (r.act) {
            case SORT: return "Sort " + (r.from.isEmpty() ? "a folder" : folder(r.from)) + by(r.by);
            case MOVE: case COPY: return (r.act == Rule.Act.MOVE ? "Move " : "Copy ") + types + (r.to.isEmpty() ? "" : " to " + folder(r.to));
            default: throw new AssertionError(r.act);
        }
    }

    /** The name of a folder. At the top of a source, that is the name of the source. */
    static String folder(String spot) {
        String n = Saved.name(spot);
        return n.isEmpty() ? source(spot) : n;
    }

    private static String source(String spot) {
        String id = Saved.source(spot);
        try {
            return Sources.get(id).name();
        } catch (IOException e) {
            return id;
        }
    }

    /** "Internal storage › DCIM › Camera" */
    static String place(String spot) {
        String path = Saved.path(spot);
        return source(spot) + (path.equals("/") ? "" : path.replace("/", " › "));
    }

    /** The place of the folder that a file lies in. */
    static String up(String spot) {
        return place(Spot.save(Saved.source(spot), FilePath.parent(Saved.path(spot))));
    }

    private static String by(Rule.By by) {
        switch (by) {
            case NOTHING: return "";
            case KIND: return " by type";
            case ENDING: return " by ending";
            case YEAR: return " by year";
            case MONTH: return " by month";
            case LETTER: return " by letter";
            default: throw new AssertionError(by);
        }
    }

    /** "Pictures and PDF, 5 MB or more, named *.jpg, not changed for 30 days" */
    static String what(Rule r) {
        List<String> all = new ArrayList<>();
        all.add(r.kinds.isEmpty() && Rule.endings(r.endings).isEmpty() ? "All files" : big(types(r)));
        if (r.least >= 0 && r.most >= 0) all.add(Texts.size(r.least) + " to " + Texts.size(r.most));
        else if (r.least >= 0) all.add(Texts.size(r.least) + " or more");
        else if (r.most >= 0) all.add(Texts.size(r.most) + " or less");
        if (!Glob.all(r.names).isEmpty()) all.add("named " + Glob.told(r.names, " or "));
        if (!Glob.all(r.except).isEmpty()) all.add("not named " + Glob.told(r.except, " or "));
        if (r.days > 0) all.add("not changed for " + Texts.count(r.days, "day", "days"));
        return String.join(", ", all);
    }

    /** "Move from Download to Photos, by month" */
    static String action(Rule r) {
        String from = r.from.isEmpty() ? "…" : folder(r.from), to = r.to.isEmpty() ? "…" : folder(r.to), deep = r.deep ? " and its subfolders" : "";
        switch (r.act) {
            case SORT: return "Sort " + from + deep + by(r.by);
            case MOVE: case COPY: return (r.act == Rule.Act.MOVE ? "Move" : "Copy") + " from " + from + deep + " to " + to + (r.by == Rule.By.NOTHING ? "" : "," + by(r.by));
            default: throw new AssertionError(r.act);
        }
    }

    /** "Every day at 3:00, while charging" */
    static String when(Schedule s) {
        String when;
        switch (s.kind) {
            case HAND: return "Only when you run it";
            case EVERY: when = "Every " + every(s.every); break;
            case TIME: {
                List<String> days = new ArrayList<>();
                for (DayOfWeek d : s.days) days.add(d.getDisplayName(TextStyle.SHORT, Locale.getDefault()));
                when = (days.isEmpty() ? "Never" : days.size() == 7 ? "Every day" : and(days)) + " at " + time(s.time);
                break;
            }
            default: throw new AssertionError(s.kind);
        }
        return when + (s.charging ? ", while charging" : "") + (s.wifi ? ", on Wi-Fi" : "");
    }

    /** "hour", "3 hours", "day", "week" */
    static String every(int minutes) {
        int hour = 60, day = 24 * hour, week = 7 * day;
        if (minutes % week == 0) return minutes == week ? "week" : minutes / week + " weeks";
        if (minutes % day == 0) return minutes == day ? "day" : minutes / day + " days";
        if (minutes % hour == 0) return minutes == hour ? "hour" : minutes / hour + " hours";
        return minutes + " minutes";
    }

    /** "Every day at 3:00. Next: tomorrow at 3:00" */
    static String state(Rule r, Health h, long now, ZoneId zone) {
        if (r.when.kind == Schedule.Kind.HAND) return when(r.when);
        return r.on ? when(r.when) + ". Next: " + next(h.due(r, now, zone), now) : "Off. " + when(r.when);
    }

    /** "3:00" or "3:00 AM", as the device shows the time. */
    static String time(int minutes) {
        return DateFormat.getTimeInstance(DateFormat.SHORT).format(new GregorianCalendar(2027, 0, 1, minutes / 60, minutes % 60).getTime());
    }

    /** "today at 3:00", "tomorrow at 3:00", "Sat at 3:00", "Jan 9" */
    static String next(long at, long now) {
        if (at <= now) return "as soon as Android lets it";
        GregorianCalendar day = new GregorianCalendar();
        day.setTimeInMillis(now);
        for (int i = 0; i < 7; i++) {
            GregorianCalendar end = new GregorianCalendar(day.get(GregorianCalendar.YEAR), day.get(GregorianCalendar.MONTH), day.get(GregorianCalendar.DAY_OF_MONTH) + i + 1);
            if (at >= end.getTimeInMillis()) continue;
            String clock = DateFormat.getTimeInstance(DateFormat.SHORT).format(new Date(at));
            end.add(GregorianCalendar.DAY_OF_MONTH, -1);
            return (i == 0 ? "today" : i == 1 ? "tomorrow" : end.toZonedDateTime().getDayOfWeek().getDisplayName(TextStyle.SHORT, Locale.getDefault())) + " at " + clock;
        }
        return DateFormat.getDateInstance(DateFormat.MEDIUM).format(new Date(at));
    }

    // What it would do

    /** Why a file waits that somebody may still be writing. It must not have changed for so many minutes. */
    static String fresh(long ago, int minutes) {
        String before = ago < 60_000 ? "just now" : Texts.count(ago / 60_000, "minute", "minutes") + " ago";
        return "It changed " + before + ". The rule takes it once it hasn't changed for " + (minutes == 1 ? "a minute" : ago < 60_000 ? minutes + " minutes" : "" + minutes) + ".";
    }

    /** "12 files would go (34 MB)" */
    static String would(Plan p) {
        return p.go.isEmpty() ? "No file would go now" : Texts.count(p.go.size(), "file", "files") + " would go (" + Texts.size(p.bytes) + ")";
    }

    /** What became of the others: "340 files looked at. 3 stay, 28 are there already, 5 are where they belong." */
    static String looked(Plan p) {
        List<String> all = new ArrayList<>();
        if (!p.stay.isEmpty()) all.add(Texts.number(p.stay.size()) + (p.stay.size() == 1 ? " stays" : " stay"));
        if (p.before > 0) all.add(Texts.number(p.before) + (p.before == 1 ? " is" : " are") + " there already");
        if (p.placed > 0) all.add(Texts.number(p.placed) + (p.placed == 1 ? " is where it belongs" : " are where they belong"));
        return Texts.count(p.looked, "file", "files") + " looked at." + (all.isEmpty() ? "" : " " + String.join(", ", all) + ".");
    }

    /** "Move 12 files" */
    static String order(Rule.Act act, int files) {
        return big(act.name().toLowerCase(Locale.ROOT)) + " " + Texts.count(files, "file", "files");
    }

    /** From one path to another one below it: "2027 › 01", or "". */
    private static String below(String folder, String path) {
        return path.substring(folder.length()).replaceFirst("^/", "").replace("/", " › ");
    }

    /** The way of a file, as seen from the two folders of its rule: "Camera → Photos › 2027-01" */
    static String way(Rule r, Plan.Line l) {
        String from = below(Saved.path(r.from), FilePath.parent(l.item.path)), into = below(Saved.path(r.target()), l.folder);
        String to = r.act == Rule.Act.SORT ? into : folder(r.to) + (into.isEmpty() ? "" : " › " + into);
        return (from.isEmpty() ? "→ " : from + " → ") + to + (l.name.equals(l.item.name) ? "" : " › " + l.name) + (l.old == null ? "" : ", in place of the copy from before");
    }

    // What it did

    /** "12 files moved (34 MB)" */
    static String done(Run r) {
        String what = r.act == Rule.Act.COPY ? " copied" : r.act == Rule.Act.SORT ? " sorted" : " moved";
        String done = Texts.count(r.done, "file", "files") + what + (r.done == 0 ? "" : " (" + Texts.size(r.bytes) + ")");
        if (r.stayed > 0) done += ", " + Texts.number(r.stayed) + " stayed";
        if (r.back > 0) done += r.back == r.done ? ", all taken back" : ", " + Texts.number(r.back) + " taken back";
        return done;
    }

    /** What all of these runs did together: "12 files moved and 3 copied", or "" for nothing. */
    static String sum(List<Run> runs) {
        int moved = 0, copied = 0;
        for (Run r : runs) {
            if (r.act == Rule.Act.COPY) copied += r.done;
            else moved += r.done;
        }
        if (moved > 0) return Texts.count(moved, "file", "files") + " moved" + (copied > 0 ? " and " + Texts.number(copied) + " copied" : "");
        return copied > 0 ? Texts.count(copied, "file", "files") + " copied" : "";
    }

    /** What came of taking a run back: "12 files are back.", "12 copies are in the trash, 1 stays." */
    static String back(Run r) {
        boolean copies = r.act == Rule.Act.COPY;
        String back = copies ? Texts.count(r.back, "copy is", "copies are") + " in the trash" : Texts.count(r.back, "file is", "files are") + " back";
        int left = r.done - r.back, older = 0;
        for (Run.Entry e : r.entries == null ? new ArrayList<Run.Entry>() : r.entries) if (e.isOlderBack()) older++;
        return back + (left == 0 ? "." : ", " + Texts.number(left) + (left == 1 ? " stays." : " stay.")) + (older == 0 ? "" : older == 1 ? " The copy from before is back." : " " + Texts.number(older) + " copies from before are back.");
    }

    static String circle(Rule r, List<Rule> others) {
        List<String> names = new ArrayList<>();
        names.add("“" + name(r) + "”");
        for (Rule o : others) names.add("“" + name(o) + "”");
        return and(names) + " would send the same files round in a circle.";
    }

    /** Files that a run has left where they were. In words, that is how many, and why for the first of them. */
    static final class Left {
        private final boolean copies;
        private int files, changed;
        private String name, why;

        Left(Rule r) {
            copies = !r.moves();
        }

        /** Changed: an older copy is at the target. */
        void add(String name, String why, boolean changed) {
            if (files++ == 0) {
                this.name = "“" + name + "”";
                this.why = why;
            }
            if (changed) this.changed++;
        }

        @Override
        public String toString() {
            if (files == 0) return "";
            if (!copies) return name + " stays. " + why;
            if (files == 1) return name + " wasn't copied. " + why;
            return Texts.count(files, "", changed == files ? "changed files" : "files") + " weren't copied. " + name + ": " + why;
        }
    }

    static String slow(String name, int files) {
        return "“" + name + "”" + (files == 1 ? "" : " and " + Texts.count(files - 1, "more file", "more files"))
                + " would take longer than Android gives an app in the background. Run this rule yourself to take " + (files == 1 ? "it" : "them") + " along.";
    }
}
