package dev.thorfiles.rules;

import dev.thorfiles.fs.Kind;
import dev.thorfiles.ui.Texts;

import java.text.DateFormat;
import java.time.DayOfWeek;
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

    /** The name of a folder. At the top of a source only the source has one, so the id has to do until it is open. */
    static String folder(String spot) {
        String n = Saved.name(spot);
        return !n.isEmpty() ? n : Saved.source(spot).equals("device") ? "Internal storage" : Saved.source(spot);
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
            case EVERY: when = "Every " + (s.every == 60 ? "hour" : s.every == 24 * 60 ? "day" : s.every % 60 == 0 ? s.every / 60 + " hours" : s.every + " minutes"); break;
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

    /** "12 files moved (34 MB)" */
    static String done(Run r) {
        String what = r.act == Rule.Act.COPY ? " copied" : r.act == Rule.Act.SORT ? " sorted" : " moved";
        String done = Texts.count(r.done, "file", "files") + what + (r.done == 0 ? "" : " (" + Texts.size(r.bytes) + ")");
        if (r.stayed > 0) done += ", " + Texts.number(r.stayed) + " stayed";
        if (r.back > 0) done += r.back == r.done ? ", all taken back" : ", " + Texts.number(r.back) + " taken back";
        return done;
    }

    static String circle(Rule r, List<Rule> others) {
        List<String> names = new ArrayList<>();
        names.add("“" + name(r) + "”");
        for (Rule o : others) names.add("“" + name(o) + "”");
        return and(names) + " would send the same files round in a circle.";
    }

    static String slow(String name, int files) {
        return "“" + name + "”" + (files == 1 ? "" : " and " + Texts.count(files - 1, "more file", "more files"))
                + " would take longer than Android gives an app in the background. Run this rule yourself to take " + (files == 1 ? "it" : "them") + " along.";
    }
}
