package dev.thorfiles.gallery;

import android.view.KeyEvent;
import android.view.ViewGroup;

import dev.thorfiles.app.Action;
import dev.thorfiles.app.Deck;
import dev.thorfiles.app.Form;
import dev.thorfiles.app.Gate;
import dev.thorfiles.app.Opener;
import dev.thorfiles.app.Opening;
import dev.thorfiles.app.Part;
import dev.thorfiles.app.Place;
import dev.thorfiles.app.PlaceGroup;
import dev.thorfiles.app.Prefs;
import dev.thorfiles.app.Registry;
import dev.thorfiles.app.Screen;
import dev.thorfiles.app.SettingsPage;
import dev.thorfiles.app.Tool;
import dev.thorfiles.app.Volumes;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.Kind;
import dev.thorfiles.ui.Icon;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.ui.Kit;
import dev.thorfiles.ui.Press;
import dev.thorfiles.ui.Say;
import dev.thorfiles.ui.Type;

import java.util.Arrays;
import java.util.List;

/**
 * Everything of the kit and of the registry once, to look at and to copy from. Only in builds with {@code DEV=1}:
 * {@code DEV=1 ./build.sh}.
 */
public final class GalleryPart implements Part {
    private static Prefs prefs() {
        return Prefs.of("gallery");
    }

    /** What a real part brings along is better than what this one has. */
    private static boolean has(String part) {
        try {
            Class.forName("dev.thorfiles." + part);
            return true;
        } catch (ClassNotFoundException e) {
            return false;
        }
    }

    @Override
    public void register(Registry r) {
        r.tool(new Tool("gallery", "Gallery", "Everything of the kit", Icons.PALETTE, state -> new GalleryScreen()));
        r.action(Action.onItems("gallery.name", "Say the name", Icons.INFO).group(Action.Group.MORE).button(Press.second(Press.Key.L3))
                .key(KeyEvent.KEYCODE_G, true).label(p -> p.one() == null ? "Say how many" : "Say the name")
                .run(p -> Say.it(p.one() == null ? p.items.size() + " files" : p.one().name)));
        r.opener(new Bytes());
        r.places(new Samples());
        r.settings(new Page());
        if (!has("vault.VaultPart")) r.gate(new Door());
        r.thumbs(new Pictures());
        if (!has("ops.OpsPart")) r.jobs(new TryJobs());
        Remote.start(Deck.context());
        Displays.watch();
    }

    /** Opens everything, as what is left when nobody else can. */
    private static final class Bytes implements Opener {
        @Override
        public String id() {
            return "gallery.bytes";
        }

        @Override
        public String name() {
            return "First bytes";
        }

        @Override
        public Icon icon() {
            return Icons.CODE;
        }

        @Override
        public int fits(FileItem file, byte[] head) {
            return Kind.of(file) == Kind.TEXT ? 60 : head == null ? 0 : 20;
        }

        @Override
        public Screen open(Opening what) {
            return new BytesScreen(what);
        }
    }

    private static final class Samples extends PlaceGroup {
        private int more;

        Samples() {
            super("gallery", "Samples");
        }

        @Override
        public List<Place> places() {
            return Arrays.asList(
                    new Place("nas", "A server", Icons.SERVER).warning("Doesn't answer").at(Volumes.INTERNAL, "/Download")
                            .menu(m -> m.add(Icons.EDIT, "Edit", () -> Say.it("Edit")).danger(Icons.TRASH, "Remove", null, () -> Say.it("Removed"))),
                    new Place("more", "Added " + more + " times", Icons.STAR).run(() -> Say.it("A place can also do something.")));
        }

        @Override
        public String addLabel() {
            return "Add a sample";
        }

        @Override
        public void add() {
            more++;
            changed();
        }
    }

    private static final class Page implements SettingsPage {
        private int looks;

        @Override
        public String id() {
            return "gallery";
        }

        @Override
        public String name() {
            return "Gallery";
        }

        @Override
        public String note() {
            return "All sorts of lines";
        }

        @Override
        public Icon icon() {
            return Icons.PALETTE;
        }

        @Override
        public void build(Form f) {
            looks++;
            f.status(() -> "Built " + looks + " times, " + prefs().keys().size() + " values stored");
            f.toggle(prefs(), "toggle", true, "A switch", "With a second line", on -> f.update());
            f.choice(prefs(), "choice", "b", "One of several", null, f::update, "a", "The first", "b", "The second", "c", "The third");
            f.slide(prefs(), "slide", 50, 0, 100, 10, "A value", v -> v + " %", f::update);
            f.clock(prefs(), "clock", 20 * 60, "A time", f::update);
            f.head("The lock");
            f.text("A part can put a lock in front of the whole app.");
            f.toggle(prefs(), "screenshots", false, "Allow screenshots of private things", null, Deck::allowScreenshots);
            f.link(Icons.LOCK, "Lock", () -> "Closed " + Door.times + " times", () -> {
                Door.shut = true;
                Door.times++;
                Deck.gate();
            });
        }
    }

    private static final class Door implements Gate {
        private static boolean shut;
        private static int times;

        @Override
        public boolean closed() {
            return shut;
        }

        @Override
        public void attach(ViewGroup main, ViewGroup second) {
            Kit k = Kit.of(main);
            Kit.fill(main, k.empty(Icons.LOCK, "Locked", "Nothing of the app can be seen or used.", k.mainButton(Icons.UNLOCK, "Open", () -> {
                shut = false;
                Deck.gate();
            })));
            if (second != null) Kit.fill(second, k.pad(k.text(Type.BODY, "The other display is covered too."), 24, 24));
        }

        @Override
        public void detach() {
        }
    }
}
