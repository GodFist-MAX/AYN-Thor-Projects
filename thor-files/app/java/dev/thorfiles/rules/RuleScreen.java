package dev.thorfiles.rules;

import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import dev.thorfiles.app.Deck;
import dev.thorfiles.app.Screen;
import dev.thorfiles.fs.Kind;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.ui.Amount;
import dev.thorfiles.ui.Ask;
import dev.thorfiles.ui.Btn;
import dev.thorfiles.ui.Chips;
import dev.thorfiles.ui.Choice;
import dev.thorfiles.ui.Field;
import dev.thorfiles.ui.Hints;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.ui.Kit;
import dev.thorfiles.ui.Press;
import dev.thorfiles.ui.Row;
import dev.thorfiles.ui.Say;
import dev.thorfiles.ui.Texts;
import dev.thorfiles.ui.Toggle;
import dev.thorfiles.ui.Type;
import dev.thorfiles.ui.Work;

import java.io.IOException;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.LongConsumer;

/** A rule to read and to change on one display, and on the other what it would do now. */
final class RuleScreen extends Screen implements Preview.Owner {
    private static final Kind[] USUAL = {Kind.IMAGE, Kind.VIDEO, Kind.AUDIO, Kind.DOCUMENT, Kind.PDF, Kind.ARCHIVE, Kind.GAME, Kind.APP};
    private static final Kind[] OTHERS = {Kind.TEXT, Kind.CODE, Kind.SHEET, Kind.SLIDES, Kind.BOOK, Kind.DISC, Kind.FONT, Kind.DATABASE, Kind.OTHER};
    /** The first one isn't there for a rule that sorts. */
    private static final List<Rule.By> BY = Arrays.asList(Rule.By.NOTHING, Rule.By.KIND, Rule.By.ENDING, Rule.By.YEAR, Rule.By.MONTH, Rule.By.LETTER);
    private static final String[] NAMED = {"None", "Type", "Ending", "Year", "Month", "First letter"};
    private static final int[] OFTEN = {15, 30, 60, 120, 180, 360, 720, 1440, 2880, 10080}, OLD = {0, 1, 2, 3, 7, 14, 30, 60, 90, 180, 365};

    private final Rule rule;
    /** It is stored already, and how. */
    private boolean stored;
    private String before;
    /** What the last run had to say, or "". */
    private String why = "";
    /** The preview gets the focus as soon as there is something to start. */
    private boolean run;
    private boolean saving, narrow, showFiles, allKinds;
    /** What was chosen for moving and copying, and for sorting. */
    private Rule.By into = Rule.By.NOTHING, sort = Rule.By.KIND;
    private final Preview preview;

    private Btn save;
    private View first;
    private TextView act, warning;
    private Row from, to;
    private Choice by, sortBy, taken, copied, often;
    private View clock, days, folds;
    private Toggle charging, wifi, on;
    private Field name;

    /** Stored: it is one of the list. Run: the user wants to start it, so the preview comes first. */
    RuleScreen(Rule r, boolean stored, boolean run) {
        rule = r.copy();
        this.stored = stored;
        this.run = run;
        showFiles = run;
        before = rule.write();
        if (rule.act == Rule.Act.SORT) sort = rule.by;
        else into = rule.by;
        allKinds = !rule.endings.isEmpty();
        for (Kind k : OTHERS) allKinds |= rule.kinds.contains(k);
        preview = new Preview(this);
        if (stored) Work.run(stop -> Rules.STORE.health(rule.id).why, s -> {
            why = s;
            show();
        }, Say::failed);
    }

    @Override
    protected String title() {
        return stored ? Words.name(rule) : "New rule";
    }

    // For the preview

    @Override
    public Rule rule() {
        return rule.copy();
    }

    private boolean isChanged() {
        return !rule.write().equals(before);
    }

    @Override
    public boolean isStored() {
        return stored && !isChanged();
    }

    @Override
    public void looked() {
        show();
        changed();
        Btn main = preview.main();
        if (!run || main == null) return;
        run = false;
        Halves.focus(main);
    }

    @Override
    public void run(Plan plan) {
        Rule r = rule.copy();
        Runnable go = () -> {
            close();
            Rules.run(r, plan);
        };
        if (isStored()) go.run();
        else keep(x -> go.run());
    }

    @Override
    public void show(String spot) {
        leave(() -> Rules.show(spot));
    }

    // Views

    @Override
    protected void attach(ViewGroup top, ViewGroup bottom) {
        Kit k = Kit.of(top), p = k.pane(true);
        narrow = Halves.narrow(top, bottom);
        save = k.mainButton(Icons.CHECK, "Save", this::keep);
        View form = k.scroll(k.pad(k.column(what(k), which(k), when(k), named(k)), 8, 8));
        View left = narrow ? Halves.of(k, title(), form, k.button(Icons.LIST, "Preview", () -> turn(true)), save) : Halves.of(k, title(), form, save);
        Halves.fill(top, bottom, left, preview.view(p, narrow ? p.button(Icons.EDIT, "Rule", () -> turn(false)) : null), showFiles);
        show();
    }

    @Override
    protected void detach() {
        preview.gone();
        allKinds = folds.getVisibility() == View.VISIBLE;
        save = null;
        first = null;
    }

    @Override
    protected void closed() {
        preview.close();
    }

    private void turn(boolean toFiles) {
        showFiles = toFiles;
        again();
    }

    private static TextView note(Kit k, String text) {
        return k.pad(k.text(Type.NOTE, text, k.look.dim), 14, 6);
    }

    private static View pair(Kit k, View a, View b) {
        return k.pad(k.line(k.grow(a), k.gap(12), k.grow(b)), 10, 6);
    }

    private static int at(int[] all, int value) {
        int i = 0;
        while (i < all.length - 1 && all[i + 1] <= value) i++;
        return i;
    }

    private View what(Kit k) {
        warning = k.pad(k.text(Type.BODY, "", k.look.warn), 14, 8);
        Chips acts = k.chips(false, ids -> edited(() -> {
            rule.act = Rule.Act.valueOf(ids.iterator().next());
            rule.by = rule.act == Rule.Act.SORT ? sort : into;
        }));
        acts.add("MOVE", "Move", Icons.MOVE, rule.act == Rule.Act.MOVE).add("COPY", "Copy", Icons.COPY, rule.act == Rule.Act.COPY).add("SORT", "Sort", Icons.SORT, rule.act == Rule.Act.SORT);
        act = note(k, "");
        from = k.link(Icons.FOLDER, "Looks in", "", () -> Deck.chooseFolder("Where should the rule look?", spot(rule.from), s -> edited(() -> rule.from = s.save())));
        first = from;
        Toggle deep = k.toggle("Its subfolders too", null, rule.deep, b -> edited(() -> rule.deep = b));
        to = k.link(Icons.FOLDER, "Files go to", "", () -> Deck.chooseFolder("Where should the files go?", spot(rule.to), s -> edited(() -> rule.to = s.save())));
        by = k.choice("Into subfolders by", "", NAMED, BY.indexOf(into), i -> edited(() -> rule.by = into = BY.get(i)));
        String[] some = Arrays.copyOfRange(NAMED, 1, NAMED.length);
        sortBy = k.choice("Into subfolders by", "", some, BY.indexOf(sort) - 1, i -> edited(() -> rule.by = sort = BY.get(i + 1)));
        taken = k.choice("If the name is taken there", null, new String[] {"The file stays", "Keep both"}, rule.both ? 1 : 0, i -> edited(() -> rule.both = i == 1));
        copied = k.choice("If a file has changed since", "", new String[] {"Replace the copy from before", "Keep both"}, rule.both ? 1 : 0, i -> edited(() -> rule.both = i == 1));
        return k.column(warning, k.head("What it does"), k.pad(k.column(acts), 12, 2), act, from, deep, to, by, sortBy, taken, copied);
    }

    private Chips kinds(Kit k, Kind[] some) {
        Chips c = k.chips(true, ids -> edited(() -> {
            for (Kind i : some) {
                if (ids.contains(i.name())) rule.kinds.add(i);
                else rule.kinds.remove(i);
            }
        }));
        for (Kind i : some) c.add(i.name(), i == Kind.OTHER ? "Unknown types" : Words.kinds(i), Icons.of(i), rule.kinds.contains(i));
        return c;
    }

    private Field field(Kit k, String label, String text, String hint, Consumer<String> changed) {
        return k.field(label, text).hint(hint).onChange(s -> edited(() -> changed.accept(s)));
    }

    private View amount(Kit k, String label, long bytes, LongConsumer changed) {
        Amount a = k.amount(label, bytes, n -> edited(() -> changed.accept(n)));
        a.field().hint("Any");
        return a;
    }

    private View which(Kit k) {
        folds = k.pad(k.column(kinds(k, OTHERS), k.gap(8), field(k, "Files with these endings too", rule.endings, "Such as cbz, tar.gz", s -> rule.endings = s)), 0, 4);
        String[] ages = new String[OLD.length];
        for (int i = 0; i < ages.length; i++) ages[i] = i == 0 ? "At any time" : "More than " + Texts.count(OLD[i], "day", "days") + " ago";
        return k.column(k.head("Which files"), note(k, "All of this has to fit. What you leave empty doesn't matter."),
                k.pad(k.column(kinds(k, USUAL), k.fold("More types", allKinds, folds)), 12, 2),
                pair(k, field(k, "Name", rule.names, "Such as IMG_*; *screenshot*", s -> rule.names = s), field(k, "But not", rule.except, "Such as *-edited.*", s -> rule.except = s)),
                note(k, "* stands for any characters and ? for one. Put a semicolon between two names."),
                pair(k, amount(k, "At least this size", rule.least, n -> rule.least = n), amount(k, "At most", rule.most, n -> rule.most = n)),
                k.choice("Last changed", null, ages, at(OLD, rule.days), i -> edited(() -> rule.days = OLD[i])));
    }

    private View when(Kit k) {
        Schedule w = rule.when;
        Chips kinds = k.chips(false, ids -> edited(() -> w.kind = Schedule.Kind.valueOf(ids.iterator().next())));
        kinds.add("HAND", "When I start it", Icons.PLAY, w.kind == Schedule.Kind.HAND).add("EVERY", "Again and again", Icons.REPEAT, w.kind == Schedule.Kind.EVERY)
                .add("TIME", "At a time of day", Icons.CLOCK, w.kind == Schedule.Kind.TIME);
        String[] words = new String[OFTEN.length];
        for (int i = 0; i < words.length; i++) words[i] = "Every " + Words.every(OFTEN[i]);
        often = k.choice("How often", null, words, at(OFTEN, w.every), i -> edited(() -> w.every = OFTEN[i]));
        clock = k.clock("At", w.time, m -> edited(() -> w.time = (int) m));
        days = k.pad(k.column(k.days(w.days, d -> edited(() -> {
            w.days.clear();
            w.days.addAll(d);
        }))), 12, 6);
        charging = k.toggle("Only while the device charges", null, w.charging, b -> edited(() -> w.charging = b));
        wifi = k.toggle("Only on Wi-Fi", "Or in another network without data costs", w.wifi, b -> edited(() -> w.wifi = b));
        on = k.toggle("Switched on", "Otherwise it only runs when you start it", rule.on, b -> edited(() -> rule.on = b));
        return k.column(k.head("When"), k.pad(k.column(kinds), 12, 2), often, clock, days, charging, wifi, on);
    }

    private View named(Kit k) {
        name = field(k, "Name of the rule", rule.name, "", s -> rule.name = s);
        return k.column(k.head("Name"), k.pad(k.column(name), 10, 4), k.gap(20));
    }

    private static void show(View v, boolean b) {
        v.setVisibility(b ? View.VISIBLE : View.GONE);
    }

    private static String suchAs(Rule.By by) {
        int year = LocalDate.now().getYear();
        switch (by) {
            case NOTHING: return "All of them go right into that folder";
            case KIND: return "Such as Pictures, Videos and Archives";
            case ENDING: return "Such as jpg, pdf and zip";
            case YEAR: return "Such as " + (year - 1) + " and " + year + ", from the time of the last change";
            case MONTH: return "Such as " + (year - 1) + "-12 and " + year + "-01, from the time of the last change";
            case LETTER: return "Such as A, B and 0-9";
            default: throw new AssertionError(by);
        }
    }

    private static String place(String spot) {
        return spot.isEmpty() ? "Choose a folder" : Words.place(spot);
    }

    /** What depends on other things in the form. */
    private void show() {
        if (save == null) return;
        boolean sorts = rule.act == Rule.Act.SORT, hand = rule.when.kind == Schedule.Kind.HAND;
        warning.setText(why);
        show(warning, !why.isEmpty() && !isChanged());
        act.setText(sorts ? "The files go into subfolders of the folder that they are in." : rule.act == Rule.Act.COPY ? "The files stay, and a copy goes to another folder. Each file goes once, and again when it changes."
                : "The files go to another folder.");
        from.note(place(rule.from));
        to.note(place(rule.to));
        show(to, !sorts);
        show(by, !sorts);
        by.note(suchAs(into));
        show(sortBy, sorts);
        sortBy.note(suchAs(sort));
        boolean copies = rule.act == Rule.Act.COPY;
        show(taken, !copies);
        taken.set(rule.both ? 1 : 0);
        show(copied, copies);
        copied.set(rule.both ? 1 : 0);
        copied.note(rule.both ? "The new copy gets a number behind its name. So does a file whose name is taken there"
                : "The old one goes into the trash. Other files are never replaced, and neither is a copy that somebody has changed");
        show(often, rule.when.kind == Schedule.Kind.EVERY);
        show(clock, rule.when.kind == Schedule.Kind.TIME);
        show(days, rule.when.kind == Schedule.Kind.TIME);
        show(charging, !hand);
        show(wifi, !hand && preview.far());
        show(on, !hand);
        Rule plain = rule.copy();
        plain.name = "";
        name.hint(Words.name(plain));
        save.enabled(!isStored());
    }

    private void edited(Runnable change) {
        // From now on the focus stays in the form.
        run = false;
        change.run();
        show();
        preview.edited();
        changed();
    }

    /** Where the chooser begins. Null if nothing is chosen, or if the place isn't there any more. */
    private static Spot spot(String saved) {
        try {
            return saved.isEmpty() ? null : Spot.parse(saved);
        } catch (IOException e) {
            return null;
        }
    }

    // Keeping it

    private void keep() {
        keep(text -> {
            close();
            Say.it(text);
        });
    }

    /** Then gets what the user can hear about it. It doesn't run if the rule can't be stored like this. */
    private void keep(Consumer<String> then) {
        if (saving) return;
        saving = true;
        Rule r = rule.copy();
        String[] no = {null};
        Work.run(stop -> (no[0] = Rules.save(r)) == null ? "Saved. " + Rules.stored(r) : null, text -> {
            saving = false;
            if (no[0] != null) {
                Say.it(no[0]);
                return;
            }
            stored = true;
            before = r.write();
            then.accept(text);
        }, e -> {
            saving = false;
            Say.failed(e);
        });
    }

    /** Does something that ends with this screen gone, after a question if there is something to lose. */
    private void leave(Runnable then) {
        if (!isChanged()) {
            then.run();
            return;
        }
        new Ask(stored ? "Save the changes?" : "Save the new rule?").icon(Icons.RULES).text(Words.name(rule) + ". " + Words.action(rule) + ".")
                .main("Save", () -> keep(text -> then.run())).button("Don't save", then).cancel("Go on changing it").show();
    }

    // The controller

    @Override
    protected boolean back() {
        if (narrow && showFiles) {
            turn(false);
            return false;
        }
        if (!isChanged()) return true;
        leave(this::close);
        return false;
    }

    @Override
    protected boolean press(Press p) {
        if (narrow && Halves.turns(p)) {
            turn(!showFiles);
            return true;
        }
        if (!p.is(Press.Key.X) || isStored()) return false;
        keep();
        return true;
    }

    @Override
    protected View first(boolean second) {
        return second ? preview.main() : first;
    }

    @Override
    protected List<Hints.Hint> hints(boolean second) {
        if (second) return Hints.of();
        List<Hints.Hint> all = isStored() ? Hints.of("B", "Back") : Hints.of("X", "Save", "B", "Back");
        if (narrow) all.addAll(Hints.of("R1", showFiles ? "Rule" : "Preview"));
        return all;
    }
}
