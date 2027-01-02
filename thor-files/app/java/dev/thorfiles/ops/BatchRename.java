package dev.thorfiles.ops;

import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.fs.StoppedException;

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/** New names for many files at once, made from a few rules. This only works them out: {@link Ops#rename} gives them to the files. */
public final class BatchRename {
    /** What can stand in the {@link #pattern} for a part that is different for each file. */
    public static final String NAME = "{name}", NUMBER = "{number}", DATE = "{date}", TIME = "{time}", FOLDER = "{folder}";

    public enum Letters { KEEP, SMALL, CAPITAL, WORDS, FIRST }

    /** An expression can need longer than the age of the universe for a short name. */
    private static final long PATIENCE = 2_000_000_000L;
    private static final int MOST_ENDLESS = 3;
    private static final AtomicInteger ENDLESS = new AtomicInteger();
    /** Android refuses a closing bracket of any kind that isn't escaped. */
    private static final Pattern PARTS = Pattern.compile("\\{(name|number|date|time|folder)\\}");
    private static final Pattern IN_BRACKETS = Pattern.compile("\\s*(\\([^()]*\\)|\\[[^\\[\\]]*\\])");
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("yyyy-MM-dd"), CLOCK = DateTimeFormatter.ofPattern("HH-mm-ss");

    /** The new name without its ending. */
    public String pattern = NAME;
    /** What to look for in the old name and what to put there. Nothing is replaced while "find" is empty. */
    public String find = "", replace = "";
    /** Find: as an expression, and only with the same small and capital letters. */
    public boolean expression, exact;
    /** In the old name: what stands in brackets goes away, and "_" and "." become spaces. */
    public boolean brackets, blanks;
    public Letters letters = Letters.KEEP;
    /** Another ending for all files, or "" to keep their own. */
    public String ending = "";
    public boolean smallEndings;
    /** A name that is taken gets a number. Otherwise the file keeps its old name. */
    public boolean numbered = true;
    public int first = 1, step = 1, digits = 2;

    /** One file with its new name. */
    public static final class Line {
        public final FileItem item;
        /** The new name, also if it can't have it. */
        public final String name;
        /** What is wrong with the name, or null. */
        public final Names.Fault fault;
        /** Another file has this name. */
        public final boolean taken;

        Line(FileItem item, String name, Names.Fault fault, boolean taken) {
            this.item = item;
            this.name = name;
            this.fault = fault;
            this.taken = taken;
        }

        public boolean changes() {
            return !name.equals(item.name);
        }

        /** Whether the file gets the new name. */
        public boolean works() {
            return changes() && !taken && (fault == null || fault == Names.Fault.FAT_ONLY);
        }
    }

    public static final class Result {
        /** One for each file, in the order in which they came. */
        public final List<Line> lines;
        /** What is wrong with the expression, or null. */
        public final String wrong;
        /** How many files get another name, and how many would if nothing was in the way. */
        public final int changes, troubles;

        Result(List<Line> lines, String wrong) {
            this.lines = lines;
            this.wrong = wrong;
            int c = 0, t = 0;
            for (Line l : lines) {
                if (l.works()) c++;
                else if (l.changes()) t++;
            }
            changes = c;
            troubles = t;
        }

        /** For {@link Ops#rename}. */
        public Map<String, String> paths() {
            Map<String, String> all = new LinkedHashMap<>();
            for (Line l : lines) if (l.works()) all.put(l.item.path, FilePath.join(FilePath.parent(l.item.path), l.name));
            return all;
        }
    }

    /** "There" has the names of everything in each folder, as far as they are known. */
    public Result work(List<FileItem> items, Map<String, ? extends Set<String>> there, Stop stop) throws StoppedException {
        List<String> names;
        try {
            Pattern p = find.isEmpty() ? null : Pattern.compile(expression ? find : Pattern.quote(find), exact ? 0 : Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
            AtomicBoolean over = new AtomicBoolean();
            names = p != null && expression ? apart(() -> names(items, p, over::get), over, stop) : names(items, p, stop::stopped);
        } catch (PatternSyntaxException e) {
            return wrong(items, "This expression isn't complete: " + e.getDescription() + ".");
        } catch (IllegalArgumentException | IndexOutOfBoundsException e) {
            return wrong(items, "“Replace with” asks for a group that isn't in the expression.");
        } catch (StackOverflowError e) {
            return wrong(items, "This expression is too deep. Try a simpler one.");
        }
        stop.check();
        if (names == null) return wrong(items, "This expression takes too long. Try a simpler one.");
        return new Result(settle(items, names, there, stop), null);
    }

    private static Result wrong(List<FileItem> items, String why) {
        List<Line> all = new ArrayList<>();
        for (FileItem i : items) all.add(new Line(i, i.name, null, false));
        return new Result(all, why);
    }

    /**
     * Android can't stop an expression, so each one works on a thread of its own. If it takes too long, it is left alone
     * there, and this returns null. Not even that is done again and again, because every one of them keeps a core busy.
     */
    private static List<String> apart(Callable<List<String>> names, AtomicBoolean over, Stop stop) throws StoppedException {
        if (ENDLESS.get() >= MOST_ENDLESS) return null;
        FutureTask<List<String>> task = new FutureTask<>(names);
        Thread t = new Thread(() -> {
            ENDLESS.incrementAndGet();
            task.run();
            ENDLESS.decrementAndGet();
        }, "thorfiles-names");
        t.setDaemon(true);
        t.start();
        long until = System.nanoTime() + PATIENCE;
        try {
            while (System.nanoTime() < until) {
                stop.check();
                try {
                    return task.get(20, TimeUnit.MILLISECONDS);
                } catch (TimeoutException e) {
                    // Not yet.
                }
            }
            return null;
        } catch (ExecutionException e) {
            if (e.getCause() instanceof Error) throw (Error) e.getCause();
            throw (RuntimeException) e.getCause();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new StoppedException();
        } finally {
            over.set(true);
            t.setPriority(Thread.MIN_PRIORITY);
        }
    }

    private List<String> names(List<FileItem> items, Pattern p, BooleanSupplier over) {
        List<String> all = new ArrayList<>();
        for (int i = 0; i < items.size() && !over.getAsBoolean(); i++) all.add(name(items.get(i), i, p));
        return all;
    }

    // One name

    private String name(FileItem item, int index, Pattern p) {
        String stem = item.folder ? item.name : Names.stem(item.name), rest = item.name.substring(stem.length());
        String old = stem;
        if (p != null) old = p.matcher(old).replaceAll(expression ? replace : Matcher.quoteReplacement(replace));
        if (brackets) old = withoutBrackets(old);
        if (blanks) old = old.replace('_', ' ').replace('.', ' ');
        if (brackets || blanks) old = old.replaceAll("\\s+", " ").trim();
        String made = letters(filled(item, old, index));
        if (!item.folder && !ending.isEmpty()) rest = (ending.startsWith(".") ? "" : ".") + ending;
        if (!item.folder && smallEndings) rest = rest.toLowerCase(Locale.ROOT);
        return made + rest;
    }

    /** "Game (USA) [!]" is "Game". Brackets in brackets go as well, and a name that is nothing but brackets stays. */
    private static String withoutBrackets(String s) {
        String now = s, before;
        do {
            before = now;
            now = IN_BRACKETS.matcher(now).replaceAll("");
        } while (!now.equals(before));
        return now.trim().isEmpty() ? s : now;
    }

    /** The pattern with the parts for this file. What comes in this way is not looked at again, even if it has a "{name}" in it. */
    private String filled(FileItem item, String old, int index) {
        StringBuilder b = new StringBuilder();
        Matcher m = PARTS.matcher(pattern);
        int at = 0;
        while (m.find()) {
            b.append(pattern, at, m.start()).append(part(m.group(1), item, old, index));
            at = m.end();
        }
        return b.append(pattern, at, pattern.length()).toString();
    }

    private String part(String what, FileItem item, String old, int index) {
        switch (what) {
            case "name": return old;
            case "number": return number(first + (long) index * step);
            case "folder": return FilePath.name(FilePath.parent(item.path));
            default:
                if (item.modified < 0) return "";
                ZonedDateTime t = Instant.ofEpochMilli(item.modified).atZone(ZoneId.systemDefault());
                return (what.equals("date") ? DAY : CLOCK).format(t);
        }
    }

    private String number(long n) {
        StringBuilder b = new StringBuilder(String.valueOf(Math.abs(n)));
        while (b.length() < digits) b.insert(0, '0');
        return n < 0 ? "-" + b : b.toString();
    }

    private String letters(String s) {
        switch (letters) {
            case SMALL: return s.toLowerCase(Locale.getDefault());
            case CAPITAL: return s.toUpperCase(Locale.getDefault());
            case WORDS: case FIRST: break;
            default: return s;
        }
        StringBuilder b = new StringBuilder();
        boolean begins = true;
        for (int i = 0, c; i < s.length(); i += Character.charCount(c)) {
            c = s.codePointAt(i);
            b.appendCodePoint(begins ? Character.toTitleCase(c) : Character.toLowerCase(c));
            if (Character.isLetterOrDigit(c)) begins = false;
            else if (letters == Letters.WORDS) begins = c != '\'' && c != '’';
        }
        return b.toString();
    }

    // All names together

    /** Most places take "a" and "A" for the same name, so all of them are treated that way. */
    private static String key(String folder, String name) {
        return folder + "\n" + name.toLowerCase(Locale.ROOT);
    }

    /** Finds out which names are free. The old name of a file is free if the file gets another one, but not if it has to keep it. */
    private List<Line> settle(List<FileItem> items, List<String> names, Map<String, ? extends Set<String>> there, Stop stop) throws StoppedException {
        Set<String> foreign = new HashSet<>();
        for (Map.Entry<String, ? extends Set<String>> f : there.entrySet()) for (String n : f.getValue()) foreign.add(key(f.getKey(), n));
        Map<String, Integer> own = new HashMap<>();
        for (FileItem i : items) own.merge(key(FilePath.parent(i.path), i.name), 1, Integer::sum);
        foreign.removeAll(own.keySet());

        boolean[] stays = new boolean[items.size()];
        for (int i = 0; i < stays.length; i++) {
            Names.Fault f = Names.fault(names.get(i));
            stays[i] = names.get(i).equals(items.get(i).name) || f != null && f != Names.Fault.FAT_ONLY;
        }
        // A file that has to keep its name can take it from another one, which then has to keep its own as well.
        while (true) {
            stop.check();
            Set<String> used = new HashSet<>(foreign);
            for (int i = 0; i < stays.length; i++) if (stays[i]) used.add(key(FilePath.parent(items.get(i).path), items.get(i).name));
            List<Line> all = new ArrayList<>(Collections.nCopies(items.size(), null));
            Map<String, Integer> next = new HashMap<>();
            boolean again = false;
            for (int i = 0; i < stays.length; i++) {
                FileItem item = items.get(i);
                String folder = FilePath.parent(item.path), name = names.get(i);
                Names.Fault fault = name.equals(item.name) ? null : Names.fault(name);
                boolean taken;
                if (stays[i]) {
                    taken = !name.equals(item.name) && (fault == null || fault == Names.Fault.FAT_ONLY);
                } else {
                    if (numbered && used.contains(key(folder, name))) {
                        // Counts on from the last one, or ten thousand equal names would take for ever.
                        int n = next.getOrDefault(key(folder, name), 1);
                        String free;
                        do free = Names.numbered(name, n++, item.folder);
                        while (used.contains(key(folder, free)));
                        next.put(key(folder, name), n);
                        name = free;
                    }
                    taken = !used.add(key(folder, name));
                    if (taken) stays[i] = again = true;
                }
                all.set(i, new Line(item, name, fault, taken));
            }
            if (!again) return all;
        }
    }
}
