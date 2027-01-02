package dev.thorfiles.rules;

import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

import dev.thorfiles.app.Deck;
import dev.thorfiles.app.Registry;
import dev.thorfiles.app.Screen;
import dev.thorfiles.app.Volumes;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.Kind;
import dev.thorfiles.fs.Sources;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.ui.Ask;
import dev.thorfiles.ui.Btn;
import dev.thorfiles.ui.Hints;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.ui.Kit;
import dev.thorfiles.ui.Lines;
import dev.thorfiles.ui.Menu;
import dev.thorfiles.ui.Press;
import dev.thorfiles.ui.Row;
import dev.thorfiles.ui.Say;
import dev.thorfiles.ui.Stage;
import dev.thorfiles.ui.Stages;
import dev.thorfiles.ui.Texts;
import dev.thorfiles.ui.Type;
import dev.thorfiles.ui.Work;

import java.io.IOException;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** All rules on one display, and what they did on the other. */
final class RulesScreen extends Screen {
    /** Everything that it shows, read in one go in the background. */
    private static final class Now {
        final List<Rule> rules = Rules.STORE.rules();
        final Map<String, Health> health = new HashMap<>();
        final List<Run> runs = Rules.STORE.log.runs();

        Now() throws IOException {
            for (Rule r : rules) health.put(r.id, Rules.STORE.health(r.id));
        }
    }

    private final Runnable watch = () -> Work.main(this::look);
    private Now now;
    private boolean looking, more, narrow, log;

    private final List<Line> lines = new ArrayList<>();
    private FrameLayout left, right;
    private LinearLayout column;
    private View off;
    private Lines runs;
    private Btn add;

    RulesScreen() {
        Rules.STORE.watch(watch);
        look();
    }

    @Override
    protected String title() {
        return "Rules";
    }

    @Override
    protected void closed() {
        Rules.STORE.unwatch(watch);
    }

    private void look() {
        more = looking;
        if (looking) return;
        looking = true;
        Work.run(stop -> new Now(), n -> {
            looking = false;
            boolean same = now != null && ids(now.rules).equals(ids(n.rules));
            now = n;
            if (left != null) {
                if (same) show();
                else rules();
                if (runs != null && !n.runs.isEmpty()) runs.changed();
                else log();
                changed();
            }
            if (more) look();
        }, e -> {
            looking = false;
            Say.failed(e);
        });
    }

    private static List<String> ids(List<Rule> rules) {
        List<String> all = new ArrayList<>();
        for (Rule r : rules) all.add(r.id);
        return all;
    }

    // Views

    @Override
    protected void attach(ViewGroup top, ViewGroup bottom) {
        Kit k = Kit.of(top);
        narrow = Halves.narrow(top, bottom);
        left = new FrameLayout(k.context);
        right = new FrameLayout(k.context);
        add = k.mainButton(Icons.PLUS, "New rule", this::add);
        View first = narrow ? Halves.of(k, "Rules", left, k.button(Icons.LIST, "What they did", () -> turn(true)), add) : Halves.of(k, "Rules", left, add);
        Kit p = k.pane(true);
        View second = narrow ? Halves.of(p, "What they did", right, p.button(Icons.RULES, "Rules", () -> turn(false))) : Halves.of(p, "What they did", right);
        Halves.fill(top, bottom, first, second, log);
        if (now == null) return;
        rules();
        log();
    }

    @Override
    protected void detach() {
        left = right = null;
        runs = null;
        lines.clear();
    }

    private void turn(boolean toLog) {
        log = toLog;
        again();
    }

    private void rules() {
        Kit k = Kit.of(left);
        Line had = focused();
        int at = lines.indexOf(had);
        lines.clear();
        // Without any rule, the button stands in the middle.
        add.setVisibility(now.rules.isEmpty() ? View.GONE : View.VISIBLE);
        if (now.rules.isEmpty()) {
            Kit.fill(left, k.scroll(k.empty(Icons.RULES, "No rules yet", "A rule sorts, copies or moves files by their type, size, name and age: at its time, or when you run it. "
                    + "Before that, it shows you every file that would go.", k.mainButton(Icons.PLUS, "New rule", this::add))));
            return;
        }
        off = k.pad(k.line(k.grow(k.text(Type.BODY, "No rule runs automatically now.", k.look.warn)), k.gap(12), k.button("Switch them on", () -> {
            Rules.PREFS.put(Rules.RUN, true);
            Timer.plan();
            show();
        }), k.gap(8)), 14, 6);
        column = k.pad(k.column(off), 6, 8);
        for (Rule r : now.rules) {
            Line l = new Line(k, r);
            lines.add(l);
            column.addView(l.view);
        }
        Kit.fill(left, k.scroll(column));
        show();
        if (had == null || lines.isEmpty()) return;
        Line next = lines.get(Math.max(0, Math.min(lines.size() - 1, at)));
        for (Line l : lines) if (l.rule.id.equals(had.rule.id)) next = l;
        Stages.front().focus(next.row);
    }

    private void show() {
        off.setVisibility(Rules.PREFS.is(Rules.RUN, true) ? View.GONE : View.VISIBLE);
        for (int i = 0; i < lines.size(); i++) lines.get(i).show(now.rules.get(i));
    }

    private void log() {
        Kit k = Kit.of(right).pane(true);
        runs = null;
        if (now.runs.isEmpty()) {
            Kit.fill(right, k.scroll(k.empty(Icons.CLOCK, "Nothing yet", "Each time a rule does something, it is written down here, and you can take it back.", null)));
            return;
        }
        runs = new Lines(k, new Runs(k));
        Kit.fill(right, runs);
    }

    /** A rule, with a button for what is wanted most often. */
    private final class Line {
        final Row row;
        final Btn button;
        final View view;
        private final Kit k;
        private Rule rule;

        Line(Kit k, Rule r) {
            this.k = k;
            rule = r;
            row = k.row(null, "", null).run(() -> Deck.open(new RuleScreen(rule, true, false))).hold(() -> menu(rule));
            button = k.button("", () -> flip(rule));
            view = k.line(k.grow(row), button, k.gap(8));
        }

        void show(Rule r) {
            rule = r;
            boolean hand = r.when.kind == Schedule.Kind.HAND;
            Health h = now.health.get(r.id);
            row.icon(Rules.icon(r.act), hand || r.on ? k.accent : k.look.dim).title(Words.name(r));
            String state = Rules.PREFS.is(Rules.RUN, true) ? Words.state(r, h, System.currentTimeMillis(), ZoneId.systemDefault()) : Words.when(r.when);
            row.note(Words.what(r) + "\n" + state + (h.why.isEmpty() ? "" : "\n" + h.why));
            row.noteInk(h.why.isEmpty() ? 0 : k.look.warn);
            button.label(hand ? "Run" : r.on ? "On" : "Off").icon(hand ? Icons.PLAY : null).on(r.runs());
        }
    }

    private final class Runs extends Lines.Adapter {
        private final Kit k;

        Runs(Kit k) {
            this.k = k;
        }

        @Override
        public int count() {
            return now.runs.size();
        }

        @Override
        public int height(int kind, int width) {
            return Row.height(k, false);
        }

        @Override
        public Object id(int i) {
            return now.runs.get(i).id;
        }

        @Override
        public View make(Kit kit, int kind) {
            return k.row(null, "", null);
        }

        @Override
        public void bind(View v, int i) {
            Run r = now.runs.get(i);
            ((Row) v).icon(Rules.icon(r.act), r.done == 0 || r.back == r.done ? k.look.dim : k.accent).title(r.name).note(Words.done(r) + (r.why.isEmpty() ? "" : ". " + r.why))
                    .noteInk(r.stayed > 0 || !r.why.isEmpty() ? k.look.warn : 0).end(Texts.when(r.start));
        }

        @Override
        public void click(int i) {
            Deck.open(new RunScreen(now.runs.get(i).id));
        }

        @Override
        public void hold(int i) {
            menu(now.runs.get(i));
        }

        @Override
        public boolean press(Press p, int i) {
            if (!p.is(Press.Key.Y)) return false;
            hold(i);
            return true;
        }
    }

    // What one can do

    private void menu(Run r) {
        Menu m = new Menu(r.name).note(Words.done(r)).icon(Rules.icon(r.act), 0).add(Icons.LIST, "Every file", () -> Deck.open(new RunScreen(r.id)));
        if (r.done > r.back) m.add(Icons.UNDO, "Take it back", () -> Rules.undo(r));
        m.line().danger(Icons.TRASH, "Clear the log", null, RulesPage::clear).show();
    }

    private void menu(Rule r) {
        boolean hand = r.when.kind == Schedule.Kind.HAND;
        int at = ids(now.rules).indexOf(r.id);
        Menu m = new Menu(Words.name(r)).note(Words.action(r)).icon(Rules.icon(r.act), 0);
        if (hand) m.add(Icons.PLAY, "See what it would do, and run it", Press.of(Press.Key.X), () -> flip(r));
        else m.add(Icons.PLAY, "See what it would do, and run it", () -> Deck.open(new RuleScreen(r, true, true))).check("Runs automatically", r.on, () -> flip(r));
        m.line().add(Icons.EDIT, "Change", () -> Deck.open(new RuleScreen(r, true, false))).add(Icons.COPY, "Make a copy", () -> {
            Rule twin = r.twin();
            if (!twin.name.isEmpty()) twin.name += " 2";
            Deck.open(new RuleScreen(twin, false, false));
        });
        // The one further up gets a file that several of them want.
        if (at > 0) m.add(Icons.UP, "Up, to go before the one above", () -> move(r, at - 1));
        if (at >= 0 && at < now.rules.size() - 1) m.add(Icons.DOWN, "Down", () -> move(r, at + 1));
        m.line().danger(Icons.TRASH, "Delete the rule", null, () -> delete(r)).show();
    }

    private void move(Rule r, int to) {
        Work.run(stop -> {
            Rules.STORE.move(r.id, to);
            return null;
        }, x -> { }, Say::failed);
    }

    private void delete(Rule r) {
        new Ask("Delete this rule?").icon(Icons.TRASH).text("“" + Words.name(r) + "” won't run any more. The files stay where they are, and the log can still take back what it did.")
                .danger("Delete it", () -> Work.run(stop -> Rules.STORE.remove(r.id), gone -> {
                    if (gone != null) Say.it("The rule is deleted.", "Undo", () -> back(gone));
                }, Say::failed)).cancel("Keep it").show();
    }

    private static void back(Store.Removed gone) {
        Work.run(stop -> {
            Rules.STORE.back(gone);
            return null;
        }, x -> { }, Say::failed);
    }

    /** Switches a rule on or off. One without a schedule shows what it would do instead. */
    private void flip(Rule r) {
        if (r.when.kind == Schedule.Kind.HAND) {
            Deck.open(new RuleScreen(r, true, true));
            return;
        }
        Rule other = r.copy();
        other.on = !r.on;
        Work.run(stop -> {
            String no = Rules.save(other);
            return no == null ? Rules.stored(other) : no;
        }, Say::it, Say::failed);
    }

    // New ones

    /** A rule to begin with. */
    private static final class Idea {
        final Rule rule;
        final String name, note;

        Idea(Rule rule, String name, String note) {
            this.rule = rule;
            this.name = name;
            this.note = note;
        }
    }

    private void add() {
        Work.run(RulesScreen::ideas, ideas -> {
            Menu m = new Menu("New rule").icon(Icons.RULES, 0).add(Icons.PLUS, "An empty rule", () -> open(Rules.fresh("")));
            if (!ideas.isEmpty()) m.head("Or begin with one of these");
            for (Idea i : ideas) m.view(k -> k.row(Rules.icon(i.rule.act), i.name, i.note).run(() -> {
                m.close();
                open(i.rule);
            }));
            m.show();
        }, Say::failed);
    }

    private static void open(Rule r) {
        Deck.open(new RuleScreen(r, false, false));
    }

    /** Only for folders that are there. */
    private static List<Idea> ideas(Stop stop) throws IOException {
        List<Idea> all = new ArrayList<>();
        if (is("/Download", stop)) {
            all.add(new Idea(idea("/Download", Rule.Act.SORT, Rule.By.KIND), "Sort downloads by type", "Into subfolders such as Pictures and Archives"));
            Rule old = idea("/Download", Rule.Act.MOVE, Rule.By.NOTHING);
            old.days = 30;
            all.add(new Idea(old, "Move old downloads away", "What hasn't changed for 30 days"));
        }
        for (String shots : new String[] {"/DCIM/Screenshots", "/Pictures/Screenshots"}) {
            if (is(shots, stop)) all.add(new Idea(idea(shots, Rule.Act.SORT, Rule.By.MONTH), "Sort screenshots by month", "In " + shots.substring(1).replace("/", " › ")));
        }
        if (is("/DCIM", stop)) {
            Rule photos = idea("/DCIM", Rule.Act.COPY, Rule.By.YEAR);
            photos.deep = true;
            photos.when.charging = true;
            photos.kinds.add(Kind.IMAGE);
            photos.kinds.add(Kind.VIDEO);
            // A build without internet has neither.
            boolean far = Registry.get().places().stream().anyMatch(g -> g.id.equals("cloud"));
            all.add(new Idea(photos, "Copy new photos to another place", "Such as the SD card" + (far ? ", a server or the cloud" : "") + ", while the device charges"));
        }
        return all;
    }

    private static boolean is(String folder, Stop stop) throws IOException {
        FileSource device = Sources.get(Volumes.INTERNAL);
        try {
            FileItem there = device.stat(folder, stop);
            return there != null && there.folder;
        } catch (IOException e) {
            return false;
        }
    }

    private static Rule idea(String folder, Rule.Act act, Rule.By by) {
        Rule r = Rules.fresh(Spot.save(Volumes.INTERNAL, folder));
        r.act = act;
        r.by = by;
        r.when.kind = Schedule.Kind.TIME;
        return r;
    }

    // The controller

    private Line focused() {
        Stage s = Stages.front();
        View f = s == null ? null : s.focus();
        for (Line l : lines) if (f != null && (f == l.row || f == l.button)) return l;
        return null;
    }

    @Override
    protected boolean press(Press p) {
        if (narrow && Halves.turns(p)) {
            turn(!log);
            return true;
        }
        Line l = focused();
        if (l == null || !p.is(Press.Key.X) && !p.is(Press.Key.Y)) return false;
        if (p.key == Press.Key.X) flip(l.rule);
        else menu(l.rule);
        return true;
    }

    @Override
    protected boolean back() {
        if (!narrow || !log) return true;
        turn(false);
        return false;
    }

    @Override
    protected View first(boolean second) {
        return second ? runs : lines.isEmpty() ? null : lines.get(0).row;
    }

    @Override
    protected void focusMoved() {
        changed();
    }

    @Override
    protected List<Hints.Hint> hints(boolean second) {
        if (second) return new ArrayList<>();
        Line l = focused();
        List<Hints.Hint> all = Hints.of("B", "Back");
        if (narrow) all.addAll(Hints.of("R1", log ? "Rules" : "What they did"));
        if (l != null) all.addAll(0, Hints.of("X", l.rule.when.kind == Schedule.Kind.HAND ? "Run" : l.rule.on ? "Switch off" : "Switch on", "Y", "Menu"));
        else if (runs != null && runs.row() >= 0 && Stages.front() != null && Stages.front().focus() == runs) all.addAll(0, Hints.of("Y", "Menu"));
        return all;
    }
}
