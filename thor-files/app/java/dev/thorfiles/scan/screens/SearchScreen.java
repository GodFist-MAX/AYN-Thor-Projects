package dev.thorfiles.scan.screens;

import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import dev.thorfiles.app.Deck;
import dev.thorfiles.app.Pick;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.ops.screens.Hub;
import dev.thorfiles.scan.Analysis;
import dev.thorfiles.scan.Dates;
import dev.thorfiles.scan.Group;
import dev.thorfiles.scan.Query;
import dev.thorfiles.scan.Search;
import dev.thorfiles.ui.Ask;
import dev.thorfiles.ui.Bar;
import dev.thorfiles.ui.Btn;
import dev.thorfiles.ui.Chips;
import dev.thorfiles.ui.Field;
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
import dev.thorfiles.ui.Work;

import org.json.JSONArray;
import org.json.JSONException;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

/**
 * Finds files. What was found is on top, and below is the question. Each change of the question shows at once, because the
 * files are only looked through a single time. In far places nothing is read before the user says so. The full lists of
 * the storage analysis are the same screen, without the place.
 */
final class SearchScreen extends LowScreen {
    static final String ID = "scan.search";

    private static final String FOLDERS = "folders";
    /** After the last letter of a text that is looked for inside of files. */
    private static final long TYPING = 400;
    private static final long MB = 1_000_000, GB = 1_000_000_000;
    private static final long[] SIZES = {MB, 10 * MB, 100 * MB, GB};
    private static final int[] DAYS = {0, 7, 30, 365};
    private static final String[] DAY_NAMES = {"Today", "Last 7 days", "Last 30 days", "Last 12 months"};

    private static SearchScreen shown;
    private static List<Spot> wanted;
    /** What was looked for the last time, to get back to it after a look at one of the files. Only in memory. */
    private static List<Spot> lastPlaces;
    private static Query lastQuery;

    private final Analysis of;
    private final String title;
    private final FileList files = new FileList(this::picked);
    private final Soon soon = new Soon(this::follow);
    private final Runnable ask = this::ask;
    private List<Spot> places;
    private Query query = Query.ALL;
    private Search search;
    private Lines.Place scrolled;
    /** On one narrow display either the question or the results show. */
    private boolean wide, asks;
    private boolean wasThere;

    private Lines list;
    private FrameLayout middle;
    private View nothing;
    private String nothingSays;
    private TextView found, state, problem, filtered, marked;
    private Bar progress;
    private ViewGroup form, results, bar, start;
    private Field name, inside;
    private Chips kinds;
    private Btn size, time, order, expression, hidden, go, last, toForm;
    private Row where;

    /** Comes back with what {@link #save} wrote down, or begins where the user is. */
    SearchScreen(String saved) {
        of = null;
        title = "Search";
        places = wanted != null ? wanted : Places.here();
        wanted = null;
        if (saved != null) read(saved);
        shown = this;
        begin();
    }

    /** All files of an analysis that fit this question. */
    SearchScreen(Analysis of, Query query, String title) {
        this.of = of;
        this.query = query;
        this.title = title;
        places = new ArrayList<>(of.places());
        begin();
    }

    static void open(List<Spot> in) {
        if (shown != null && shown.isOpen()) shown.close();
        wanted = in;
        Deck.openTool(ID);
    }

    private void read(String saved) {
        try {
            JSONArray a = new JSONArray(saved);
            List<String> spots = new ArrayList<>();
            for (int i = 1; i < a.length(); i++) spots.add(a.getString(i));
            query = Query.parse(a.getString(0));
            List<Spot> there = Places.parse(spots);
            if (!there.isEmpty()) places = there;
        } catch (JSONException e) {
            // Written by another version. It begins anew.
        }
    }

    private void begin() {
        if (search != null) Running.end(search);
        search = of != null ? of.list(query, soon::poke) : Running.add(new Search(places, Hub.ops(), soon::poke));
        files.of(search, places.size() > 1);
        scrolled = null;
        if (of != null) return;
        search.ask(asked());
        if (!search.isFar()) search.start();
    }

    // What is asked.

    /** Without any question it shows what is new. A folder is new whenever something in it is, so they stay out. */
    private Query asked() {
        return query.isOpen() && query.what() == Query.What.ALL ? query.what(Query.What.FILES) : query;
    }

    /** Whether there is something that only begins when the user says so. */
    private boolean waits() {
        return search.isFar() && (!search.isStarted() || !query.inside().equals(search.query().inside()));
    }

    private void set(Query q) {
        boolean typing = !q.inside().equals(query.inside());
        query = q;
        Work.never(ask);
        // Another name costs nothing once the files are known. Looking into them does.
        if (search.isFar()) search.ask(asked().inside(search.query().inside()));
        else if (typing) Work.later(TYPING, ask);
        else ask();
        show();
    }

    private void ask() {
        Work.never(ask);
        search.ask(asked());
    }

    /** The user wants it now, also where it takes its time. */
    private void go() {
        Field.stopTyping();
        ask();
        search.start();
        show();
        follow();
        form(false);
    }

    private void place(List<Spot> in) {
        if (in.equals(places)) return;
        places = in;
        begin();
        show();
        follow();
        picked();
    }

    // The views.

    @Override
    protected void attach(ViewGroup top, ViewGroup bottom) {
        Kit k = Kit.of(top), b = bottom == null ? k : Kit.of(bottom);
        wide = bottom != null || isWide(top, k);
        results = results(k);
        form = form(b, bottom != null);
        bar = bar(b);
        top.setBackgroundColor(k.look.ground);
        if (bottom != null) {
            bottom.setBackgroundColor(b.look.ground);
            Kit.fill(top, results);
            Kit.fill(bottom, b.column(b.growDown(b.scroll(form)), bar));
        } else if (wide) {
            LinearLayout l = new LinearLayout(k.context);
            l.addView(k.column(k.growDown(k.scroll(form)), bar), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 9));
            l.addView(results, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 12));
            Kit.fill(top, l);
        } else {
            FrameLayout both = new FrameLayout(k.context);
            both.addView(k.scroll(form));
            both.addView(results);
            Kit.fill(top, k.column(k.growDown(both), bar));
            form(wasThere ? asks : of == null);
        }
        files.on(list);
        if (scrolled != null) list.place(scrolled);
        show();
        picked();
        follow();
        down(form);
        if (!wasThere && of == null && query.isOpen()) name.post(name::type);
        wasThere = true;
    }

    @Override
    protected void detach() {
        scrolled = list.place();
    }

    private ViewGroup results(Kit k) {
        found = k.text(Type.TITLE, "");
        state = k.text(Type.NOTE, "", k.look.dim);
        problem = k.text(Type.NOTE, "", k.look.warn);
        filtered = k.text(Type.LABEL, "", k.look.a);
        filtered.setGravity(wide ? Gravity.END : Gravity.START);
        progress = k.bar(-1);
        list = new Lines(k, files);
        middle = new FrameLayout(k.context);
        middle.addView(list);
        nothing = null;
        nothingSays = null;
        toForm = k.button(Icons.FILTER, "Filters", () -> form(true));
        LinearLayout words = k.column(found, k.gap(2), state, problem);
        if (!wide) words.addView(filtered);
        LinearLayout head = k.line(k.grow(words), k.gap(12), wide ? k.grow(filtered) : toForm);
        return k.column(k.pad(head, 18, 8), k.pad(progress, 18, 0), k.gap(4), k.growDown(middle));
    }

    private ViewGroup form(Kit k, boolean roomy) {
        name = k.field("Name", query.name()).hint("Part of it, or *.jpg").onChange(s -> set(query.name(s))).onDone(this::done);
        inside = k.field("Text inside files", query.inside()).hint("Any words").onChange(s -> set(query.inside(s))).onDone(this::done);
        kinds = k.chips(true, this::kinds);
        kinds.add(FOLDERS, "Folders", Icons.FOLDER, query.what() == Query.What.FOLDERS);
        for (Group g : Group.values()) kinds.add(g.name(), g.label, icon(g), query.groups().contains(g));
        size = k.button("", this::askSize);
        time = k.button("", this::askTime);
        order = k.button(Icons.SORT, "", this::askOrder);
        hidden = k.button(Icons.EYE, "Hidden files", () -> set(query.hidden(!query.hidden())));
        expression = k.button(Icons.CODE, "Expression", () -> set(query.expression(!query.isExpression())));
        go = k.mainButton(Icons.SEARCH, "Search", this::go);
        last = k.button(Icons.CLOCK, "", this::backToLast);
        where = k.row(Places.icon(places), "", "").endIcon(Icons.CHEVRON_DOWN);
        where.run(() -> Places.ask("Search in", places, true, this::place));
        start = k.flow(go, last);
        LinearLayout all = k.column();
        if (of == null) all.addView(where);
        else all.addView(k.pad(k.column(k.text(Type.TITLE, title), k.gap(2), k.text(Type.NOTE, Places.name(places) + ", " + Places.note(places), k.look.dim)), 18, 8));
        all.addView(k.pad(roomy ? k.line(k.grow(name), k.gap(12), k.grow(inside)) : k.column(name, k.gap(8), inside), 16, 4));
        all.addView(k.pad(start, 16, 6));
        all.addView(k.pad(kinds, 16, 6));
        all.addView(k.pad(k.flow(size, time, order, hidden, expression), 16, 6));
        return all;
    }

    private ViewGroup bar(Kit k) {
        marked = k.text(Type.LABEL, "");
        marked.setPadding(k.dp(4), 0, k.dp(8), 0);
        ViewGroup flow = k.flow(marked, k.dangerButton(Icons.TRASH, "Delete", this::delete), k.button(Icons.MORE, "Menu", this::menu),
                k.button(Icons.CHECK_ALL, "All", files::markAll), k.button(Icons.CLOSE, "None", files::unmark));
        k.pad(flow, 16, 8);
        flow.setBackgroundColor(k.look.bar);
        return flow;
    }

    static Icon icon(Group g) {
        switch (g) {
            case GAMES: return Icons.GAME;
            case VIDEOS: return Icons.VIDEO;
            case PICTURES: return Icons.IMAGE;
            case MUSIC: return Icons.AUDIO;
            case DOCUMENTS: return Icons.TEXT;
            case ARCHIVES: return Icons.ARCHIVE;
            case APPS: return Icons.APP;
            case OTHER: return Icons.UNKNOWN;
            default: throw new AssertionError(g);
        }
    }

    private void form(boolean on) {
        asks = on;
        if (wide) return;
        ((View) form.getParent()).setVisibility(on ? View.VISIBLE : View.INVISIBLE);
        results.setVisibility(on ? View.INVISIBLE : View.VISIBLE);
        show();
        changed();
    }

    /** The question as it is now. */
    private void show() {
        if (size == null) return;
        where.title(Places.name(places)).note(Places.note(places)).icon(Places.icon(places), Kit.of(where).accent);
        size.label(sizeWords()).on(query.hasSize());
        time.label(timeWords()).on(query.hasTime());
        order.label(orderName(query.by()) + (query.turned() ? ", turned" : ""));
        hidden.on(query.hidden());
        expression.on(query.isExpression());
        boolean goes = waits() || !wide && asks, back = of == null && lastQuery != null && query.isOpen();
        if (back) last.label("Back to " + words(lastQuery) + " in " + Places.called(lastPlaces));
        go.setVisibility(goes ? View.VISIBLE : View.GONE);
        last.setVisibility(back ? View.VISIBLE : View.GONE);
        start.setVisibility(goes || back ? View.VISIBLE : View.GONE);
        filtered.setText(filterWords());
        filtered.setVisibility(filterWords().isEmpty() ? View.GONE : View.VISIBLE);
    }

    private static String words(Query q) {
        String s = q.name().trim().isEmpty() ? q.inside().trim() : q.name().trim();
        return s.isEmpty() ? "the last search" : "“" + s + "”";
    }

    private String filterWords() {
        List<String> all = new ArrayList<>();
        if (query.what() == Query.What.FOLDERS) all.add("Folders");
        for (Group g : query.groups()) all.add(g.label);
        if (query.hasSize()) all.add(sizeWords());
        if (query.hasTime()) all.add(timeWords());
        return String.join(", ", all);
    }

    /** The results as they are now. */
    private void follow() {
        if (list == null) return;
        files.follow();
        Search.Results r = files.shown();
        boolean all = r.query.isOpen() || r.query.hidden(false).equals(Query.ALL.what(Query.What.FILES));
        found.setText(r.wrong != null ? "No results" : all ? Texts.count(r.size(), "file", "files") : Texts.number(r.size()) + (r.runs ? " found so far" : " found"));
        List<String> says = new ArrayList<>();
        if (r.bytes > 0) says.add(Texts.size(r.bytes));
        if (r.toRead > 0) says.add("looked into " + (r.read < r.toRead ? Texts.number(r.read) + " of " : "") + Texts.count(r.toRead, "file", "files"));
        else if (r.runs) says.add("looked at " + Texts.number(r.seen) + " so far");
        else if (all && r.size() > 0) says.add("the newest first");
        String line = says.isEmpty() ? " " : String.join(", ", says);
        state.setText(line.substring(0, 1).toUpperCase(Locale.ROOT) + line.substring(1));
        progress.setVisibility(r.runs ? View.VISIBLE : View.INVISIBLE);
        progress.set(r.toRead > 0 ? r.read / (double) r.toRead : -1);
        String trouble = trouble();
        problem.setText(trouble);
        problem.setVisibility(trouble.isEmpty() ? View.GONE : View.VISIBLE);
        nothing(r);
        changed();
    }

    private String trouble() {
        List<String> all = new ArrayList<>();
        for (IOException e : search.lost().values()) all.add(Say.why(e));
        if (search.isFull()) all.add("There are more files here than it can take, so some are missing.");
        return String.join("\n", all);
    }

    /** What stands in the place of the list when that is empty. */
    private void nothing(Search.Results r) {
        String says = r.wrong != null ? r.wrong : !search.isStarted() ? FOLDERS : r.size() > 0 || r.runs ? null : r.query.save();
        if (Objects.equals(says, nothingSays)) return;
        nothingSays = says;
        if (nothing != null) middle.removeView(nothing);
        nothing = says == null ? null : nothing(Kit.of(middle), r);
        if (nothing != null) middle.addView(nothing, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private View nothing(Kit k, Search.Results r) {
        if (r.wrong != null) return k.empty(Icons.WARNING, "Nothing to show", r.wrong, null);
        if (!search.isStarted()) {
            return k.empty(Icons.CLOUD, "This place is far away", "Nothing is read from it before you say so.", k.mainButton(Icons.SEARCH, "Search", this::go));
        }
        if (!filterWords().isEmpty()) {
            return k.empty(Icons.SEARCH, "Nothing found", "No file fits all of this: " + filterWords() + ".", k.button(Icons.FILTER, "Without the filters", this::withoutFilters));
        }
        if (!query.hidden()) {
            return k.empty(Icons.SEARCH, "Nothing found", "Hidden files and what is in hidden folders wasn't looked at.",
                    k.button(Icons.EYE, "Look there too", () -> set(query.hidden(true))));
        }
        return k.empty(Icons.SEARCH, "Nothing found", query.isOpen() ? "There are no files here." : "Maybe a shorter part of the name helps.", null);
    }

    /** Something else is marked. */
    private void picked() {
        if (bar == null) return;
        bar.setVisibility(files.isMarked() ? View.VISIBLE : View.GONE);
        long bytes = files.markedBytes();
        marked.setText(Texts.number(files.markedCount()) + " marked" + (bytes > 0 ? ", " + Texts.size(bytes) : ""));
        changed();
    }

    // The question.

    private void done() {
        if (waits()) go();
        else form(false);
    }

    private void backToLast() {
        Query q = lastQuery;
        place(lastPlaces);
        name.set(q.name());
        inside.set(q.inside());
        set(q);
        markKinds();
        if (waits()) return;
        form(false);
    }

    private void kinds(Set<String> on) {
        Set<Group> groups = EnumSet.noneOf(Group.class);
        for (Group g : Group.values()) if (on.contains(g.name())) groups.add(g);
        // Folders have no kind, so it is either them or some kinds. What was tapped last counts.
        boolean folders = on.contains(FOLDERS) && (query.what() != Query.What.FOLDERS || groups.isEmpty());
        kinds(folders, folders ? Collections.emptySet() : groups);
    }

    private void kinds(boolean folders, Collection<Group> groups) {
        set(query.what(folders ? Query.What.FOLDERS : Query.What.ALL).groups(groups));
        markKinds();
    }

    private void markKinds() {
        Set<String> on = new HashSet<>();
        if (query.what() == Query.What.FOLDERS) on.add(FOLDERS);
        for (Group g : query.groups()) on.add(g.name());
        kinds.set(on);
    }

    /** Goes through everything, the folders, and each group. */
    private void turn(int way) {
        Group[] all = Group.values();
        int at = query.what() == Query.What.FOLDERS ? 1 : query.groups().size() == 1 ? 2 + query.groups().iterator().next().ordinal() : 0;
        at = Math.floorMod(at + way, all.length + 2);
        kinds(at == 1, at < 2 ? Collections.emptySet() : Collections.singleton(all[at - 2]));
    }

    private void withoutFilters() {
        set(query.size(0, Query.NO_END).time(0, Query.NO_END));
        kinds(false, Collections.emptySet());
    }

    private String sizeWords() {
        if (!query.hasSize()) return "Any size";
        if (query.max() == 0) return "Empty files";
        if (query.max() == Query.NO_END) return "From " + Texts.size(query.min());
        return query.min() == 0 ? "Up to " + Texts.size(query.max()) : Texts.size(query.min()) + " to " + Texts.size(query.max());
    }

    private void askSize() {
        Menu m = new Menu("How large?").icon(Icons.FILTER, 0);
        m.check("Any size", !query.hasSize(), () -> set(query.size(0, Query.NO_END)));
        for (long s : SIZES) m.check("From " + Texts.size(s), query.min() == s && query.max() == Query.NO_END, () -> set(query.size(s, Query.NO_END)));
        m.check("Empty files", query.max() == 0, () -> set(query.size(0, 0)));
        m.line().add(Icons.EDIT, "From one size to another…", this::typeSize).show();
    }

    private void typeSize() {
        long[] is = {query.min() > 0 ? query.min() : -1, query.max() == Query.NO_END ? -1 : query.max()};
        new Ask("How large?").icon(Icons.FILTER).view(k -> k.column(k.amount("From", is[0], n -> is[0] = n), k.gap(8), k.amount("Up to", is[1], n -> is[1] = n)))
                .main("Filter", () -> set(query.size(Math.max(0, is[0]), is[1] < 0 ? Query.NO_END : Math.max(is[1], is[0])))).cancel("Cancel").show();
    }

    private String timeWords() {
        if (!query.hasTime()) return "Any date";
        for (int i = 0; i < DAYS.length; i++) if (query.until() == Query.NO_END && query.from() == Dates.daysAgo(DAYS[i])) return DAY_NAMES[i];
        String from = Dates.text(query.from()), until = Dates.text(query.until());
        return from.isEmpty() ? "Until " + until : until.isEmpty() ? "Since " + from : from.equals(until) ? from : from + " to " + until;
    }

    private void askTime() {
        Menu m = new Menu("Changed when?").icon(Icons.CLOCK, 0);
        m.check("Any date", !query.hasTime(), () -> set(query.time(0, Query.NO_END)));
        for (int i = 0; i < DAYS.length; i++) {
            long from = Dates.daysAgo(DAYS[i]);
            m.check(DAY_NAMES[i], query.from() == from && query.until() == Query.NO_END, () -> set(query.time(from, Query.NO_END)));
        }
        m.line().add(Icons.EDIT, "From one day to another…", this::typeTime).show();
    }

    private void typeTime() {
        String[] is = {Dates.text(query.from()), Dates.text(query.until())};
        Field[] fields = new Field[2];
        new Ask("Changed when?").icon(Icons.CLOCK).view(k -> {
            fields[0] = k.field("From", is[0]).hint("2026, 2026-12 or 2026-12-24").onChange(s -> is[0] = s);
            fields[1] = k.field("Until", is[1]).hint("The same, and that day counts too").onChange(s -> is[1] = s);
            return k.column(fields[0], k.gap(8), fields[1]);
        }).mainIf("Filter", () -> {
            long from = Dates.from(is[0]), until = Dates.until(is[1]);
            if (from < 0) fields[0].error("This isn't a date. Write it like 2026-12-24.");
            if (until < 0) fields[1].error("This isn't a date. Write it like 2026-12-24.");
            else if (until < from) fields[1].error("This is before the first one.");
            if (from < 0 || until < from) return false;
            set(query.time(from, until));
            return true;
        }).cancel("Cancel").show();
    }

    private void askOrder() {
        Menu m = new Menu("In which order?").icon(Icons.SORT, 0);
        for (Query.By by : Query.By.values()) m.check(orderName(by), query.by() == by, () -> set(query.by(by, false)));
        m.line().check("The other way round", query.turned(), () -> set(query.by(query.by(), !query.turned()))).show();
    }

    private static String orderName(Query.By by) {
        switch (by) {
            case BEST: return "Best first";
            case NAME: return "By name";
            case TIME: return "Newest first";
            case SIZE: return "Largest first";
            default: throw new AssertionError(by);
        }
    }

    // What is done with the results.

    private List<Pick> picks() {
        return Picks.of(search.table, files.chosen());
    }

    private void menu() {
        Picks.menu(picks());
    }

    private void delete() {
        Picks.delete(picks());
    }

    private void type() {
        form(true);
        name.type();
    }

    @Override
    protected boolean press(Press p) {
        if (p.is(Press.Key.L1) || p.is(Press.Key.R1)) {
            turn(p.key == Press.Key.L1 ? -1 : 1);
            return true;
        }
        if (p.is(Press.Key.SELECT)) {
            type();
            return true;
        }
        if (!p.second && p.key != Press.Key.Y) return false;
        List<Pick> picks = picks();
        if (picks.isEmpty()) return false;
        if (p.is(Press.Key.Y)) {
            Picks.menu(picks);
            return true;
        }
        if (!p.same(Press.second(Press.Key.Y))) return Picks.start(p, picks);
        Picks.delete(picks);
        return true;
    }

    @Override
    protected boolean repeats(Press.Key key) {
        return key == Press.Key.X;
    }

    @Override
    protected boolean key(KeyEvent e) {
        if (e.getAction() != KeyEvent.ACTION_DOWN || e.getKeyCode() != KeyEvent.KEYCODE_F || !e.isCtrlPressed()) return false;
        type();
        return true;
    }

    @Override
    protected boolean back() {
        if (files.isMarked()) {
            files.unmark();
            return false;
        }
        if (wide || !asks || query.isOpen() || waits()) return true;
        form(false);
        return false;
    }

    @Override
    protected String title() {
        return title;
    }

    @Override
    protected List<Hints.Hint> hints(boolean second) {
        List<Hints.Hint> all = new ArrayList<>();
        if (files.isInUse() && !second) all.addAll(Hints.of("X", "Mark"));
        if (files.isMarked() || files.isInUse() && !second) all.addAll(Hints.of("Y", "Menu", Press.second(Press.Key.Y), "Delete"));
        all.addAll(Hints.of("Select", "Name", "L1 + R1", "Kind"));
        return all;
    }

    @Override
    protected View first(boolean second) {
        return second || !wide && asks ? name : list;
    }

    @Override
    protected void focusMoved() {
        changed();
    }

    @Override
    protected Spot spot() {
        return places.size() == 1 ? places.get(0) : null;
    }

    @Override
    protected boolean isPrivate() {
        return Places.isPrivate(places);
    }

    @Override
    protected String save() {
        List<String> all = new ArrayList<>(Places.save(places));
        all.add(0, query.save());
        return new JSONArray(all).toString();
    }

    @Override
    protected void closed() {
        super.closed();
        Work.never(ask);
        if (of != null) {
            search.close();
            return;
        }
        Running.end(search);
        if (shown == this) shown = null;
        if (query.isOpen() || isPrivate()) return;
        lastPlaces = places;
        lastQuery = query;
    }
}
