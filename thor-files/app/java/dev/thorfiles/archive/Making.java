package dev.thorfiles.archive;

import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import dev.thorfiles.app.Deck;
import dev.thorfiles.app.Jobs;
import dev.thorfiles.app.Pick;
import dev.thorfiles.app.Registry;
import dev.thorfiles.app.Screen;
import dev.thorfiles.app.Volumes;
import dev.thorfiles.archive.Packer.Kind;
import dev.thorfiles.archive.Packer.Level;
import dev.thorfiles.fs.Can;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.Sources;
import dev.thorfiles.fs.Space;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.fs.StopSwitch;
import dev.thorfiles.ui.Amount;
import dev.thorfiles.ui.Ask;
import dev.thorfiles.ui.Btn;
import dev.thorfiles.ui.Choice;
import dev.thorfiles.ui.Field;
import dev.thorfiles.ui.Hints;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.ui.Kit;
import dev.thorfiles.ui.Menu;
import dev.thorfiles.ui.Password;
import dev.thorfiles.ui.Press;
import dev.thorfiles.ui.Row;
import dev.thorfiles.ui.Say;
import dev.thorfiles.ui.Texts;
import dev.thorfiles.ui.Type;
import dev.thorfiles.ui.Work;

import java.io.IOException;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/** Asks what an archive should be like, and has it made. */
final class Making extends Screen {
    private static final String KIND = "make-kind", LEVEL = "make-level", TEST = "make-test";
    private static final Kind[] KINDS = {Kind.ZIP, Kind.SEVEN, Kind.TAR_GZ, Kind.TAR_XZ, Kind.TAR};
    private static final String[] KIND_NOTES = {"Every device can open it", "Smaller, and a password can hide the names too",
            "For Linux and macOS, quick to make", "For Linux and macOS, small but slow to make", "For Linux and macOS, not packed"};
    private static final Level[] LEVELS = Level.values();
    private static final String[] LEVEL_NAMES = {"Not packed", "Fast", "Normal", "As small as it gets"}, LEVEL_NOTES = {
            "Right for photos and videos, which don't get smaller", "Quicker, but a little larger", "Right for most files", "Takes the longest"};
    /** The last one is for a size of one's own. */
    private static final long[] PARTS = {0, 10_000_000, 25_000_000, 100_000_000, 700_000_000, 4_000_000_000L, -1};
    private static final String[] PART_NAMES = {"No, one file", "10 MB each", "25 MB each", "100 MB each", "700 MB each", "4 GB each", "Another size"};
    private static final int MOST_PARTS = 999, MOST_ROWS = 200;
    /** What the file systems of most cards don't take. */
    private static final Pattern ODD = Pattern.compile("[\\\\:*?\"<>|]");

    private final Spot from;
    private final List<String> paths;
    private final int items;
    private final StopSwitch counting;
    private Spot to;
    private String name;
    private int kind, level, parts;
    private long ownPart = 50_000_000;
    private boolean hide = true, test;
    private char[] password = {};
    /** How much goes in. Files is -1 as long as nobody knows. */
    private long bytes, files = -1;
    private Space space;
    private boolean started;

    private Kit k;
    private Field nameField;
    private Password first, second;
    private Choice kindRow;
    /** The second one is for kinds that are always packed: a .tar.gz that isn't packed is a .tar. */
    private Choice levelRow, packedRow;
    private Row folder;
    private View secrets, noSecrets, hideRow, own;
    private TextView summary;
    private Btn make;

    /** Both spots are held already. */
    private Making(Spot from, List<String> paths, Spot to, int kind, String name) {
        this.from = from;
        this.paths = paths;
        this.to = to;
        this.kind = kind;
        this.name = name;
        items = paths.size();
        level = (int) Math.max(0, Math.min(LEVELS.length - 1, Inside.prefs().number(LEVEL, Level.NORMAL.ordinal())));
        test = Inside.prefs().is(TEST, !to.source.can().contains(Can.FAR));
        counting = Work.run(this::count, x -> { }, e -> { });
        look();
    }

    /** Opens the screen for what is chosen in a pane. */
    static void ask(Pick p) {
        int kind = (int) Math.max(0, Math.min(KINDS.length - 1, Inside.prefs().number(KIND, 0)));
        FileItem one = p.one();
        String stem = one == null ? p.spot().name() : one.folder ? one.name : Formats.stem(one.name);
        Spot target = Unpacking.writable(p.spot()) ? p.spot() : Unpacking.writable(p.other) ? p.other : new Spot(Volumes.all().get(0), "/");
        Work.run(stop -> {
            Spot from = p.spot().hold(), to = target.hold();
            String name = stem.isEmpty() || p.folder.equals("/") && one == null ? "Archive" : stem;
            try {
                name = free(to, name, KINDS[kind], stop);
            } catch (IOException e) {
                // Whoever looks at the screen hears about it there.
                name += "." + KINDS[kind].ending;
            }
            return new Making(from, p.paths(), to, kind, name);
        }, Deck::open, Say::failed);
    }

    /** A name with this ending that nothing in the folder has yet. */
    private static String free(Spot in, String stem, Kind kind, Stop stop) throws IOException {
        for (int n = 1; ; n++) {
            String name = (n == 1 ? stem : stem + " (" + n + ")") + "." + kind.ending;
            if (!taken(in, name, stop)) return name;
        }
    }

    private static boolean taken(Spot in, String name, Stop stop) throws IOException {
        for (String s : new String[] {name, Packer.first(name, 1)}) {
            if (Deck.ask(in.source, () -> in.source.stat(FilePath.join(in.path, s), stop), stop) != null) return true;
        }
        return false;
    }

    // What goes in and what there is room for.

    private Void count(Stop stop) throws IOException {
        long[] sum = new long[2];
        for (String p : paths) {
            FileItem i = from.source.stat(p, stop);
            if (i != null) count(i, sum, 0, stop);
        }
        Work.main(() -> {
            bytes = sum[0];
            files = sum[1];
            sum();
        });
        return null;
    }

    private void count(FileItem i, long[] sum, int depth, Stop stop) throws IOException {
        if (!i.folder) {
            sum[0] += Math.max(0, i.size);
            sum[1]++;
        } else if (depth < 200) {
            from.source.list(i.path, f -> {
                try {
                    count(f, sum, depth + 1, stop);
                } catch (IOException e) {
                    // The archive goes on without such a folder too.
                }
            }, stop);
            stop.check();
        }
    }

    private void look() {
        space = null;
        Spot at = to;
        Work.run(stop -> at.source.space(at.path, stop), s -> {
            if (at != to) return;
            space = s;
            sum();
        }, e -> { });
    }

    private long part() {
        return parts == PARTS.length - 1 ? ownPart : PARTS[parts];
    }

    /** The line at the bottom. */
    private void sum() {
        if (summary == null) return;
        String in = files < 0 ? Texts.count(items, "item", "items") : Texts.count(files, "file", "files") + ", " + Texts.size(bytes);
        String warning = null;
        boolean large = space != null && space.biggestFile > 0 && bytes > space.biggestFile && part() == 0;
        if (space != null && space.free >= 0 && bytes > space.free) warning = "Only " + Texts.size(space.free) + " are free there.";
        else if (large) warning = "A file there can't be larger than " + Texts.size(space.biggestFile) + ". Parts can help.";
        else if (isPrivate() && !to.source.can().contains(Can.PRIVATE)) warning = "It won't lie in “" + from.source.name() + "” any more. Give it a password.";
        else if (space != null && space.free >= 0) in += ". " + Texts.size(space.free) + " are free there.";
        summary.setText(warning == null ? in : in + ". " + warning);
        summary.setTextColor(warning == null ? k.look.dim : k.look.warn);
    }

    // The screen.

    @Override
    protected boolean both() {
        return false;
    }

    @Override
    protected String title() {
        return "Make an archive";
    }

    @Override
    protected Spot spot() {
        return from;
    }

    @Override
    protected List<Hints.Hint> hints(boolean second) {
        return Hints.of("X", "Make it", "B", "Back");
    }

    @Override
    protected boolean press(Press p) {
        if (!p.is(Press.Key.X) || Field.typing()) return false;
        start();
        return true;
    }

    @Override
    protected View first(boolean second) {
        return make;
    }

    @Override
    protected void attach(ViewGroup top, ViewGroup bottom) {
        k = Kit.of(top);
        top.setBackgroundColor(k.look.ground);
        boolean wide = k.context.getResources().getConfiguration().screenWidthDp >= 720;
        LinearLayout what = k.column(what()), how = k.column(how());
        View form;
        if (wide) {
            LinearLayout l = k.line(k.grow(k.pad(what, 0, 0)), k.gap(20), k.grow(k.pad(how, 0, 0)));
            l.setGravity(Gravity.TOP);
            form = l;
        } else {
            form = k.column(what, k.gap(8), how);
        }
        summary = k.text(Type.NOTE, "", k.look.dim);
        make = k.mainButton(Icons.PACK, "Make it", this::start);
        LinearLayout end = k.line(k.grow(summary), k.gap(12), k.button("Cancel", this::close), k.gap(8), make);
        end.setBackgroundColor(k.look.bar);
        Kit.fill(top, k.column(k.pad(k.line(k.text(Type.TITLE, "Make an archive")), 16, 10), k.growDown(k.scroll(k.pad(form, 16, 4))), k.pad(end, 16, 8)));
        update();
    }

    private View[] what() {
        nameField = k.field("Name", name).onChange(s -> name = s).selectStem();
        String[] names = new String[KINDS.length];
        for (int i = 0; i < names.length; i++) names[i] = "." + KINDS[i].ending;
        kindRow = k.choice("Kind", KIND_NOTES[kind], names, kind, this::kind);
        kindRow.run(this::kinds);
        folder = k.link(Icons.FOLDER, "Into", "", () -> Deck.chooseFolder("Where should it go?", to, this::into));
        levelRow = levels(0);
        packedRow = levels(1);
        return new View[] {nameField, k.gap(8), kindRow, levelRow, packedRow, folder,
                k.toggle("Test it at the end", "Reads all of it once more, so that you can rely on it", test, b -> Inside.prefs().put(TEST, test = b))};
    }

    /** Without the first ones. */
    private Choice levels(int first) {
        return k.choice("How small", null, Arrays.copyOfRange(LEVEL_NAMES, first, LEVEL_NAMES.length), level - first, i -> {
            level = first + i;
            Inside.prefs().put(LEVEL, level);
            update();
        });
    }

    private View[] how() {
        first = k.password("Password, if it should have one");
        second = k.password("The same password again");
        secrets = k.column(first, k.gap(8), second, k.gap(4));
        hideRow = k.toggle("Hide the names too", "Without the password nobody sees what is in it", hide, b -> hide = b);
        noSecrets = k.row(Icons.UNLOCK, "No password", "Only a .zip or a .7z can have one");
        Amount a = k.amount("Size of each part", ownPart, b -> {
            ownPart = b;
            sum();
        });
        own = k.column(k.gap(4), a);
        return new View[] {secrets, noSecrets, hideRow, k.choice("In parts", "For mail, or for cards that don't take large files", PART_NAMES, parts, i -> {
            parts = i;
            update();
        }), own};
    }

    private void update() {
        Kind now = KINDS[kind];
        secrets.setVisibility(now.locks() ? View.VISIBLE : View.GONE);
        noSecrets.setVisibility(now.locks() ? View.GONE : View.VISIBLE);
        hideRow.setVisibility(now == Kind.SEVEN ? View.VISIBLE : View.GONE);
        boolean packed = now == Kind.TAR_GZ || now == Kind.TAR_XZ;
        levelRow.setVisibility(packed || now == Kind.TAR ? View.GONE : View.VISIBLE);
        levelRow.set(level);
        levelRow.note(LEVEL_NOTES[level]);
        packedRow.setVisibility(packed ? View.VISIBLE : View.GONE);
        packedRow.set(level - 1);
        packedRow.note(LEVEL_NOTES[Math.max(1, level)]);
        own.setVisibility(parts == PARTS.length - 1 ? View.VISIBLE : View.GONE);
        kindRow.note(KIND_NOTES[kind]);
        folder.note(to.path.equals("/") ? to.source.name() : to.source.name() + to.path);
        sum();
    }

    /** All of them with what they are good for. */
    private void kinds() {
        Menu m = new Menu("Kind");
        for (int i = 0; i < KINDS.length; i++) {
            int at = i;
            m.check("." + KINDS[i].ending + ": " + KIND_NOTES[i].substring(0, 1).toLowerCase(Locale.ROOT) + KIND_NOTES[i].substring(1), i == kind, () -> {
                kindRow.set(at);
                kind(at);
            });
        }
        m.show();
    }

    private void kind(int i) {
        String old = "." + KINDS[kind].ending, now = "." + KINDS[i].ending;
        kind = i;
        Inside.prefs().put(KIND, i);
        if (name.toLowerCase(Locale.ROOT).endsWith(old)) nameField.set(name = name.substring(0, name.length() - old.length()) + now);
        update();
    }

    private void into(Spot s) {
        Work.run(stop -> s.hold(), held -> {
            if (!isOpen()) {
                letGo(held);
                return;
            }
            letGo(to);
            to = held;
            look();
            if (k != null) update();
        }, Say::failed);
    }

    private static void letGo(Spot s) {
        Work.run(s::release);
    }

    @Override
    protected void closed() {
        counting.stop();
        Arrays.fill(password, '\0');
        letGo(from);
        letGo(to);
    }

    // The start.

    private void start() {
        if (started) return;
        Kind now = KINDS[kind];
        String n = name.trim();
        if (!n.toLowerCase(Locale.ROOT).endsWith("." + now.ending)) n += "." + now.ending;
        if (!FilePath.isName(n) || n.length() == now.ending.length() + 1) {
            nameField.error("It needs a name without a slash.");
            return;
        }
        if (to.source.file("/") != null && ODD.matcher(n).find()) {
            nameField.error("These can't be in a name here: \\ : * ? \" < > |");
            return;
        }
        long part = part();
        if (part < 0 || part > 0 && part < 64_000) {
            Say.it("A part needs at least 64 kB.");
            return;
        }
        if (part > 0 && bytes / part > MOST_PARTS) {
            Say.it("That would be more than " + MOST_PARTS + " parts. Please take larger ones.");
            return;
        }
        char[] p = now.locks() ? first.chars() : new char[0], again = now.locks() ? second.chars() : p;
        boolean same = Arrays.equals(p, again);
        if (again != p) Arrays.fill(again, '\0');
        if (!same) {
            Arrays.fill(p, '\0');
            second.error("This isn't the same password.");
            return;
        }
        started = true;
        String wanted = n;
        Spot into = to;
        Work.run(stop -> taken(into, wanted, stop), there -> {
            started = false;
            if (there) {
                Arrays.fill(p, '\0');
                nameField.error("There is a file with this name already.");
                return;
            }
            Packer.Options o = new Packer.Options();
            o.kind = now;
            o.level = LEVELS[level];
            o.password = p.length == 0 ? null : p;
            o.hideNames = hide;
            o.part = part;
            go(o, wanted, into);
        }, e -> {
            started = false;
            Arrays.fill(p, '\0');
            Say.failed(e);
        });
    }

    private void go(Packer.Options o, String name, Spot into) {
        boolean hidden = from.source.can().contains(Can.PRIVATE) || into.source.can().contains(Can.PRIVATE), check = test;
        String source = from.source.id(), target = into.source.id(), folder = into.path;
        List<String> what = paths;
        first.wipe();
        second.wipe();
        close();
        Registry.get().jobs().start(hidden ? "Making an archive" : "Making “" + name + "”",
                (progress, stop) -> make(source, what, target, folder, name, o, hidden, check, progress, stop));
    }

    private static void make(String source, List<String> paths, String target, String folder, String name, Packer.Options o, boolean hidden, boolean check,
            Jobs.Progress progress, Stop stop) throws IOException {
        FileSource from = null, to = null;
        try {
            from = Sources.hold(source);
            to = Sources.hold(target);
            Packer p = new Packer(from, paths, to, folder, name, o);
            long[] all = new long[2];
            p.run(new Packer.Way() {
                @Override
                public void total(long b, long f) {
                    all[0] = b;
                    all[1] = f;
                    progress.total(check ? b + p.bytes() : b, check ? f + p.count() : f);
                }

                @Override
                public void done(long b, long f) {
                    progress.done(b, f);
                }

                @Override
                public void now(String s) {
                    if (!hidden) progress.now(s);
                }
            }, Deck::ask, stop);
            Spot made = new Spot(to, p.made().get(0));
            Checkup c = check ? Testing.read(made, o.password, hidden, all[0], all[1], progress, stop) : null;
            Work.main(() -> show(name, made.save(), p, c));
        } finally {
            if (o.password != null) Arrays.fill(o.password, '\0');
            if (from != null) Sources.release(from);
            if (to != null) Sources.release(to);
        }
    }

    private static void show(String name, String made, Packer p, Checkup c) {
        if (c != null && !(c.bad.isEmpty() && c.fault() == null)) {
            Testing.show(name, c);
            return;
        }
        String ready = "“" + name + "” is ready" + (c == null ? "" : " and tested") + ": " + Texts.count(p.files(), "file", "files") + ", " + Texts.size(p.size())
                + (p.made().size() > 1 ? " in " + p.made().size() + " parts." : ".");
        if (p.left().isEmpty()) {
            Say.it(ready, "Show", () -> Work.run(stop -> Spot.parse(made), Deck::showItem, Say::failed));
            return;
        }
        int n = p.left().size();
        new Ask(Texts.count(n, "thing isn't", "things aren't") + " in “" + name + "”").icon(Icons.WARNING).text(ready).view(k -> {
            LinearLayout l = k.column();
            for (int i = 0; i < n && i < MOST_ROWS; i++) l.addView(k.row(Icons.WARNING, p.left().get(i).name, p.left().get(i).why));
            if (n > MOST_ROWS) l.addView(k.row(null, "And " + (n - MOST_ROWS) + " more", null));
            return l;
        }).main("OK", null).show();
    }
}
