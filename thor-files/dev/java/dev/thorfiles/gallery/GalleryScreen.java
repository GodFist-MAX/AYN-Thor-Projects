package dev.thorfiles.gallery;

import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;

import dev.thorfiles.app.Deck;
import dev.thorfiles.app.Registry;
import dev.thorfiles.app.Screen;
import dev.thorfiles.app.Secrets;
import dev.thorfiles.app.Sign;
import dev.thorfiles.fs.Kind;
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
import dev.thorfiles.ui.Password;
import dev.thorfiles.ui.Press;
import dev.thorfiles.ui.Say;
import dev.thorfiles.ui.Texts;
import dev.thorfiles.ui.Tile;
import dev.thorfiles.ui.Type;
import dev.thorfiles.ui.Work;

import java.time.DayOfWeek;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Every element of the kit: on one display those of a form, on the other a long grid. */
final class GalleryScreen extends Screen {
    private final Set<Integer> marked = new HashSet<>();
    private String typed = "holiday notes.txt";
    private Lines grid;

    @Override
    protected String title() {
        return "Gallery";
    }

    @Override
    protected void attach(ViewGroup top, ViewGroup bottom) {
        Kit k = Kit.of(top);
        View form = k.scroll(k.pad(k.column(buttons(k), fields(k), lines(k), signals(k)), 14, 10));
        grid = new Lines(k.pane(true), new Tiles(k.pane(true)));
        grid.cells(k.dp(112));
        if (bottom != null) {
            Kit.fill(top, form);
            Kit.fill(bottom, grid);
        } else {
            LinearLayout l = new LinearLayout(k.context);
            l.addView(form, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1));
            l.addView(grid, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1));
            Kit.fill(top, l);
        }
        top.setBackgroundColor(k.look.ground);
        if (bottom != null) bottom.setBackgroundColor(k.look.ground);
    }

    private View buttons(Kit k) {
        Btn off = k.button("Off", () -> { });
        off.enabled(false);
        Btn on = k.button(Icons.STAR, "On", () -> { });
        on.on(true);
        return k.column(
                k.head("Buttons"),
                k.flow(k.mainButton(Icons.CHECK, "Main", () -> Say.it("Main")),
                        k.button("Plain", () -> Say.it("3 files in the trash", "Undo", () -> Say.it("They are back."))),
                        k.dangerButton(Icons.TRASH, "Danger", this::danger), on, off,
                        k.button(Icons.MENU, "Menu", this::menu), k.button(Icons.EDIT, "Form", this::form),
                        k.iconButton(Icons.SHARE, "Share", () -> Say.it("Share")), k.toolButton(Icons.COPY, "Copy", () -> Say.it("Copy")).badge("3")));
    }

    private View fields(Kit k) {
        Chips types = k.chips(true, s -> Say.it("Types: " + s));
        types.add("image", "Pictures", Icons.IMAGE, true).add("video", "Videos", Icons.VIDEO, false).add("audio", "Music", Icons.AUDIO, false);
        Field name = k.field("Name", typed).onChange(s -> typed = s);
        return k.column(k.head("Fields"), name, k.gap(10), k.field("Address", "smb://nas.local/media").mono().error("This server doesn't answer."), k.gap(10),
                k.amount("Larger than", 250_000_000, b -> Say.it(Texts.exactSize(b))), k.gap(10), types, k.gap(10),
                k.days(EnumSet.of(DayOfWeek.MONDAY, DayOfWeek.FRIDAY), d -> Say.it("Days: " + d)), k.gap(6),
                k.fold("More options", false, k.text(Type.MONO, "SHA256:5yX0aL2c9GkF8d3nP7qRtUvWxYzAbCdEfGhIjKlMnOp")));
    }

    private View lines(Kit k) {
        return k.column(k.head("Lines"),
                k.card(k.toggle("A switch", "With a second line", true, b -> { }),
                        k.choice("One of several", null, new String[] {"Ask me", "Skip", "Replace", "Keep both"}, 0, i -> { }),
                        k.slide("A value", 0, 3600, 10, 754, s -> Texts.length(s * 1000), (v, done) -> { }),
                        k.clock("A time", 20 * 60, m -> { }),
                        k.link(Icons.SERVER, "A way to somewhere else", "nas.local", () -> Say.it("There")),
                        k.row(Icons.STORAGE, "Internal storage", "The second line of a row with a bar").part(0.7).end("120 GB")));
    }

    private View signals(Kit k) {
        Bar unknown = k.bar(-1);
        LinearLayout inks = k.column(k.text(Type.BODY, "Good: everything is there", k.look.good), k.text(Type.BODY, "Warning: almost full", k.look.warn),
                k.text(Type.BODY, "Bad: it is damaged", k.look.bad), k.text(Type.HUGE, "482 913", k.accent));
        return k.column(k.head("Progress and signals"), k.bar(0.42), k.gap(10), unknown, k.gap(10),
                k.flow(k.button("A job of 10 seconds", this::job), k.button("A secret", this::secret), k.button("Ask in the background", this::ask),
                        k.button("Choose a folder", () -> Deck.chooseFolder("Copy to", null, s -> Say.it(s.toString()))),
                        k.button("Save as", () -> Deck.saveAs("Save as", Deck.front().spot(), "new.txt", s -> Say.it(s.toString())))),
                k.gap(10), inks);
    }

    private void menu() {
        new Menu("A very long name of a file that needs more than one line in this menu.tar.gz").note("1.2 MB, today").icon(Icons.ARCHIVE, 0)
                .add(Icons.COPY, "Copy to the other pane", Press.second(Press.Key.A), () -> Say.it("Copied")).line()
                .head("Sort by").check("Name", true, () -> { }).check("Size", false, () -> { })
                .sub(Icons.MORE, "More", new Menu("More").add(Icons.INFO, "Details", () -> Say.it("Details")))
                .off(Icons.UNPACK, "Unpack", "Part 3 is missing").danger(Icons.TRASH, "Delete", Press.second(Press.Key.Y), () -> Say.it("Deleted")).show();
    }

    private void danger() {
        new Ask("Trust this server?").icon(Icons.WARNING).text("Its key is a different one than last time. Someone may be listening in.")
                .mono("SHA256:5yX0aL2c9GkF8d3nP7qRtUvWxYzAbCdEfGhIjKlMnOp").toggle("Don't ask again", false, b -> { }).danger("Trust it", () -> Say.it("Trusted"))
                .cancel("Don't connect").show();
    }

    private void form() {
        String[] name = {""};
        Password[] password = new Password[1];
        new Ask("New vault").view(k -> k.field("Name", name[0]).onChange(s -> name[0] = s)).view(k -> password[0] = k.password("Password"))
                .mainIf("Make it", () -> {
                    if (password[0].chars().length >= 8) return true;
                    password[0].error("Take at least 8 characters.");
                    return false;
                }).cancel("Cancel").show();
    }

    private void job() {
        Registry.get().jobs().start("Counting", (p, stop) -> {
            p.total(100, -1);
            for (int i = 0; i <= 100; i++) {
                stop.check();
                p.done(i, -1);
                p.now(i + " of 100");
                try {
                    Thread.sleep(100);
                } catch (InterruptedException e) {
                    return;
                }
            }
        });
    }

    private void secret() {
        Work.run(stop -> {
            String before = Secrets.text("gallery/sample");
            Secrets.put("gallery/sample", "secret " + System.currentTimeMillis() % 100000);
            return before + " → " + Secrets.text("gallery/sample");
        }, Say::it, Say::failed);
    }

    /** A question from a background thread, as a copy has it. A sign says that somebody waits. */
    private void ask() {
        Sign sign = new Sign(Icons.COPY, () -> Say.it("This would open the queue.")).text("1 question").warning(true).show();
        Work.run(stop -> {
            try {
                Ask a = new Ask("photo.jpg is there already").main("Keep both", null).button("Skip", null).cancel("Stop");
                return a.answer(stop);
            } finally {
                sign.hide();
            }
        }, i -> Say.it("Answer " + i), Say::failed);
    }

    private final class Tiles extends Lines.Adapter {
        private final Kit k;
        private final List<Kind> kinds = Arrays.asList(Kind.values());

        Tiles(Kit k) {
            this.k = k;
        }

        @Override
        public int count() {
            return 10_000;
        }

        @Override
        public int height(int kind, int width) {
            return Tile.height(k, width, true, false);
        }

        @Override
        public View make(Kit kit, int kind) {
            return k.tile();
        }

        @Override
        public void bind(View v, int i) {
            Kind kind = kinds.get(i % kinds.size());
            Icon icon = Icons.of(kind);
            Tile t = (Tile) v;
            if (kind == Kind.FOLDER) t.solidIcon(icon, k.accent);
            else t.icon(icon, k.look.kind(kind));
            t.title(kind.name().toLowerCase() + " number " + i + ".ext").marked(marked.contains(i)).marking(!marked.isEmpty());
            t.badge(kind == Kind.VIDEO ? Texts.length(i * 1000L) : null);
        }

        @Override
        public void click(int i) {
            if (marked.isEmpty()) Say.it("Number " + i);
            else hold(i);
        }

        @Override
        public void hold(int i) {
            if (!marked.remove(i)) marked.add(i);
            grid.bindAgain();
            changed();
        }

        @Override
        public boolean press(Press p, int i) {
            if (!p.is(Press.Key.X)) return false;
            hold(i);
            return true;
        }

        @Override
        public String bubble(int i) {
            return String.valueOf(i);
        }
    }

    @Override
    protected List<Hints.Hint> hints(boolean second) {
        return Hints.of("B", "Back", "X", marked.isEmpty() ? "Mark" : marked.size() + " marked");
    }
}
