package dev.thorfiles.rules;

import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.SourceException.Kind;
import dev.thorfiles.fs.Space;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.fs.StoppedException;

import java.io.IOException;
import java.time.ZoneId;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/** Looks which files a rule takes now, and where they go. What the preview shows and what a run does both come from here. */
final class Planner {
    /** Hears how far it is, often and on the thread that plans. */
    interface Looking {
        void at(int looked, int fit);
    }

    /** A file that has changed less than a minute ago may still be on its way. */
    private static final long FRESH = 60_000;
    /** What browsers put behind the name of a download until it is complete. */
    private static final List<String> UNFINISHED = Arrays.asList("crdownload", "part", "partial", "download", "opdownload");
    private static final Comparator<FileItem> ORDER = Comparator.comparing((FileItem i) -> i.name, String.CASE_INSENSITIVE_ORDER).thenComparing(i -> i.name);

    private final List<Rule> rules;
    private final Function<Rule, Seen> seen;
    private final long now;
    private final ZoneId zone;

    /** All rules in their order, because one further up comes first. */
    Planner(List<Rule> rules, Function<Rule, Seen> seen, long now, ZoneId zone) {
        this.rules = rules;
        this.seen = seen;
        this.now = now;
        this.zone = zone;
    }

    /** Another rule that looks at the same files. */
    private final class Above {
        final Rule rule;
        final Rule.Filter filter;
        final Seen seen;

        Above(Rule rule) {
            this.rule = rule;
            filter = rule.new Filter(now);
            seen = Planner.this.seen.apply(rule);
        }

        boolean wants(String source, FileItem i) {
            return rule.looksIn(source, FilePath.parent(i.path)) && filter.fits(i) && !seen.has(source, i) && !placed(rule, source, i);
        }
    }

    private String goal(Rule r, FileItem i) {
        String into = Saved.path(r.target()), below = r.below(i, zone);
        return below.isEmpty() ? into : FilePath.join(into, below);
    }

    /** Whether the file is where the rule would put it. */
    private boolean placed(Rule r, String source, FileItem i) {
        return Saved.source(r.target()).equals(source) && goal(r, i).equals(FilePath.parent(i.path));
    }

    private List<Above> above(Rule rule) {
        List<Above> all = new ArrayList<>();
        for (Rule r : rules) {
            if (r.id.equals(rule.id)) break;
            if (r.runs() && Saved.source(r.from).equals(Saved.source(rule.from))) all.add(new Above(r));
        }
        return all;
    }

    /** What is in the target, and what will be in it. */
    private final class Target {
        private final FileSource source;
        private final Map<String, Map<String, FileItem>> folders = new HashMap<>();
        private final Set<String> planned = new HashSet<>();
        private final Stop stop;

        Target(FileSource source, Stop stop) {
            this.source = source;
            this.stop = stop;
        }

        private static String low(String name) {
            return name.toLowerCase(Locale.ROOT);
        }

        /** What has this name already, or null. */
        FileItem find(String folder, String name) throws IOException {
            Map<String, FileItem> in = folders.get(folder);
            if (in == null) {
                folders.put(folder, in = new HashMap<>());
                Map<String, FileItem> found = in;
                try {
                    source.list(folder, i -> {
                        found.put(i.name, i);
                        found.putIfAbsent("/" + low(i.name), i);
                    }, stop);
                } catch (SourceException e) {
                    // It is made when the first file goes there.
                    if (e.kind != Kind.NOT_FOUND) throw e;
                }
            }
            FileItem there = in.get(name);
            if (there != null || !in.containsKey("/" + low(name))) return there;
            // Only the source knows whether "A" and "a" are the same name.
            return source.stat(FilePath.join(folder, name), stop);
        }

        boolean taken(String folder, String name) throws IOException {
            return planned.contains(FilePath.join(folder, low(name))) || find(folder, name) != null;
        }

        void plan(String folder, String name) {
            planned.add(FilePath.join(folder, low(name)));
        }
    }

    /** Both sources are held by the caller. */
    Plan plan(Rule rule, FileSource from, FileSource to, Looking looking, Stop stop) throws IOException {
        Plan plan = new Plan();
        Rule.Filter filter = rule.new Filter(now);
        List<Above> above = above(rule);
        Seen mine = seen.apply(rule);
        Target target = new Target(to, stop);
        String top = Saved.path(rule.from);
        boolean device = from.file("/") != null;
        Deque<String> open = new ArrayDeque<>();
        open.push(top);
        while (!open.isEmpty()) {
            stop.check();
            String folder = open.pop();
            List<FileItem> in = new ArrayList<>();
            try {
                from.list(folder, in::add, stop);
            } catch (SourceException e) {
                if (folder.equals(top) || e.kind != Kind.DENIED && e.kind != Kind.NOT_FOUND) throw e;
                plan.closed.add(Plan.Line.closed(folder, e.getMessage()));
                continue;
            }
            in.sort(ORDER);
            Set<String> names = new HashSet<>();
            for (FileItem i : in) names.add(i.name);
            for (int n = in.size() - 1; n >= 0; n--) {
                FileItem i = in.get(n);
                if (!i.folder || i.hidden() || !rule.looksIn(from.id(), i.path)) continue;
                if (device && i.path.equals("/Android")) plan.closed.add(Plan.Line.closed(i.path, "Apps keep their own files there."));
                else open.push(i.path);
            }
            for (FileItem i : in) {
                if (i.folder || i.link || i.hidden()) continue;
                plan.looked++;
                if (filter.fits(i)) add(plan, rule, i, names, above, mine, from.id(), target);
                looking.at(plan.looked, plan.go.size() + plan.stay.size());
            }
        }
        if (from != to || !rule.moves()) plan.free = free(to, Saved.path(rule.target()), stop);
        return plan;
    }

    private static long free(FileSource s, String path, Stop stop) throws StoppedException {
        try {
            Space space = s.space(s.volume(path), stop);
            return space == null ? -1 : space.free;
        } catch (StoppedException e) {
            throw e;
        } catch (IOException e) {
            return -1;
        }
    }

    private void add(Plan plan, Rule rule, FileItem i, Set<String> beside, List<Above> above, Seen mine, String source, Target target) throws IOException {
        if (placed(rule, source, i)) {
            plan.placed++;
            return;
        }
        String folder = goal(rule, i), name = i.name, why = null;
        boolean again = false;
        if (mine.has(source, i)) {
            if (!rule.moves()) {
                plan.before++;
                return;
            }
            again = true;
            why = "The rule has taken it once, and it came back.";
        } else if (i.size < 0) {
            why = "Its size isn't known, so nobody could check the copy.";
        } else if (i.modified > now - FRESH && i.modified <= now + FRESH) {
            why = "It has changed just now and may not be complete yet.";
        } else if (unfinished(i.name, beside)) {
            why = "It looks like a download that isn't complete.";
        }
        for (Above a : above) {
            if (why == null && a.wants(source, i)) why = "“" + Words.name(a.rule) + "” " + (a.rule.moves() ? "takes it first." : "copies it first.");
        }
        if (why == null && target.taken(folder, name)) {
            FileItem there = target.find(folder, name);
            if (!rule.moves() && there != null && same(i, there)) {
                plan.there.add(i);
                plan.before++;
                return;
            }
            if (rule.both) for (int n = 2; target.taken(folder, name = FilePath.numbered(i.name, n)); ) n++;
            else why = there != null ? "The target has a “" + name + "” already." : "Another file with the same name goes first.";
        }
        if (why == null) {
            target.plan(folder, name);
            plan.go.add(new Plan.Line(i, folder, name, null, false));
            plan.bytes += i.size;
        } else {
            plan.stay.add(new Plan.Line(i, folder, name, why, again));
        }
    }

    private static boolean unfinished(String name, Set<String> beside) {
        if (UNFINISHED.contains(FilePath.ending(name))) return true;
        // Some browsers put an empty file beside it that has the real name already.
        for (String e : UNFINISHED) if (beside.contains(name + "." + e)) return true;
        return false;
    }

    /** A copy from before. An SD card can only keep every other second. */
    static boolean same(FileItem a, FileItem b) {
        return !b.folder && !b.link && a.size == b.size && a.modified >= 0 && b.modified >= 0 && Math.abs(a.modified - b.modified) <= 2000;
    }
}
