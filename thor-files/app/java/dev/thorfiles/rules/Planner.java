package dev.thorfiles.rules;

import dev.thorfiles.fs.Can;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.SourceException.Kind;
import dev.thorfiles.fs.Space;
import dev.thorfiles.fs.Spot;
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

    private static final long DAY = 86_400_000;
    /**
     * For so many minutes a file must not have changed, because somebody may still be writing it. If it only gets another
     * place, a minute will do: what comes later still reaches it. On the way to another storage that would be lost, and a
     * recording may pause for some minutes.
     */
    private static final int SHORT = 1, LONG = 15;
    /** What browsers and other programs put behind the name of a download until it is complete. */
    private static final List<String> UNFINISHED = Arrays.asList("crdownload", "part", "partial", "download", "opdownload", "aria2", "!qb", "!ut", "bc!", "filepart", "dltmp",
            "unfinished", "incomplete", "fdmdownload", "ytdl");
    /** The same, but these also stay behind for good. So they only count for a day. */
    private static final List<String> PASSING = Arrays.asList("tmp", "temp", "td");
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
        final FileSource source;
        /** Folders that are a vault. */
        final Set<String> vaults = new HashSet<>();
        private final Map<String, Map<String, FileItem>> folders = new HashMap<>();
        private final Set<String> planned = new HashSet<>();
        private final String spot;
        private final Stop stop;
        private boolean fine;

        Target(FileSource source, String spot, Stop stop) {
            this.source = source;
            this.spot = spot;
            this.stop = stop;
        }

        /** Throws if this is a vault. Nobody has to ask for that as long as no file goes there. */
        void check() throws IOException {
            if (!fine && Vaults.holds(source, Saved.path(spot), stop)) throw new SourceException(Kind.UNSUPPORTED, Vaults.refuses(spot));
            fine = true;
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
                        if (Vaults.isKey(i)) vaults.add(folder);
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

        /** The first name with a number that nothing has yet. */
        String free(String folder, String name) throws IOException {
            for (int n = 2; ; n++) if (!taken(folder, FilePath.numbered(name, n))) return FilePath.numbered(name, n);
        }

        void plan(String folder, String name) {
            planned.add(FilePath.join(folder, low(name)));
        }
    }

    /** Whether it is about the whole place, and not about a single file or folder in it. */
    static boolean isAway(IOException e) {
        Kind k = SourceException.kind(e);
        return k == Kind.OFFLINE || k == Kind.SIGN_IN || k == Kind.LOCKED;
    }

    /** Whether files that go from one of the two places to the other are written there anew. */
    private static boolean apart(Rule r, FileSource from, FileSource to) {
        return from != to || !from.can().contains(Can.MOVE) || !from.volume(Saved.path(r.from)).equals(to.volume(Saved.path(r.target())));
    }

    /**
     * Both sources are held by the caller. Trash: whether the target has one for the copies that this rule has made before.
     */
    Plan plan(Rule rule, FileSource from, FileSource to, Copies copies, boolean trash, Looking looking, Stop stop) throws IOException {
        Plan plan = new Plan();
        Rule.Filter filter = rule.new Filter(now);
        int quiet = rule.moves() && apart(rule, from, to) ? LONG : SHORT;
        List<Above> above = above(rule);
        Seen mine = seen.apply(rule);
        Target target = new Target(to, rule.target(), stop);
        String top = Saved.path(rule.from);
        boolean device = from.file("/") != null;
        Deque<String> open = new ArrayDeque<>();
        if (Vaults.isInside(from, top, stop)) plan.closed.add(Plan.Line.closed(top, Vaults.CLOSED));
        else open.push(top);
        while (!open.isEmpty()) {
            stop.check();
            String folder = open.pop();
            List<FileItem> in = new ArrayList<>();
            try {
                from.list(folder, in::add, stop);
            } catch (SourceException e) {
                // Everything else is only about this folder, and the rest can go on.
                if (folder.equals(top) || isAway(e)) throw e;
                plan.closed.add(Plan.Line.closed(folder, e.getMessage()));
                continue;
            }
            if (in.stream().anyMatch(Vaults::isKey)) {
                plan.closed.add(Plan.Line.closed(folder, Vaults.CLOSED));
                continue;
            }
            in.sort(ORDER);
            Set<String> halves = halves(in);
            for (int n = in.size() - 1; n >= 0; n--) {
                FileItem i = in.get(n);
                if (!i.folder || i.hidden() || !rule.looksIn(from.id(), i.path)) continue;
                if (device && i.path.equals("/Android")) plan.closed.add(Plan.Line.closed(i.path, "Apps keep their own files there."));
                else open.push(i.path);
            }
            for (FileItem i : in) {
                if (i.folder || i.link || i.hidden()) continue;
                plan.looked++;
                if (filter.fits(i)) add(plan, rule, i, quiet, halves, above, mine, from.id(), target, copies, trash);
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

    private void add(Plan plan, Rule rule, FileItem i, int quiet, Set<String> halves, List<Above> above, Seen mine, String source, Target target, Copies copies, boolean trash)
            throws IOException {
        if (placed(rule, source, i)) {
            plan.placed++;
            return;
        }
        String folder = goal(rule, i), name = i.name, why = null;
        boolean again = false, kept = false;
        FileItem old = null;
        if (mine.has(source, i)) {
            if (!rule.moves()) {
                plan.before++;
                return;
            }
            again = true;
            why = "The rule has taken it once, and it came back.";
        } else if (i.size < 0) {
            why = "Its size isn't known, so nobody could check the copy.";
        } else if (halves.contains(i.name.toLowerCase(Locale.ROOT))) {
            why = "It looks like a download that isn't complete.";
        } else if (Math.abs(now - i.modified) < quiet * 60_000L) {
            why = Words.fresh(now - i.modified, quiet);
        }
        for (Above a : above) {
            if (why == null && a.wants(source, i)) why = "“" + Words.name(a.rule) + "” " + (a.rule.moves() ? "takes it first." : "copies it first.");
        }
        if (why == null) target.check();
        if (why == null && target.taken(folder, name)) {
            FileItem there = target.find(folder, name);
            if (!rule.moves() && there != null && same(there, i.size, i.modified)) {
                plan.there.add(i);
                plan.before++;
                return;
            }
            String to = target.source.id(), place = FilePath.join(folder, name);
            if (rule.both) {
                name = target.free(folder, name);
            } else if (there == null) {
                why = "Another file with the same name goes first.";
            } else if (rule.moves() || !copies.made(source, i.path, to, place)) {
                why = "The target has a “" + name + "” already.";
            } else {
                old = there;
                if (!copies.isUnchanged(to, place, there)) why = "Somebody has changed the copy from before, so that one stays.";
                else if (!trash) why = "The copy from before can't go into a trash there, so that one stays.";
            }
            kept = !rule.moves() && why != null;
        }
        if (why == null && target.vaults.contains(folder)) why = Vaults.refuses(Spot.save(target.source.id(), folder));
        Plan.Line l = new Plan.Line(i, folder, name, why);
        l.again = again;
        l.kept = kept;
        l.old = old;
        if (why != null) {
            plan.stay.add(l);
            return;
        }
        if (old != null) l.beside = target.free(folder, name);
        target.plan(folder, old == null ? name : l.beside);
        plan.go.add(l);
        plan.bytes += i.size;
    }

    /** The names, in lower case, of what isn't complete yet. */
    private Set<String> halves(List<FileItem> in) {
        Set<String> all = new HashSet<>();
        for (FileItem i : in) {
            String name = i.name.toLowerCase(Locale.ROOT), ending = FilePath.ending(i.name);
            boolean half = UNFINISHED.contains(ending);
            if (i.folder || !half && !(PASSING.contains(ending) && Math.abs(now - i.modified) < DAY)) continue;
            all.add(name);
            // Some programs put a second file beside the download, which has its real name already.
            if (half) all.add(name.substring(0, name.length() - ending.length() - 1));
        }
        return all;
    }

    /** A copy from before. An SD card can only keep every other second. */
    static boolean same(FileItem there, long size, long modified) {
        return !there.folder && !there.link && there.size == size && modified >= 0 && there.modified >= 0 && Math.abs(there.modified - modified) <= 2000;
    }
}
