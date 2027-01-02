package dev.thorfiles.rules;

import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

import dev.thorfiles.app.Deck;
import dev.thorfiles.app.Screen;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.rules.Run.Entry;
import dev.thorfiles.rules.Run.Entry.State;
import dev.thorfiles.ui.Btn;
import dev.thorfiles.ui.Hints;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.ui.Kit;
import dev.thorfiles.ui.Menu;
import dev.thorfiles.ui.Press;
import dev.thorfiles.ui.Row;
import dev.thorfiles.ui.Say;
import dev.thorfiles.ui.Texts;
import dev.thorfiles.ui.Type;
import dev.thorfiles.ui.Work;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** What a rule did at one time, file by file, and the way back. */
final class RunScreen extends Screen {
    /** Everything that it shows, read in one go in the background. */
    private static final class Now {
        /** Null if it isn't in the log any more. */
        final Run run;
        /** Null if somebody has deleted it since then. */
        final Rule rule;

        Now(String id) throws IOException {
            run = Rules.STORE.log.read(id);
            rule = run == null ? null : Rules.STORE.rule(run.rule);
        }

        boolean same(Now n) {
            return run == null ? n.run == null : n.run != null && run.write().equals(n.run.write()) && (rule == null) == (n.rule == null);
        }
    }

    private final String id;
    private final Runnable watch = () -> Work.main(this::look);
    private Now now;
    private boolean looking, more, narrow, files;
    private FrameLayout left, right;
    private Btn undo;

    RunScreen(String id) {
        this.id = id;
        Rules.STORE.watch(watch);
        look();
    }

    @Override
    protected String title() {
        return now == null || now.run == null ? "Rules" : now.run.name;
    }

    @Override
    protected void closed() {
        Rules.STORE.unwatch(watch);
    }

    private void look() {
        more = looking;
        if (looking) return;
        looking = true;
        Work.run(stop -> new Now(id), n -> {
            looking = false;
            boolean same = now != null && now.same(n);
            now = n;
            if (!same) again();
            if (more) look();
        }, e -> {
            looking = false;
            Say.failed(e);
        });
    }

    @Override
    protected void attach(ViewGroup top, ViewGroup bottom) {
        Kit k = Kit.of(top), p = k.pane(true);
        narrow = Halves.narrow(top, bottom);
        left = new FrameLayout(k.context);
        right = new FrameLayout(k.context);
        undo = null;
        View first = narrow ? Halves.of(k, title(), left, k.button(Icons.LIST, "Files", () -> turn(true))) : Halves.of(k, title(), left);
        View second = narrow ? Halves.of(p, "Files", right, p.button(Icons.RULES, "Result", () -> turn(false))) : Halves.of(p, "Files", right);
        Halves.fill(top, bottom, first, second, files);
        if (now == null) return;
        if (now.run == null) {
            Kit.fill(left, k.scroll(k.empty(Icons.CLOCK, "It isn't in the log any more", "The log keeps the last 200 runs, and you can clear it in the settings.", null)));
            return;
        }
        Kit.fill(left, k.scroll(result(k)));
        Kit.fill(right, new Files(p).list());
    }

    @Override
    protected void detach() {
        left = right = null;
        undo = null;
    }

    private void turn(boolean toFiles) {
        files = toFiles;
        again();
    }

    private View result(Kit k) {
        Run r = now.run;
        LinearLayout l = k.pad(k.column(k.row(Rules.icon(r.act), Words.done(r), Texts.exactly(r.start) + "\n" + (r.byHand ? "You started it yourself." : "It ran automatically."))), 6, 10);
        if (!r.why.isEmpty()) l.addView(k.pad(k.text(Type.BODY, r.why, k.look.warn), 14, 8));
        boolean there = r.done > r.back;
        if (there) {
            undo = k.mainButton(Icons.UNDO, "Take it back", () -> Rules.undo(r));
            l.addView(k.pad(k.column(k.flow(undo)), 14, 8));
        }
        if (now.rule != null) {
            l.addView(k.link(Icons.RULES, "Open the rule", Words.action(now.rule), () -> Deck.open(new RuleScreen(now.rule, true, false))));
            String at = there ? now.rule.target() : now.rule.from;
            if (!at.isEmpty()) l.addView(k.link(Icons.FOLDER, "Show the folder", Words.place(at), () -> Work.run(stop -> Spot.parse(at), Deck::show, Say::failed)));
        }
        return l;
    }

    private final class Files extends Groups<Entry> {
        private final FileSource from, to;

        Files(Kit k) {
            super(k);
            // A rule has two places, so all files of a run have the same ones.
            from = now.run.entries.isEmpty() ? null : source(now.run.entries.get(0).from);
            to = now.run.entries.isEmpty() ? null : source(now.run.entries.get(0).to);
            List<Entry> lost = new ArrayList<>(), stayed = new ArrayList<>(), done = new ArrayList<>(), back = new ArrayList<>();
            for (Entry e : now.run.entries) (e.state == State.ON_ITS_WAY ? lost : e.state == State.STAYED ? stayed : e.state == State.DONE ? done : back).add(e);
            add("On their way when it ended", lost);
            add("Stayed", stayed);
            add(now.run.act == Rule.Act.COPY ? "Copied" : now.run.act == Rule.Act.SORT ? "Sorted" : "Moved", done);
            add(now.run.act == Rule.Act.COPY ? "Copies in the trash" : "Back again", back);
        }

        @Override
        void show(Row r, Entry e) {
            boolean warn = !e.why.isEmpty();
            show(r, item(e), warn ? e.why : e.isOlderBack() ? "The copy from before is back" : e.state == State.BACK && now.run.act != Rule.Act.COPY ? "In " + Words.up(e.from)
                    : "→ " + Words.up(e.to) + (e.replaces() ? ", in place of the copy from before" : ""), warn);
        }

        @Override
        FileItem item(Entry e) {
            return FileItem.file(Saved.path(at(e)), e.size, e.modified);
        }

        @Override
        FileSource source(Entry e) {
            return e.state == State.DONE ? to : from;
        }

        /** A file that was moved lies at its target, and after an undo where it came from. The original of a copy never went away. */
        private String at(Entry e) {
            return e.state == State.DONE ? e.to : e.from;
        }

        @Override
        void open(Entry e) {
            Menu m = new Menu(Saved.name(e.from)).note(Texts.size(e.size)).icon(Rules.icon(now.run.act), 0);
            m.head("From").view(k -> k.row(null, Words.up(e.from), null)).head("To").view(k -> k.row(null, Words.up(e.to), null));
            if (!Saved.name(e.to).equals(Saved.name(e.from))) m.head("Under the name").view(k -> k.row(null, Saved.name(e.to), null));
            if (!e.why.isEmpty()) m.head("Why").view(k -> k.row(null, e.why, null));
            m.line().add(Icons.FOLDER, "Show in its folder", () -> Rules.show(at(e))).show();
        }
    }

    @Override
    protected boolean press(Press p) {
        if (narrow && Halves.turns(p)) {
            turn(!files);
            return true;
        }
        if (!p.is(Press.Key.X) || undo == null) return false;
        Rules.undo(now.run);
        return true;
    }

    @Override
    protected boolean back() {
        if (!narrow || !files) return true;
        turn(false);
        return false;
    }

    @Override
    protected View first(boolean second) {
        return second ? null : undo;
    }

    @Override
    protected List<Hints.Hint> hints(boolean second) {
        if (second) return new ArrayList<>();
        List<Hints.Hint> all = Hints.of("B", "Back");
        if (undo != null) all.addAll(0, Hints.of("X", "Take it back"));
        if (narrow) all.addAll(Hints.of("R1", files ? "Result" : "Files"));
        return all;
    }
}
