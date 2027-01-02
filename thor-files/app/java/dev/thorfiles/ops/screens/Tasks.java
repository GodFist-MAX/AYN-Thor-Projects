package dev.thorfiles.ops.screens;

import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import dev.thorfiles.app.Deck;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.Sources;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.ops.Job;
import dev.thorfiles.ops.Ops;
import dev.thorfiles.ops.Phrases;
import dev.thorfiles.ops.Problem;
import dev.thorfiles.ops.Progress;
import dev.thorfiles.ui.Ask;
import dev.thorfiles.ui.Bar;
import dev.thorfiles.ui.Btn;
import dev.thorfiles.ui.Flow;
import dev.thorfiles.ui.Hints;
import dev.thorfiles.ui.Icon;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.ui.Kit;
import dev.thorfiles.ui.Lines;
import dev.thorfiles.ui.Menu;
import dev.thorfiles.ui.Press;
import dev.thorfiles.ui.Row;
import dev.thorfiles.ui.Say;
import dev.thorfiles.ui.Texts;
import dev.thorfiles.ui.Type;

import java.io.Closeable;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Every job: how far it is, what it wants to know, what came of it, and the way back. */
final class Tasks extends LowScreen {
    static final String ID = "ops.jobs";
    private static Tasks shown;
    /** The job that the next one of these shows first. */
    private static long wanted;

    private final Board board;
    private final Ops ops;
    /** Headings and jobs. */
    private final List<Object> lines = new ArrayList<>();
    private long chosen;
    private boolean covered;
    private Lines list;
    private Flow bar;
    private Btn clear;
    private ViewGroup place;
    private Detail detail;
    private Closeable watching;
    private String barFor = "";

    Tasks(Board board) {
        this.board = board;
        ops = board.ops();
        chosen = wanted;
        wanted = 0;
    }

    /** Opens the list at this job, or at the newest one with null. */
    static void open(Job j) {
        if (shown != null && shown.isOpen()) shown.close();
        wanted = j == null ? 0 : j.id;
        Deck.openTool(ID);
    }

    /** Whether the user is looking at the jobs here. */
    static boolean shows() {
        return shown != null && shown.isOpen() && !shown.covered && Deck.shows();
    }

    @Override
    protected String title() {
        return "Tasks";
    }

    @Override
    protected void attach(ViewGroup top, ViewGroup bottom) {
        shown = this;
        Kit k = Kit.of(top), b = bottom == null ? k : Kit.of(bottom);
        list = new Lines(b, new Rows(b));
        list.onRow(i -> {
            if (i < 0 || i >= lines.size() || !(lines.get(i) instanceof Job)) return;
            chosen = ((Job) lines.get(i)).id;
            look();
        });
        clear = b.flatButton(Icons.CLOSE, "Clear the list", this::clear);
        TextView title = b.text(Type.TITLE, "Tasks");
        bar = b.flow();
        b.pad(bar, 12, 8);
        place = k.column();
        LinearLayout below = b.column(b.pad(b.line(b.grow(title), clear), 14, 6), b.growDown(list), bar);
        top.setBackgroundColor(k.look.ground);
        if (bottom != null) {
            bottom.setBackgroundColor(b.look.ground);
            Kit.fill(top, place);
            Kit.fill(bottom, below);
        } else {
            LinearLayout l = new LinearLayout(k.context);
            l.addView(below, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 10));
            l.addView(place, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 11));
            Kit.fill(top, l);
        }
        detail = null;
        barFor = "";
        down(below);
        watching = board.watch(this::look);
        look();
        for (int i = 0; i < lines.size(); i++) if (lines.get(i) instanceof Job && ((Job) lines.get(i)).id == chosen) list.row(i);
    }

    @Override
    protected void detach() {
        try {
            watching.close();
        } catch (IOException e) {
            // It only stops listening.
        }
    }

    @Override
    protected void closed() {
        super.closed();
        if (shown == this) shown = null;
        board.look();
    }

    @Override
    protected void covered(boolean now) {
        covered = now;
        board.look();
    }

    @Override
    protected String save() {
        return "";
    }

    // What there is.

    private void look() {
        List<Job> now = new ArrayList<>(), before = new ArrayList<>(), all = new ArrayList<>();
        for (Job j : ops.jobs()) {
            if (j.quiet()) continue;
            all.add(j);
            if (j.state().ended()) before.add(j);
            else now.add(j);
        }
        board.seen(now);
        List<Object> fresh = new ArrayList<>();
        if (!now.isEmpty()) fresh.add("Now");
        fresh.addAll(now);
        if (!before.isEmpty()) fresh.add(now.isEmpty() ? "The last ones" : "Before");
        fresh.addAll(before);
        boolean same = fresh.equals(lines);
        lines.clear();
        lines.addAll(fresh);
        if (same) list.bindAgain();
        else list.changed();
        clear.setVisibility(before.isEmpty() ? View.GONE : View.VISIBLE);

        Job j = ops.job(chosen);
        if (j == null && !all.isEmpty()) {
            j = all.get(0);
            chosen = j.id;
        }
        show(j);
    }

    private Job job() {
        return ops.job(chosen);
    }

    private void show(Job j) {
        String state = j == null ? "none" : j.id + " " + j.state() + j.canUndo() + j.canRetry() + j.undone() + j.failed() + " " + j.notes();
        if (state.equals(barFor)) {
            if (detail != null) detail.update();
            return;
        }
        barFor = state;
        Kit k = Kit.of(bar);
        bar.removeAllViews();
        if (j == null) {
            detail = null;
            place.removeAllViews();
            place.addView(Kit.of(place).empty(Icons.CHECK, "Nothing to do", "What you copy, move, rename or delete shows up here while it runs, and can be undone afterwards.", null),
                    new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        } else {
            for (Deed d : deeds(j)) bar.addView(d.main ? k.mainButton(d.icon, d.label, d.run) : k.button(d.icon, d.label, d.run));
            detail = new Detail(Kit.of(place), j);
            place.removeAllViews();
            place.addView(detail.view, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            detail.update();
        }
        bar.setVisibility(bar.getChildCount() == 0 ? View.GONE : View.VISIBLE);
        changed();
    }

    private void clear() {
        new Ask("Clear the list?").icon(Icons.CLOSE).text("What these tasks have done stays as it is, but it can't be undone any more. What is in the trash stays there.")
                .main("Clear it", () -> {
                    for (Job j : ops.jobs()) if (!j.quiet() && j.state().ended()) ops.forget(j);
                }).cancel("Cancel").show();
    }

    // What can be done with a job.

    private static final class Deed {
        final Icon icon;
        final String label;
        final boolean main;
        final Runnable run;

        Deed(Icon icon, String label, boolean main, Runnable run) {
            this.icon = icon;
            this.label = label;
            this.main = main;
            this.run = run;
        }
    }

    private List<Deed> deeds(Job j) {
        List<Deed> all = new ArrayList<>();
        Job.State s = j.state();
        if (j.question() != null) all.add(new Deed(Icons.HELP, "Answer", true, () -> board.show(j, j.question())));
        if (s.active()) {
            if (s == Job.State.PAUSED) all.add(new Deed(Icons.PLAY, "Go on", true, j::resume));
            else if (s != Job.State.ASKING) all.add(new Deed(Icons.PAUSE, "Pause", false, j::pause));
            if (s == Job.State.WAITING) all.add(new Deed(Icons.PLAY, "Start it now", false, j::startNow));
            if (s == Job.State.OFFLINE) all.add(new Deed(Icons.REFRESH, "Look again", true, j::retryNow));
            all.add(new Deed(Icons.STOP, "Stop", false, j::stop));
            return all;
        }
        if (j.canGoOn()) all.add(new Deed(Icons.PLAY, "Go on", true, () -> ops.goOn(j)));
        if (j.canRetry()) all.add(new Deed(Icons.REFRESH, "Try again", true, () -> retry(j)));
        if (j.canUndo()) all.add(new Deed(j.kind == Job.Kind.UNDO && !j.redo() ? Icons.REDO : Icons.UNDO, j.kind == Job.Kind.UNDO && !j.redo() ? "Redo" : "Undo", false, () -> undo(j)));
        if (s == Job.State.INTERRUPTED) all.add(new Deed(Icons.CHECK, "Leave it so", false, () -> ops.leaveIt(j)));
        if (j.of() == Job.Kind.TRASH && !j.secret()) all.add(new Deed(Icons.TRASH, "Open the trash", false, () -> Deck.openTool(Bin.ID)));
        else if (folder(j) != null) all.add(new Deed(Icons.FOLDER_LINES, "Show the folder", false, () -> show(j.toSource() != null ? j.toSource() : j.fromSource(), folder(j))));
        return all;
    }

    private void undo(Job j) {
        Job u = ops.undo(j);
        if (u != null) chosen = u.id;
    }

    private void retry(Job j) {
        Job r = ops.retry(j);
        if (r != null) chosen = r.id;
    }

    /** Where the files of the job are now, as far as that is one folder. */
    private static String folder(Job j) {
        if (j.kind == Job.Kind.WORK || j.kind == Job.Kind.DELETE) return null;
        return j.toFolder() != null ? j.toFolder() : j.first() == null ? null : FilePath.parent(j.first());
    }

    private void show(String source, String folder) {
        try {
            Deck.show(new Spot(Sources.get(source), folder));
            close();
        } catch (IOException e) {
            Say.failed(e);
        }
    }

    private void menu(Job j) {
        Menu m = new Menu(Phrases.title(j)).icon(Looks.icon(j), 0);
        for (Deed d : deeds(j)) m.add(d.icon, d.label, d.run);
        if (!j.state().active()) m.line().add(Icons.CLOSE, j.canUndo() ? "Take it off the list (no undo then)" : "Take it off the list", () -> ops.forget(j));
        m.show();
    }

    // The controller.

    @Override
    protected boolean press(Press p) {
        Job j = job();
        if (j == null) return false;
        if (p.is(Press.Key.X)) {
            List<Deed> all = deeds(j);
            if (!all.isEmpty()) all.get(0).run.run();
            return true;
        }
        if (p.is(Press.Key.Y)) {
            menu(j);
            return true;
        }
        return false;
    }

    @Override
    protected List<Hints.Hint> hints(boolean second) {
        Job j = job();
        if (j == null || second) return second ? Collections.emptyList() : Hints.of("B", "Back");
        List<Deed> all = deeds(j);
        List<Hints.Hint> h = new ArrayList<>(Hints.of("B", "Back"));
        if (!all.isEmpty()) h.addAll(Hints.of("X", all.get(0).label));
        h.addAll(Hints.of("Y", "Menu"));
        return h;
    }

    // The list.

    private static String state(Job j) {
        if (j.stopping()) return "Stopping";
        Progress.Now p = j.progress();
        String part = p.part < 0 ? "" : Math.round(Math.floor(p.part * 100)) + "%";
        switch (j.state()) {
            case QUEUED: return "Waits for an earlier task with the same files";
            case COUNTING: return p.allItems == 0 ? "Counting" : "Counting: " + Texts.count(p.allItems, "item", "items");
            case ASKING: return "Needs an answer";
            case WAITING: return "Waits for its turn";
            case RUNNING: return (part.isEmpty() ? "Running" : part) + (p.secondsLeft < 0 ? "" : " · " + Texts.about(p.secondsLeft * 1000) + " left");
            case PAUSED: return part.isEmpty() ? "Paused" : "Paused at " + part;
            case OFFLINE: return "A place is gone. Waits for it";
            case INTERRUPTED: return "Interrupted. Nothing is lost";
            default:
                String s = Texts.when(j.ended());
                if (j.state() == Job.State.STOPPED) s = "Stopped · " + s;
                if (j.undone()) return s + " · undone";
                if (j.failed() > 0) return s + " · " + Texts.count(j.failed(), "problem", "problems") + (j.retried() ? ", tried again" : "");
                return j.notes() > 0 ? s + " · " + Texts.count(j.notes(), "note", "notes") : s;
        }
    }

    private static int ink(Kit k, Job j) {
        switch (j.state()) {
            case ASKING: case OFFLINE: case INTERRUPTED: return k.look.warn;
            case FAILED: return j.retried() ? k.look.dim : k.look.bad;
            case DONE: case STOPPED: return j.undone() || j.retried() ? k.look.dim : j.failed() > 0 ? k.look.warn : k.look.good;
            default: return k.accent;
        }
    }

    private final class Rows extends Lines.Adapter {
        private final Kit k;

        Rows(Kit k) {
            this.k = k;
        }

        @Override
        public int count() {
            return lines.size();
        }

        @Override
        public int kind(int i) {
            return lines.get(i) instanceof Job ? 1 : 0;
        }

        @Override
        public int height(int kind, int width) {
            return kind == 0 ? k.dp(38) : Row.height(k, false) + k.dp(6);
        }

        @Override
        public boolean takesFocus(int i) {
            return kind(i) == 1;
        }

        @Override
        public View make(Kit kit, int kind) {
            return kind == 0 ? k.head("") : new JobRow(k);
        }

        @Override
        public Object id(int i) {
            return lines.get(i) instanceof Job ? ((Job) lines.get(i)).id : lines.get(i);
        }

        @Override
        public void bind(View v, int i) {
            if (kind(i) == 0) {
                ((TextView) v).setText((String) lines.get(i));
                return;
            }
            Job j = (Job) lines.get(i);
            JobRow r = (JobRow) v;
            r.icon(Looks.icon(j), ink(k, j)).title(Phrases.title(j)).note(state(j)).noteInk(j.state() == Job.State.ASKING || j.state() == Job.State.INTERRUPTED ? k.look.warn : 0);
            r.chosen(j.id == chosen);
            r.done(j.state().active() && j.state() != Job.State.COUNTING ? j.progress().part : -1);
        }

        @Override
        public void click(int i) {
            Job j = (Job) lines.get(i);
            boolean again = chosen == j.id;
            chosen = j.id;
            look();
            if (j.question() != null) board.show(j, j.question());
            else if (again) menu(j);
        }

        @Override
        public void hold(int i) {
            menu((Job) lines.get(i));
        }

        @Override
        public String hint(int i) {
            return ((Job) lines.get(i)).question() != null ? "Answer" : "Menu";
        }
    }

    // One of them.

    private final class Detail {
        private final Kit k;
        private final Job job;
        final View view;
        private final Ring ring;
        private final Graph graph;
        private final TextView[] values = new TextView[4], names = new TextView[4];
        private final TextView title, file;
        private final Bar fileBar;

        Detail(Kit k, Job j) {
            this.k = k;
            job = j;
            ring = new Ring(k);
            graph = new Graph(k);
            title = k.text(Type.TITLE, "");
            title.setMaxLines(3);
            file = k.text(Type.BODY, "");
            fileBar = k.bar(0);
            LinearLayout numbers = new LinearLayout(k.context);
            for (int i = 0; i < values.length; i++) {
                values[i] = k.text(Type.TITLE, "");
                names[i] = k.text(Type.NOTE, "", k.look.dim);
                numbers.addView(k.column(values[i], k.gap(2), names[i]), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            }
            boolean runs = !j.state().ended() && j.state() != Job.State.INTERRUPTED;
            LinearLayout right = k.column(title, k.gap(6), way(), k.gap(18), numbers, k.gap(16));
            if (runs) {
                right.addView(graph, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, k.dp(104)));
                right.addView(k.gap(14));
                right.addView(file);
                right.addView(k.gap(8));
                right.addView(fileBar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, k.dp(6)));
            } else {
                right.addView(k.text(Type.BODY, after(), k.look.dim));
            }
            List<Problem> problems = j.problems();
            if (!problems.isEmpty()) {
                right.addView(k.gap(8));
                right.addView(new Lines(k, new Problems(k, problems)), new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
            }
            boolean wide = Deck.onBoth();
            LinearLayout l = new LinearLayout(k.context);
            l.setOrientation(wide ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
            l.setGravity(wide ? Gravity.NO_GRAVITY : Gravity.CENTER_HORIZONTAL);
            k.pad(l, wide ? 28 : 16, wide ? 26 : 10);
            l.addView(ring, new LinearLayout.LayoutParams(k.dp(wide ? 216 : 150), k.dp(wide ? 216 : 150)));
            l.addView(k.gap(wide ? 32 : 10));
            l.addView(right, wide ? new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1) : new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
            view = l;
        }

        /** From where to where. */
        private View way() {
            String from = job.fromSource() == null || job.first() == null || FilePath.parent(job.first()) == null ? null : Phrases.place(job.fromSource(), FilePath.parent(job.first()));
            String to = job.toFolder() == null ? null : Phrases.place(job.toSource(), job.toFolder());
            String s = job.secret() ? "With a private place, so nothing of it is written down" : from != null && to != null && !from.equals(to) ? from + "  →  " + to : from != null ? "In " + from : to != null ? "In " + to : "";
            return k.text(Type.BODY, s, k.look.dim);
        }

        /** What is worth saying once it is over. */
        private String after() {
            if (job.state() == Job.State.INTERRUPTED) return "The app ended, or a place went away in the middle of it. Every file is whole: either where it was, or where it should go. It can go on from here.";
            if (job.undone()) return "It was taken back.";
            if (job.canUndo() && job.kind == Job.Kind.UNDO && !job.redo()) return "“Redo” does it again.";
            if (job.canUndo()) return job.failed() > 0 || job.state() == Job.State.STOPPED ? "What was done can be undone." : "All of it can be undone.";
            if (job.kind == Job.Kind.DELETE) return "What is gone for good can't come back.";
            if (job.kind == Job.Kind.WORK) return "";
            return job.state() == Job.State.FAILED ? "Nothing was changed." : "It can't be undone.";
        }

        void update() {
            Progress.Now p = job.progress();
            title.setText(Phrases.title(job));
            Job.State s = job.state();
            Icon icon = s == Job.State.ASKING ? Icons.HELP : s == Job.State.PAUSED ? Icons.PAUSE : s == Job.State.OFFLINE ? Icons.PLUG : s == Job.State.INTERRUPTED ? Icons.WARNING
                    : s == Job.State.STOPPED ? Icons.STOP : !s.ended() ? null : job.failed() > 0 ? Icons.WARNING : Icons.CHECK;
            boolean works = s == Job.State.RUNNING || s == Job.State.COUNTING;
            ring.set(s == Job.State.DONE && job.failed() == 0 ? 1 : s == Job.State.COUNTING || p.allItems == 0 ? -1 : p.part, works, ink(k, job), icon, word(s, p));
            List<String> now = new ArrayList<>();
            if (s.ended() || s == Job.State.INTERRUPTED) {
                int items = p.allItems == 0 ? job.count() : p.allItems;
                Collections.addAll(now, Texts.number(items), items == 1 ? "item" : "items");
                if (p.allBytes > 0) Collections.addAll(now, Texts.size(p.allBytes), "in all");
                Collections.addAll(now, Texts.when(job.created()), "begun");
                if (job.ended() > 0) Collections.addAll(now, Texts.length(Math.max(1000, job.ended() - job.created())), "until the end");
                numbers(now);
                return;
            }
            boolean counting = s == Job.State.COUNTING;
            Collections.addAll(now, counting ? Texts.number(p.allItems) : Texts.number(p.items) + " of " + Texts.number(p.allItems), "items");
            if (p.allBytes > 0) Collections.addAll(now, Texts.size(counting ? p.allBytes : p.bytes), counting ? "found so far" : "of " + Texts.size(p.allBytes));
            if (p.bytesPerSecond > 0 && works) Collections.addAll(now, Texts.size((long) p.bytesPerSecond), "a second");
            if (p.secondsLeft >= 0 && works) Collections.addAll(now, Texts.about(p.secondsLeft * 1000), "left");
            numbers(now);
            graph.set(board.speeds(job));
            boolean current = works && p.current != null && !counting;
            file.setText(!current ? "" : (p.phase == Progress.Phase.CHECKING ? "Comparing “" : "“") + (p.current.startsWith("/") ? FilePath.name(p.current) : p.current) + "”");
            fileBar.setVisibility(current && p.currentSize > 0 ? View.VISIBLE : View.INVISIBLE);
            if (p.currentSize > 0) fileBar.set(Math.min(1, (double) p.currentBytes / p.currentSize));
        }

        /** Values, each with its name after it. */
        private void numbers(List<String> all) {
            for (int i = 0; i < values.length; i++) {
                values[i].setText(2 * i < all.size() ? all.get(2 * i) : "");
                names[i].setText(2 * i < all.size() ? all.get(2 * i + 1) : "");
            }
        }

        private String word(Job.State s, Progress.Now p) {
            if (job.stopping()) return "stopping";
            switch (s) {
                case QUEUED: return "waits for an earlier task";
                case COUNTING: return "counting";
                case ASKING: return "needs an answer";
                case WAITING: return "waits for its turn";
                case RUNNING: return p.phase == Progress.Phase.CHECKING ? "checking the copies" : "";
                case PAUSED: return "paused";
                case OFFLINE: return "waits for a place that is gone";
                case INTERRUPTED: return "interrupted";
                case STOPPED: return "stopped";
                case FAILED: return "didn't work";
                default: return job.undone() ? "done and undone" : job.failed() > 0 ? "not everything worked" : "done";
            }
        }
    }

    private static final class Problems extends Lines.Adapter {
        private final Kit k;
        private final List<Problem> all;

        Problems(Kit k, List<Problem> all) {
            this.k = k;
            this.all = all;
        }

        @Override
        public int count() {
            return all.size();
        }

        @Override
        public int height(int kind, int width) {
            return Row.height(k, false);
        }

        @Override
        public View make(Kit kit, int kind) {
            return k.row(Icons.WARNING, "", null);
        }

        @Override
        public void bind(View v, int i) {
            Problem p = all.get(i);
            ((Row) v).icon(p.why.note() ? Icons.INFO : Icons.WARNING, p.why.note() ? k.accent : k.look.warn)
                    .title(p.path == null ? "The whole task" : FilePath.name(p.path)).note(Phrases.why(p));
        }

        @Override
        public void click(int i) {
            Problem p = all.get(i);
            Ask a = new Ask(p.path == null ? "The whole task" : FilePath.name(p.path)).icon(p.why.note() ? Icons.INFO : Icons.WARNING).text(Phrases.why(p));
            if (p.path != null) a.mono(p.path);
            if (p.to != null) a.text("It should have gone to:").mono(p.to);
            a.cancel("Close").show();
        }

        @Override
        public String hint(int i) {
            return "Read it all";
        }
    }
}
