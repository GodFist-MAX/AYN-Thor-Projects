package dev.thorfiles.ops.screens;

import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import dev.thorfiles.app.Deck;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.Kind;
import dev.thorfiles.fs.Sources;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.fs.StopSwitch;
import dev.thorfiles.ops.BatchRename;
import dev.thorfiles.ops.BatchRename.Letters;
import dev.thorfiles.ui.Btn;
import dev.thorfiles.ui.Field;
import dev.thorfiles.ui.Flow;
import dev.thorfiles.ui.Hints;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.ui.Kit;
import dev.thorfiles.ui.Lines;
import dev.thorfiles.ui.Press;
import dev.thorfiles.ui.Row;
import dev.thorfiles.ui.Say;
import dev.thorfiles.ui.Texts;
import dev.thorfiles.ui.Type;
import dev.thorfiles.ui.Work;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Gives many files new names. One display has the rules, and the other one shows what comes of them before anything happens. */
final class Batch extends LowScreen {
    private static final String[] PARTS = {BatchRename.NAME, BatchRename.NUMBER, BatchRename.DATE, BatchRename.TIME, BatchRename.FOLDER};
    private static final String[] PART_NAMES = {"Old name", "Number", "Date", "Time", "Folder"};

    private final FileSource source;
    private final List<FileItem> items;
    private final Runnable begun;
    private final BatchRename rules = new BatchRename();
    /** Everything in the folders of the files, once it is known. */
    private Map<String, Set<String>> there = new HashMap<>();
    private BatchRename.Result result;
    private StopSwitch working, listing;
    private Lines list;
    private TextView sum;
    private Btn go;
    private Field pattern, find;

    private Batch(FileSource held, List<FileItem> items, Runnable begun) {
        source = held;
        this.begun = begun;
        this.items = new ArrayList<>(items);
        result = plain();
        look();
    }

    /** Begun runs when the names are about to change, and not when the user gives it up. */
    static void open(FileSource source, List<FileItem> items, Runnable begun) {
        try {
            Deck.open(new Batch(Sources.hold(source), items, begun));
        } catch (IOException e) {
            Say.failed(e);
        }
    }

    private BatchRename.Result plain() {
        try {
            return new BatchRename().work(items, Collections.emptyMap(), new StopSwitch());
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /** The other files of the folders have names as well. */
    private void look() {
        Set<String> folders = new HashSet<>();
        for (FileItem i : items) folders.add(FilePath.parent(i.path));
        listing = Work.run(stop -> {
            Map<String, Set<String>> all = new HashMap<>();
            for (String f : folders) {
                Set<String> names = new HashSet<>();
                source.list(f, i -> names.add(i.name), stop);
                all.put(f, names);
            }
            return all;
        }, all -> {
            there = all;
            work();
        }, e -> { });
    }

    @Override
    protected String title() {
        return "Rename " + Texts.count(items.size(), "item", "items");
    }

    @Override
    protected Spot spot() {
        return new Spot(source, FilePath.parent(items.get(0).path));
    }

    @Override
    protected void closed() {
        super.closed();
        listing.stop();
        if (working != null) working.stop();
        Sources.release(source);
    }

    // The views.

    @Override
    protected void attach(ViewGroup top, ViewGroup bottom) {
        Kit k = Kit.of(top), b = bottom == null ? k : Kit.of(bottom);
        sum = k.text(Type.BODY, "", k.look.dim);
        list = new Lines(k, new Preview(k));
        LinearLayout preview = k.column(k.pad(k.column(k.text(Type.TITLE, title()), k.gap(4), sum), 18, 12), k.growDown(list));

        go = b.mainButton(Icons.RENAME, "", this::go);
        LinearLayout bar = b.pad(b.line(b.grow(b.gap(0)), b.button("Cancel", this::close), b.gap(8), go), 14, 10);
        ScrollView form = b.scroll(b.pad(form(b, bottom != null), 14, 6));
        top.setBackgroundColor(k.look.ground);
        if (bottom != null) {
            bottom.setBackgroundColor(b.look.ground);
            Kit.fill(top, preview);
            Kit.fill(bottom, b.column(b.growDown(form), bar));
            down(bottom);
        } else {
            LinearLayout l = new LinearLayout(k.context);
            l.addView(preview, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1));
            l.addView(form, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1));
            // Half the width is too narrow for the buttons with large text.
            Kit.fill(top, k.column(k.growDown(l), bar));
        }
        show();
    }

    @Override
    protected View first(boolean second) {
        return pattern;
    }

    private LinearLayout form(Kit k, boolean wide) {
        pattern = k.field("New name", rules.pattern).onChange(s -> {
            rules.pattern = s;
            work();
        });
        Flow parts = k.flow();
        for (int i = 0; i < PARTS.length; i++) {
            String part = PARTS[i];
            parts.addView(k.button(Icons.PLUS, PART_NAMES[i], () -> add(part)));
        }
        find = k.field("Find in the old name", rules.find).onChange(s -> {
            rules.find = s;
            work();
        });
        Field replace = k.field("Replace with", rules.replace).onChange(s -> {
            rules.replace = s;
            work();
        });
        Field ending = k.field("New ending", rules.ending).hint("as it is").onChange(s -> {
            rules.ending = s.trim();
            work();
        });
        Letters[] letters = Letters.values();
        return k.column(
                pattern, k.gap(8), parts, k.gap(14),
                wide ? k.line(k.grow(find), k.gap(10), k.grow(replace)) : k.column(find, k.gap(8), replace), k.gap(wide ? 6 : 10),
                k.card(k.choice("Letters", null, new String[] {"As they are", "all small", "ALL CAPITALS", "Every Word", "First letter"}, rules.letters.ordinal(), i -> {
                            rules.letters = letters[i];
                            work();
                        }),
                        k.toggle("Without what is in brackets", "Such as (USA) or [v1.2]", rules.brackets, on -> {
                            rules.brackets = on;
                            work();
                        }),
                        k.toggle("“_” and “.” become spaces", null, rules.blanks, on -> {
                            rules.blanks = on;
                            work();
                        })),
                k.fold("Numbers", false, k.card(
                        k.slide("The first number", 0, 500, 1, rules.first, Texts::number, (v, done) -> {
                            rules.first = (int) v;
                            work();
                        }),
                        k.slide("From one to the next", 1, 20, 1, rules.step, v -> "+" + v, (v, done) -> {
                            rules.step = (int) v;
                            work();
                        }),
                        k.slide("Digits at least", 1, 6, 1, rules.digits, Texts::number, (v, done) -> {
                            rules.digits = (int) v;
                            work();
                        }))),
                k.fold("More", false, k.column(
                        ending, k.gap(8),
                        k.card(k.toggle("Endings in small letters", ".JPG becomes .jpg", rules.smallEndings, on -> {
                                    rules.smallEndings = on;
                                    work();
                                }),
                                k.toggle("A name that is taken gets a number", "Without this, the file keeps its old name.", rules.numbered, on -> {
                                    rules.numbered = on;
                                    work();
                                }),
                                k.toggle("Find small and capital letters as typed", null, rules.exact, on -> {
                                    rules.exact = on;
                                    work();
                                }),
                                k.toggle("“Find” is a regular expression", "“Replace with” can use its groups: $1, $2 and so on.", rules.expression, on -> {
                                    rules.expression = on;
                                    work();
                                })))));
    }

    /** Puts a part at the end of the pattern, with a space in between if there is none. */
    private void add(String part) {
        String s = rules.pattern;
        boolean joined = s.isEmpty() || " -_(.[".indexOf(s.charAt(s.length() - 1)) >= 0;
        pattern.set(s + (joined ? "" : " ") + part);
        rules.pattern = pattern.text();
        work();
    }

    // What comes of it.

    private void work() {
        if (working != null) working.stop();
        working = Work.run(stop -> rules.work(items, there, stop), r -> {
            result = r;
            show();
        }, Say::failed);
    }

    private void show() {
        if (list == null) return;
        find.error(result.wrong);
        String s = result.changes == 0 ? "No name changes yet" : result.changes == items.size() ? "All names change" : Texts.number(result.changes) + " of " + Texts.number(items.size()) + " names change";
        sum.setText(result.troubles == 0 ? s : s + " · " + Texts.count(result.troubles, "name doesn't", "names don't") + " work");
        go.label(result.changes == 0 ? "Rename" : "Rename " + Texts.count(result.changes, "item", "items")).enabled(result.changes > 0);
        list.changed();
        changed();
    }

    private void go() {
        if (result.changes == 0) return;
        Hub.ops().rename(source.id(), result.paths());
        begun.run();
        close();
    }

    @Override
    protected boolean press(Press p) {
        if (!p.is(Press.Key.X)) return false;
        go();
        return true;
    }

    @Override
    protected List<Hints.Hint> hints(boolean second) {
        if (second) return Collections.emptyList();
        return result.changes == 0 ? Hints.of("B", "Cancel") : Hints.of("X", "Rename " + Texts.number(result.changes), "B", "Cancel");
    }

    private final class Preview extends Lines.Adapter {
        private final Kit k;

        Preview(Kit k) {
            this.k = k;
        }

        @Override
        public int count() {
            return result.lines.size();
        }

        @Override
        public int height(int kind, int width) {
            return Row.height(k, false);
        }

        @Override
        public Object id(int i) {
            return result.lines.get(i).item.path;
        }

        @Override
        public View make(Kit kit, int kind) {
            return k.row(Icons.FILE, "", null);
        }

        @Override
        public void bind(View v, int i) {
            BatchRename.Line l = result.lines.get(i);
            Row r = (Row) v;
            Kind kind = Kind.of(l.item);
            if (kind == Kind.FOLDER) r.solidIcon(Icons.of(kind), k.look.kind(kind));
            else r.icon(Icons.of(kind), k.look.kind(kind));
            boolean bad = l.changes() && !l.works();
            r.title(bad ? l.item.name : l.name).noteInk(bad ? k.look.bad : 0);
            r.note(l.taken ? "“" + l.name + "” is there already" : bad ? Where.fault(l.fault) : l.changes() ? "was " + l.item.name : "stays as it is");
            r.endIcon(bad ? Icons.WARNING : l.changes() ? Icons.CHECK : null);
        }

        @Override
        public String hint(int i) {
            return null;
        }
    }
}
