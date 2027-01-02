package dev.thorfiles.rules;

import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import dev.thorfiles.app.Deck;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.fs.StopSwitch;
import dev.thorfiles.fs.StoppedException;
import dev.thorfiles.ui.Btn;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.ui.Kit;
import dev.thorfiles.ui.Menu;
import dev.thorfiles.ui.Row;
import dev.thorfiles.ui.Say;
import dev.thorfiles.ui.Texts;
import dev.thorfiles.ui.Type;
import dev.thorfiles.ui.Work;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * What a rule would do now, file by file. It belongs to a {@link RuleScreen} and keeps what it has found while the views
 * come and go. Nothing happens to a file here.
 */
final class Preview {
    /** What the screen around it knows and does. */
    interface Owner {
        /** The rule as the form has it now, as a copy. */
        Rule rule();

        /** Whether it is stored exactly like that. */
        boolean isStored();

        /** There is something new to see. */
        void looked();

        void run(Plan plan);

        /** Leaves the screen for the file. */
        void show(String spot);
    }

    /** After a change it waits a moment, because the next letter may follow. */
    private static final long SOON = 400, TICK = 200;

    /** What came of looking once. */
    private static final class Found {
        final Rule rule;
        /** What the form lacks, in one sentence. */
        String missing;
        boolean far;
        Plan plan;
        /** The rules that it would send files round with. */
        List<Rule> circle;
        Exception failed;
        /** The place that wants a password or a sign-in. */
        FileSource asks;

        Found(Rule rule) {
            this.rule = rule;
        }
    }

    private final Owner owner;
    private final Runnable soon = () -> look(false), tick = this::tick;
    private Found found;
    /** Looks at the moment. */
    private StopSwitch stop;
    /** The form has changed since it was looked at. */
    private boolean old = true;
    private volatile int looked, fit;

    private Kit k;
    private FrameLayout body;
    private TextView head, rest;
    private Btn main;

    Preview(Owner owner) {
        this.owner = owner;
        look(true);
    }

    void close() {
        Work.never(soon);
        Work.never(tick);
        if (stop != null) stop.stop();
    }

    /** Whether one of the places is a server or the cloud, as far as it knows. */
    boolean far() {
        return found != null && found.far;
    }

    /** The button that starts it, or null if there is nothing to start. */
    Btn main() {
        return main != null && main.isEnabled() ? main : null;
    }

    /** The form has changed. */
    void edited() {
        old = true;
        if (stop != null) stop.stop();
        stop = null;
        Work.never(soon);
        Work.later(SOON, soon);
        update();
    }

    /** Asked: the user wants it. Otherwise it leaves servers and the cloud alone once it has been there. */
    private void look(boolean asked) {
        Work.never(soon);
        if (stop != null) stop.stop();
        Rule r = owner.rule();
        boolean been = far();
        old = true;
        looked = fit = 0;
        stop = Work.run(s -> look(r, asked || !been, s), this::found, e -> {
            Found f = new Found(r);
            f.failed = e;
            found(f);
        });
        Work.never(tick);
        Work.later(TICK, tick);
        update();
    }

    private void found(Found f) {
        stop = null;
        old = false;
        found = f;
        show();
        owner.looked();
    }

    private Found look(Rule r, boolean go, Stop stop) throws IOException {
        Found f = new Found(r);
        f.missing = Runner.wrong(r);
        if (f.missing != null) return f;
        f.far = Rules.far(r);
        if (f.far && !go) return f;
        try {
            f.circle = Rules.RUNNER.circle(r);
            f.plan = Rules.RUNNER.plan(r, (n, fits) -> {
                looked = n;
                fit = fits;
            }, stop);
        } catch (StoppedException e) {
            throw e;
        } catch (IOException | RuntimeException e) {
            f.failed = e;
            f.asks = Rules.asks(r, e, stop);
        }
        return f;
    }

    private void tick() {
        if (stop == null) return;
        update();
        Work.later(TICK, tick);
    }

    // Views

    /** Builds its half of the screen. Other leads to the other half where only one of them has room, or is null. */
    View view(Kit k, Btn other) {
        this.k = k;
        body = new FrameLayout(k.context);
        Btn again = k.iconButton(Icons.REFRESH, "Look again", () -> look(true));
        show();
        return other == null ? Halves.of(k, "What it would do now", body, again) : Halves.of(k, "What it would do now", body, other, again);
    }

    void gone() {
        k = null;
        body = null;
        head = rest = null;
        main = null;
    }

    private void show() {
        if (body == null) return;
        head = rest = null;
        main = null;
        Kit.fill(body, found == null ? k.scroll(k.empty(Icons.RULES, "Looking…", null, null)) : found.plan != null ? plan(found.rule, found.plan) : k.scroll(nothing(found)));
        update();
    }

    private View nothing(Found f) {
        if (f.missing != null) return k.empty(Icons.RULES, "Something is missing", f.missing, null);
        if (f.failed == null) {
            return k.empty(Icons.SERVER, "Look again?", "One of the folders isn't on this device. After a change, the app only looks there when you want it.", k.button(Icons.REFRESH, "Look again", () -> look(true)));
        }
        Btn b = k.button(Icons.REFRESH, "Try again", () -> look(true));
        if (f.asks != null) {
            boolean locked = SourceException.kind(f.failed) == SourceException.Kind.LOCKED;
            b = k.button(locked ? Icons.UNLOCK : Icons.KEY, locked ? "Unlock" : "Sign in", () -> Deck.solve(f.asks, (SourceException) f.failed, ok -> {
                if (ok) look(true);
            }));
        }
        return k.empty(Icons.WARNING, "That doesn't work now", Say.why(f.failed), b);
    }

    private View plan(Rule r, Plan p) {
        LinearLayout top = k.column(head = k.text(Type.TITLE, ""), rest = k.text(Type.NOTE, "", k.look.dim));
        k.pad(top, 18, 12);
        if (p.free >= 0 && p.bytes > p.free) warn(top, "There isn't enough room: " + Texts.size(p.free) + " are free at the target.");
        if (found.circle != null) warn(top, Words.circle(r, found.circle) + " So it can't be switched on like this.");
        boolean again = false;
        for (Plan.Line l : p.stay) again |= l.again;
        main = k.mainButton(Rules.icon(r.act), "", () -> owner.run(p));
        View more = k.button(Icons.REPEAT, r.moves() ? "Take files again that came back" : "Copy everything again", () -> again(r));
        more.setVisibility(again || p.before > 0 ? View.VISIBLE : View.GONE);
        main.setVisibility(p.go.isEmpty() ? View.GONE : View.VISIBLE);
        if (again || p.before > 0 || !p.go.isEmpty()) {
            top.addView(k.gap(10));
            top.addView(k.flow(main, more));
        }
        LinearLayout all = k.column(top, k.rule());
        all.addView(k.growDown(new Files(k, r, p).list()));
        return all;
    }

    private void warn(LinearLayout to, String text) {
        to.addView(k.gap(6));
        to.addView(k.text(Type.BODY, text, k.look.warn));
    }

    /** What changes without building everything again. */
    private void update() {
        if (head == null) return;
        boolean busy = old || stop != null;
        Plan p = found.plan;
        head.setText(busy ? "Looking…" : Words.would(p));
        rest.setText(!busy ? Words.looked(p) : looked == 0 ? "" : Texts.count(looked, "file", "files") + ", " + Texts.number(fit) + " of them fit");
        String order = Words.order(found.rule.act, p.go.size());
        main.label(owner.isStored() ? order + " now" : "Save, and " + order.toLowerCase(Locale.ROOT) + " now").enabled(!busy && !p.go.isEmpty());
    }

    private void again(Rule r) {
        Work.run(s -> {
            Rules.STORE.again(r.id);
            return null;
        }, x -> look(true), Say::failed);
    }

    private final class Files extends Groups<Plan.Line> {
        private final Rule rule;
        private final FileSource source;

        Files(Kit k, Rule rule, Plan p) {
            super(k);
            this.rule = rule;
            source = source(rule.from);
            add("These go: " + Texts.number(p.go.size()), p.go);
            add("These stay: " + Texts.number(p.stay.size()), p.stay);
            add("Folders that stay closed: " + Texts.number(p.closed.size()), p.closed);
        }

        @Override
        void show(Row r, Plan.Line l) {
            if (l.item.folder) r.solidIcon(Icons.FOLDER, k.accent).title(Words.folder(Spot.save(Saved.source(rule.from), l.item.path))).note(l.why).noteInk(0).end(null);
            else show(r, l.item, l.why == null ? Words.way(rule, l) : l.why, false);
        }

        @Override
        FileItem item(Plan.Line l) {
            return l.item;
        }

        @Override
        FileSource source(Plan.Line l) {
            return source;
        }

        @Override
        void open(Plan.Line l) {
            String from = Saved.source(rule.from), at = Spot.save(from, l.item.path);
            List<String> note = new ArrayList<>();
            if (l.item.size >= 0) note.add(Texts.size(l.item.size));
            if (l.item.modified >= 0) note.add(Texts.exactly(l.item.modified));
            Menu m = new Menu(l.item.name).note(String.join(", ", note)).icon(l.why == null ? Rules.icon(rule.act) : Icons.STOP, 0);
            m.head("In").view(k -> k.row(null, Words.up(at), null));
            if (l.why != null) m.head("It stays").view(k -> k.row(null, l.why, null));
            else m.head(rule.act == Rule.Act.COPY ? "A copy goes to" : "Goes to").view(k -> k.row(null, Words.place(Spot.save(Saved.source(rule.target()), l.folder)), null));
            if (l.why == null && !l.name.equals(l.item.name)) m.head("Under the name").view(k -> k.row(null, l.name, null));
            if (l.why == null && l.old != null) {
                m.head("In place of").view(k -> k.row(null, "The copy from before", Texts.size(l.old.size) + (l.old.modified < 0 ? "" : ", " + Texts.exactly(l.old.modified)) + ". It goes into the trash."));
            }
            m.line().add(Icons.FOLDER, "Show in its folder", () -> owner.show(at)).show();
        }
    }
}
