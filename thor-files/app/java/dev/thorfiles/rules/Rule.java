package dev.thorfiles.rules;

import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.Kind;

import java.text.Normalizer;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Which files it takes, what happens with them, and when. All conditions that are set have to fit. */
final class Rule {
    /** SORT moves files into subfolders of the folder that they are in. */
    enum Act { MOVE, COPY, SORT }

    /** What the subfolders are named after. */
    enum By { NOTHING, KIND, ENDING, YEAR, MONTH, LETTER }

    /** Eight hex digits. */
    final String id;
    String name = "";
    /** Runs by itself. Only for a rule with a schedule. */
    boolean on;
    /** The two folders, each as the text from {@link dev.thorfiles.fs.Spot#save}. */
    String from = "", to = "";
    /** Looks into the subfolders too. */
    boolean deep;
    Act act = Act.MOVE;
    By by = By.NOTHING;
    /** If the name is taken, the file gets another one. Otherwise it stays where it is. */
    boolean both;

    final Set<Kind> kinds = EnumSet.noneOf(Kind.class);
    /** Endings as they were typed, in addition to the kinds. */
    String endings = "";
    /** Patterns as they were typed, see {@link Glob}. */
    String names = "", except = "";
    /** In bytes, -1: no limit. */
    long least = -1, most = -1;
    /** Takes only files that haven't changed for so many days. */
    int days;
    Schedule when = new Schedule();

    Rule() {
        this(UUID.randomUUID().toString().substring(0, 8));
    }

    private Rule(String id) {
        this.id = id;
    }

    /** Whether it runs by itself. */
    boolean runs() {
        return on && when.kind != Schedule.Kind.HAND;
    }

    boolean moves() {
        return act != Act.COPY;
    }

    /** The folder that files go to, or whose subfolders they go to. */
    String target() {
        return act == Act.SORT ? from : to;
    }

    /** Whether it takes files out of this folder. It leaves a target alone that lies below the folder that it looks in. */
    boolean looksIn(String source, String folder) {
        String top = Saved.path(from), to = target();
        if (!Saved.source(from).equals(source) || !(deep ? FilePath.isIn(top, folder) : folder.equals(top))) return false;
        return to.equals(from) || !Saved.isIn(from, to) || !FilePath.isIn(Saved.path(to), folder);
    }

    // Conditions

    /** "pdf", "tar.gz" */
    static List<String> endings(String typed) {
        List<String> all = new ArrayList<>();
        for (String e : typed.toLowerCase(Locale.ROOT).split("[\\s,;]+")) {
            e = e.replaceFirst("^\\*?\\.", "");
            if (!e.isEmpty()) all.add(e);
        }
        return all;
    }

    /** The conditions, ready to be asked for many files. */
    final class Filter {
        private final List<String> end = endings(endings);
        private final List<Glob> like = Glob.all(names), unlike = Glob.all(except);
        private final long before;

        Filter(long now) {
            before = days <= 0 ? Long.MAX_VALUE : now - days * 86_400_000L;
        }

        boolean fits(FileItem i) {
            return fitsType(i) && fitsSize(i.size) && (like.isEmpty() || Glob.any(like, i.name)) && (unlike.isEmpty() || !Glob.any(unlike, i.name))
                    && (days <= 0 || i.modified >= 0 && i.modified < before);
        }

        private boolean fitsType(FileItem i) {
            if (kinds.isEmpty() && end.isEmpty() || kinds.contains(Kind.of(i))) return true;
            String n = i.name.toLowerCase(Locale.ROOT);
            for (String e : end) if (n.endsWith("." + e) && n.length() > e.length() + 1) return true;
            return false;
        }

        private boolean fitsSize(long size) {
            return (least < 0 || size >= least) && (most < 0 || size >= 0 && size <= most);
        }
    }

    // Subfolders

    /** The subfolder that a file goes into, or "". */
    String below(FileItem i, ZoneId zone) {
        switch (by) {
            case NOTHING: return "";
            case KIND: return Words.kinds(Kind.of(i));
            case ENDING: {
                String e = FilePath.ending(i.name);
                return e.isEmpty() ? "no ending" : e;
            }
            case YEAR: case MONTH: {
                if (i.modified < 0) return "no date";
                LocalDate d = Instant.ofEpochMilli(i.modified).atZone(zone).toLocalDate();
                return by == By.YEAR ? "" + d.getYear() : String.format(Locale.ROOT, "%d-%02d", d.getYear(), d.getMonthValue());
            }
            case LETTER: {
                // É goes with E.
                int c = Character.toUpperCase(Normalizer.normalize(i.name, Normalizer.Form.NFD).codePointAt(0));
                return Character.isDigit(c) ? "0-9" : Character.isLetter(c) ? new String(Character.toChars(c)) : "#";
            }
            default: throw new AssertionError(by);
        }
    }

    // Keeping

    Rule copy() {
        return read(write());
    }

    /** The same under a new ID, and switched off. */
    Rule twin() {
        Map<String, String> f = fields(write());
        f.put("id", new Rule().id);
        Rule r = read(f);
        r.on = false;
        return r;
    }

    String write() {
        StringBuilder k = new StringBuilder();
        for (Kind kind : kinds) k.append(k.length() == 0 ? "" : " ").append(kind);
        return Fields.write("id=" + id, "name=" + name, "on=" + on, "from=" + from, "to=" + to, "deep=" + deep, "act=" + act, "by=" + by, "both=" + both, "kinds=" + k,
                "endings=" + endings, "names=" + names, "except=" + except, "least=" + least, "most=" + most, "days=" + days, "when=" + when.write());
    }

    private static Map<String, String> fields(String line) {
        Map<String, String> f = new HashMap<>();
        for (String s : Fields.read(line)) {
            int i = s.indexOf('=');
            if (i > 0) f.put(s.substring(0, i), s.substring(i + 1));
        }
        return f;
    }

    /** Null if the line isn't a rule. */
    static Rule read(String line) {
        return read(fields(line));
    }

    private static Rule read(Map<String, String> f) {
        if (!f.getOrDefault("id", "").matches("[0-9a-f]{8}")) return null;
        Rule r = new Rule(f.get("id"));
        r.name = f.getOrDefault("name", "");
        r.on = "true".equals(f.get("on"));
        r.from = f.getOrDefault("from", "");
        r.to = f.getOrDefault("to", "");
        r.deep = "true".equals(f.get("deep"));
        r.act = Fields.one(Act.class, f.get("act"), null);
        r.by = Fields.one(By.class, f.get("by"), null);
        // A newer version may have more of these. Nobody knows what such a rule wants, so it isn't guessed.
        if (r.act == null || r.by == null) return null;
        r.both = "true".equals(f.get("both"));
        for (String k : f.getOrDefault("kinds", "").split(" ")) {
            Kind kind = Fields.one(Kind.class, k, null);
            if (kind != null) r.kinds.add(kind);
            else if (!k.isEmpty()) return null;
        }
        r.endings = f.getOrDefault("endings", "");
        r.names = f.getOrDefault("names", "");
        r.except = f.getOrDefault("except", "");
        r.least = Fields.number(f.get("least"), -1);
        r.most = Fields.number(f.get("most"), -1);
        r.days = (int) Fields.number(f.get("days"), 0);
        r.when = Schedule.read(f.getOrDefault("when", ""));
        return r;
    }
}
