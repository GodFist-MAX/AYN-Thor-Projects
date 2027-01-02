package dev.thorfiles.ops.screens;

import android.graphics.Paint;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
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
import dev.thorfiles.ui.PadView;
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

    private static final String INTERRUPTED = "Interrupted. Nothing is lost";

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
        clear = b.flatButton(null, "Clear", this::clear);
        clear.setContentDescription("Clear the list");
        TextView title = b.text(Type.TITLE, "Tasks");
        bar = b.flow();
        b.pad(bar, 12, 8);
        place = k.column();
        LinearLayout below = b.column(b.pad(b.line(b.grow(title), clear), 14, 6), b.growDown(list));
        top.setBackgroundColor(k.look.ground);
        if (bottom != null) {
            bottom.setBackgroundColor(b.look.ground);
            below.addView(bar);
            Kit.fill(top, place);
            Kit.fill(bottom, below);
        } else {
            LinearLayout l = new LinearLayout(k.context);
            l.addView(below, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 10));
            l.addView(place, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 11));
            // The buttons have the whole width, so that they don't take the room from the list.
            Kit.fill(top, k.column(k.growDown(l), bar));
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
            int at = detail != null && detail.job == j ? detail.scroll.getScrollY() : 0;
            detail = new Detail(Kit.of(place), j);
            place.removeAllViews();
            place.addView(detail.view, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            detail.update();
            ScrollView scroll = detail.scroll;
            if (at > 0) scroll.post(() -> scroll.scrollTo(0, at));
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
        String part = p.part < 0 ? "" : percent(p.part);
        switch (j.state()) {
            case QUEUED: return "Waits for an earlier task with the same files";
            case COUNTING: return p.allItems == 0 ? "Counting" : "Counting: " + Texts.count(p.allItems, "item", "items");
            case ASKING: return "Needs an answer";
            case WAITING: return "Waits for its turn";
            case RUNNING: return (part.isEmpty() ? "Running" : part) + (p.secondsLeft < 0 ? "" : " · " + Texts.about(p.secondsLeft * 1000) + " left");
            case PAUSED: return part.isEmpty() ? "Paused" : "Paused at " + part;
            case OFFLINE: return "A place is gone. Waits for it";
            case INTERRUPTED: return INTERRUPTED;
            default:
                String s = Texts.when(j.ended());
                if (j.state() == Job.State.STOPPED) s = "Stopped · " + s;
                if (j.undone()) return s + " · undone";
                if (j.failed() > 0) return s + " · " + Texts.count(j.failed(), "problem", "problems") + (j.retried() ? ", tried again" : "");
                return j.notes() > 0 ? s + " · " + Texts.count(j.notes(), "note", "notes") : s;
        }
    }

    /** Only what is really over is 100 %. */
    private static String percent(double part) {
        return Math.round(Math.floor(part * 100)) + "%";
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
            if (kind == 0) return Looks.headHeight(k);
            // Where this doesn't fit into one line, there is room for two.
            Paint note = Type.NOTE.paint(k.context, 0);
            boolean narrow = note.measureText(INTERRUPTED) > width - k.dp(12 + 40 + 12 + 14);
            return Row.height(k, false) + k.dp(6) + (narrow ? Math.round(Type.NOTE.size(k.context) * 1.3f) : 0);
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
        /** More problems than these are only counted. */
        private static final int ROWS = 100;
        private final Kit k;
        private final Job job;
        final View view;
        private final ScrollView scroll;
        /** With both displays, there is room for a ring. With one, a line and a bar say the same. */
        private final Ring ring;
        private final TextView state;
        private final Bar stateBar;
        private final Graph graph;
        private final View[] numbers = new View[4];
        private final TextView[] values = new TextView[4], names = new TextView[4];
        private final LongText title, file;
        private final Bar fileBar;

        Detail(Kit k, Job j) {
            this.k = k;
            job = j;
            boolean wide = Deck.onBoth(), large = wide ? Looks.large(k) : Looks.scale(k) > 1.05f, runs = !j.state().ended() && j.state() != Job.State.INTERRUPTED;
            ring = wide ? new Ring(k) : null;
            state = wide ? null : k.text(Type.TITLE, "");
            stateBar = wide ? null : k.bar(0);
            title = new LongText(k, Type.TITLE, large ? 2 : 3, k.look.text);
            graph = runs && wide ? new Graph(k) : null;
            file = runs ? new LongText(k, Type.BODY, large ? 1 : 2, k.look.text).steady() : null;
            fileBar = runs ? k.bar(0) : null;

            int space = large && !wide ? 8 : 16;
            LinearLayout l = k.column(), now = k.column();
            if (!wide) {
                l.addView(state);
                l.addView(k.gap(8));
                l.addView(stateBar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, k.dp(8)));
                l.addView(k.gap(space));
            }
            l.addView(title);
            if (graph != null) {
                now.addView(k.growDown(graph));
                now.addView(k.gap(14));
            }
            if (runs) {
                now.addView(fileBar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, k.dp(6)));
                now.addView(k.gap(8));
                now.addView(file);
            } else {
                now.addView(k.text(Type.BODY, after(), k.look.dim));
            }
            if (graph != null) k.growDown(now);
            // One display hasn't room for all of it, so what counts comes first.
            View numbers = numbers(wide), way = way(), problems = problems();
            View[] order = wide ? new View[] {way, numbers, now, problems} : problems != null ? new View[] {now, problems, numbers, way} : new View[] {numbers, now, way};
            for (View v : order) {
                if (v == null) continue;
                l.addView(k.gap(v == way ? 6 : v == problems ? 8 : space));
                if (v.getLayoutParams() == null) v.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                l.addView(v);
            }
            l.setPadding(k.dp(wide ? 18 : 16), k.dp(wide ? 26 : 10), k.dp(wide ? 28 : 16), k.dp(wide ? 20 : 8));
            scroll = k.scroll(l);
            if (!wide) {
                view = scroll;
                return;
            }
            LinearLayout both = new LinearLayout(k.context);
            LinearLayout.LayoutParams round = new LinearLayout.LayoutParams(k.dp(216), k.dp(216));
            round.setMargins(k.dp(28), k.dp(26), k.dp(14), 0);
            both.addView(ring, round);
            both.addView(scroll, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1));
            view = both;
        }

        /** In one row or in two. Where there is no room for that, each number has a line of its own, with its name behind it. */
        private View numbers(boolean wide) {
            Paint paint = Type.TITLE.paint(k.context, 0);
            // The list beside it has the other 10 of 21 parts, and there are 16 dp at each side.
            int half = (k.dp(k.context.getResources().getConfiguration().screenWidthDp) * 11 / 21 - k.dp(32 + 8)) / 2;
            boolean lines = !wide && paint.measureText("88 seconds") > half;
            int least = wide ? (int) Math.ceil(paint.measureText("888.8 MB")) + k.dp(12) : half;
            ViewGroup all = lines ? k.column() : k.flow();
            for (int i = 0; i < values.length; i++) {
                values[i] = k.text(lines ? Type.BODY : Type.TITLE, "");
                names[i] = k.text(lines ? Type.BODY : Type.NOTE, "", k.look.dim);
                numbers[i] = lines ? k.line(values[i], k.gap(6), names[i]) : k.column(values[i], names[i]);
                if (!lines) {
                    names[i].setPadding(0, k.dp(2), 0, 0);
                    numbers[i].setMinimumWidth(least);
                }
                all.addView(numbers[i]);
            }
            return all;
        }

        /** Null without any. */
        private View problems() {
            List<Problem> some = job.problems();
            if (some.isEmpty()) return null;
            LinearLayout l = k.column();
            int shown = Math.min(ROWS, some.size());
            for (int i = 0; i < shown; i++) l.addView(new ProblemRow(k, some.get(i)));
            int more = job.failed() + job.notes() - shown;
            if (more > 0) l.addView(k.pad(k.text(Type.NOTE, "And " + Texts.number(more) + " more", k.look.dim), 12, 10));
            // Rows bring room of their own at their sides.
            LinearLayout.LayoutParams at = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            at.setMargins(-k.dp(12), 0, -k.dp(12), 0);
            l.setLayoutParams(at);
            return l;
        }

        /** From where to where. */
        private View way() {
            String from = job.fromSource() == null || job.first() == null || FilePath.parent(job.first()) == null ? null : Phrases.place(job.fromSource(), FilePath.parent(job.first()));
            String to = job.toFolder() == null ? null : Phrases.place(job.toSource(), job.toFolder());
            String s = job.secret() ? "With a private place, so nothing of it is written down" : from != null && to != null && !from.equals(to) ? from + "  →  " + to : from != null ? "In " + from : to != null ? "In " + to : "";
            return new LongText(k, Type.BODY, 2, k.look.dim).set(s);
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
            title.set(Phrases.title(job));
            Job.State s = job.state();
            Icon icon = s == Job.State.ASKING ? Icons.HELP : s == Job.State.PAUSED ? Icons.PAUSE : s == Job.State.OFFLINE ? Icons.PLUG : s == Job.State.INTERRUPTED ? Icons.WARNING
                    : s == Job.State.STOPPED ? Icons.STOP : !s.ended() ? null : job.failed() > 0 ? Icons.WARNING : Icons.CHECK;
            boolean works = s == Job.State.RUNNING || s == Job.State.COUNTING;
            double part = s == Job.State.DONE && job.failed() == 0 ? 1 : s == Job.State.COUNTING || p.allItems == 0 ? -1 : p.part;
            if (ring != null) ring.set(part, works, ink(k, job), icon, word(s, p));
            else state(part, works, s.ended() ? "" : part < 0 ? "" : percent(part), word(s, p));
            List<String> now = new ArrayList<>();
            if (s.ended() || s == Job.State.INTERRUPTED) {
                int items = p.allItems == 0 ? job.count() : p.allItems;
                Collections.addAll(now, Texts.number(items), items == 1 ? "item" : "items");
                if (p.allBytes > 0) Collections.addAll(now, Texts.size(p.allBytes), "in all");
                Collections.addAll(now, Texts.when(job.created()), "begun");
                if (job.ended() > 0) Collections.addAll(now, Texts.length(Math.max(1000, job.ended() - job.created())), "until the end");
                show(now);
                return;
            }
            boolean counting = s == Job.State.COUNTING;
            Collections.addAll(now, counting ? Texts.number(p.allItems) : Texts.number(p.items) + " of " + Texts.number(p.allItems), "items");
            if (p.allBytes > 0) Collections.addAll(now, Texts.size(counting ? p.allBytes : p.bytes), counting ? "found so far" : "of " + Texts.size(p.allBytes));
            if (p.bytesPerSecond > 0 && works) Collections.addAll(now, Texts.size((long) p.bytesPerSecond), "a second");
            if (p.secondsLeft >= 0 && works) Collections.addAll(now, Texts.about(p.secondsLeft * 1000), "left");
            show(now);
            if (graph != null) graph.set(board.speeds(job));
            boolean current = works && p.current != null && !counting;
            file.set(!current ? "" : (p.phase == Progress.Phase.CHECKING ? "Comparing “" : "“") + (p.current.startsWith("/") ? FilePath.name(p.current) : p.current) + "”");
            fileBar.setVisibility(current && p.currentSize > 0 ? View.VISIBLE : View.INVISIBLE);
            if (p.currentSize > 0) fileBar.set(Math.min(1, (double) p.currentBytes / p.currentSize));
        }

        private void state(double part, boolean works, String percent, String word) {
            String all = percent.isEmpty() ? word : word.isEmpty() ? percent : percent + " · " + word;
            state.setText(all.isEmpty() ? "" : Character.toUpperCase(all.charAt(0)) + all.substring(1));
            state.setTextColor(ink(k, job));
            // Without an end in sight, the light in the bar only runs while something happens.
            stateBar.color(ink(k, job)).set(part < 0 && !works ? 0 : part);
        }

        /** Values, each with its name after it. */
        private void show(List<String> all) {
            for (int i = 0; i < values.length; i++) {
                boolean there = 2 * i < all.size();
                numbers[i].setVisibility(there ? View.VISIBLE : View.GONE);
                if (!there) continue;
                values[i].setText(all.get(2 * i));
                names[i].setText(all.get(2 * i + 1));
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

    /** What didn't work out with one item, or is worth knowing about it. */
    private static final class ProblemRow extends Row implements PadView {
        ProblemRow(Kit k, Problem p) {
            super(k);
            String name = p.path == null ? "The whole task" : FilePath.name(p.path);
            Icon icon = p.why.note() ? Icons.INFO : Icons.WARNING;
            icon(icon, p.why.note() ? k.accent : k.look.warn).title(name).note(Phrases.why(p)).run(() -> {
                Ask a = new Ask(name).icon(icon).text(Phrases.why(p));
                if (p.path != null) a.mono(p.path);
                if (p.to != null) a.text("It should have gone to:").mono(p.to);
                a.cancel("Close").show();
            });
        }

        @Override
        public boolean press(Press p) {
            return false;
        }

        @Override
        public String hint() {
            return "Read it all";
        }
    }
}
