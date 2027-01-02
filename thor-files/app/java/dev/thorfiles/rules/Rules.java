package dev.thorfiles.rules;

import dev.thorfiles.app.Access;
import dev.thorfiles.app.Deck;
import dev.thorfiles.app.Prefs;
import dev.thorfiles.app.Registry;
import dev.thorfiles.fs.Can;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Sources;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.fs.StoppedException;
import dev.thorfiles.ui.Icon;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.ui.Say;
import dev.thorfiles.ui.Work;

import java.io.File;
import java.io.IOException;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

/** What the screens and the background have in common: the stored rules, who runs them, and what the user hears about it. */
final class Rules {
    static final Prefs PREFS = Prefs.of("rules");
    /** Whether any rule runs by itself, and whether the app says what they did. */
    static final String RUN = "run", TELL = "tell";
    private static final String TOLD = "told";

    static final Store STORE = new Store(new File(Deck.context().getFilesDir(), "rules"), System::currentTimeMillis);
    static final Runner RUNNER = new Runner(STORE, () -> Registry.get().jobs(), System::currentTimeMillis, Access::has);

    private Rules() {
    }

    static Icon icon(Rule.Act a) {
        switch (a) {
            case MOVE: return Icons.MOVE;
            case COPY: return Icons.COPY;
            case SORT: return Icons.SORT;
            default: throw new AssertionError(a);
        }
    }

    /** Whether one of its two folders is on a server or in the cloud. Not on the main thread. */
    static boolean far(Rule r) {
        for (String spot : new String[] {r.from, r.target()}) {
            try {
                if (!spot.isEmpty() && Sources.get(Saved.source(spot)).can().contains(Can.FAR)) return true;
            } catch (IOException e) {
                // The run says it.
            }
        }
        return false;
    }

    /** The place of a rule that wants a password or a sign-in before anybody can look there, or null. Not on the main thread. */
    static FileSource asks(Rule r, Throwable why, Stop stop) throws StoppedException {
        FileSource from = null, to = null;
        try {
            from = Sources.get(Saved.source(r.from));
            to = Sources.get(Saved.source(r.target()));
            if (!Deck.canSolve(to, why)) return Deck.canSolve(from, why) ? from : null;
            // Both could be the one. The first one is asked again.
            if (from != to && Deck.canSolve(from, why)) from.stat(Saved.path(r.from), stop);
            return to;
        } catch (StoppedException e) {
            throw e;
        } catch (IOException e) {
            return to != null && SourceException.kind(e) == SourceException.kind(why) ? from : to;
        }
    }

    static Rule fresh(String from) {
        Rule r = new Rule();
        r.from = from;
        r.on = true;
        return r;
    }

    /** Stores a rule, unless something speaks against that. Then it returns what. Not on the main thread. */
    static String save(Rule r) throws IOException {
        String no = RUNNER.no(r);
        if (no != null) return no;
        // The form doesn't show this choice for folders on the device.
        if (r.when.wifi && !far(r)) r.when.wifi = false;
        Timer.fresh(r.id);
        STORE.save(r);
        return null;
    }

    /** What the user hears about a rule that was just stored: when it runs. Not on the main thread. */
    static String stored(Rule r) throws IOException {
        if (r.when.kind == Schedule.Kind.HAND) return "It runs when you start it.";
        if (!r.on) return "It is switched off.";
        if (!PREFS.is(RUN, true)) return "At the moment, no rule runs automatically.";
        long now = System.currentTimeMillis();
        return "Next run: " + Words.next(STORE.health(r.id).due(r, now, ZoneId.systemDefault()), now) + ".";
    }

    /** Leaves all screens and shows a file where it lies. */
    static void show(String spot) {
        Work.run(stop -> Spot.parse(spot), Deck::showItem, Say::failed);
    }

    // What the user starts goes into the queue, where it shows and can be stopped

    static void run(Rule r, Plan shown) {
        Registry.get().jobs().start(Words.name(r), (p, stop) -> {
            Run run = RUNNER.run(r, shown, p, stop);
            if (run != null) say(Words.done(run), run);
        });
    }

    static void undo(Run run) {
        Registry.get().jobs().start("Take back: " + run.name, (p, stop) -> say(Words.back(RUNNER.undo(run.id, p, stop)), null));
    }

    /** A moment later, so that it takes the place of what the queue itself says. */
    private static void say(String text, Run run) {
        if (run == null) Work.later(300, () -> Say.it(text));
        else if (run.stayed > 0 || run.done == 0) Work.later(300, () -> Say.it(text, "Show", () -> Deck.open(new RunScreen(run.id))));
        else Work.later(300, () -> Say.it(text, "Undo", () -> undo(run)));
    }

    // What happens by itself. Without names of files, because it may show above the lock of the app

    /** A rule has run in the background. */
    static void ran(Run run) {
        Work.main(() -> {
            if (!Deck.shows() || !PREFS.is(TELL, true)) return;
            PREFS.put(TOLD, run.end);
            Say.it("“" + run.name + "”: " + Words.done(run), "Show", () -> Deck.open(new RunScreen(run.id)));
        });
    }

    /** The app shows again: what the rules have done in the meantime. */
    static void tell() {
        if (!PREFS.is(TELL, true)) return;
        long now = System.currentTimeMillis(), last = PREFS.number(TOLD, 0), told = Math.min(last, now);
        // The clock was ahead at that time. Runs from then are old news as well.
        if (last > now) PREFS.put(TOLD, now);
        Work.run(stop -> {
            List<Run> all = new ArrayList<>();
            for (Run r : STORE.log.runs()) if (!r.byHand && r.end > told && r.end <= now) all.add(r);
            return all;
        }, all -> {
            String sum = Words.sum(all);
            if (sum.isEmpty()) return;
            PREFS.put(TOLD, all.stream().mapToLong(r -> r.end).max().getAsLong());
            Say.it("Rules, while you were away: " + sum + ".", "Show", () -> {
                if (all.size() == 1) Deck.open(new RunScreen(all.get(0).id));
                else Deck.openTool(RulesPart.TOOL);
            });
        }, e -> { });
    }
}
