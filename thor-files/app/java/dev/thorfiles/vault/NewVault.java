package dev.thorfiles.vault;

import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;

import dev.thorfiles.app.Deck;
import dev.thorfiles.app.Screen;
import dev.thorfiles.app.Volumes;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.ui.Ask;
import dev.thorfiles.ui.Bar;
import dev.thorfiles.ui.Btn;
import dev.thorfiles.ui.Field;
import dev.thorfiles.ui.Hints;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.ui.Kit;
import dev.thorfiles.ui.Row;
import dev.thorfiles.ui.Say;
import dev.thorfiles.ui.Stage;
import dev.thorfiles.ui.Stages;
import dev.thorfiles.ui.Type;
import dev.thorfiles.ui.Work;

import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;

/** Makes a vault. What it can do and what it can't stands beside the form, before there is anything to lose. */
final class NewVault extends Screen {
    static final int LEAST = 8;

    private final Vaults vaults;
    private final Consumer<VaultSource> then;
    private final NewPassword password = new NewPassword(LEAST);
    private Spot place = new Spot(Volumes.all().get(0), "/");
    private String name = "Vault";
    private boolean knows, working, started;
    private Field field;
    private Row where;
    private Btn make;
    private Bar bar;

    /** Then gets the new vault, unlocked. With null, the vault opens in the pane. */
    NewVault(Vaults vaults, Consumer<VaultSource> then) {
        this.vaults = vaults;
        this.then = then;
    }

    @Override
    protected String title() {
        return "New vault";
    }

    @Override
    protected boolean isPrivate() {
        return true;
    }

    @Override
    protected void attach(ViewGroup top, ViewGroup bottom) {
        Kit k = Kit.of(top);
        top.setBackgroundColor(k.look.ground);
        if (bottom != null) {
            // Each display has a context of its own, and the handles of a text field need the right one.
            Kit b = Kit.of(bottom).pane(true);
            Kit.fill(top, new Reading(k, k.pad(k.column(heading(k), words(k)), 6, 12)));
            Kit.fill(bottom, b.scroll(b.pad(form(b), 4, 10)));
            bottom.setBackgroundColor(b.look.ground);
            // The form is down there, so the buttons start there too.
            if (!started) bottom.post(() -> Stages.use(Stage.of(bottom)));
        } else if (top.getResources().getConfiguration().screenWidthDp >= 720) {
            LinearLayout l = new LinearLayout(k.context);
            View words = new Reading(k, k.pad(k.column(heading(k), words(k)), 6, 12)), form = k.scroll(k.pad(form(k), 6, 12));
            for (View half : new View[] {words, form}) l.addView(half, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1));
            Kit.fill(top, l);
        } else {
            Kit.fill(top, k.scroll(k.pad(k.column(heading(k), form(k), k.gap(10), words(k)), 4, 10)));
        }
        started = true;
    }

    /** The text beside the form would come before it. */
    @Override
    protected View first(boolean second) {
        return second == Deck.onBoth() ? field : null;
    }

    private static View heading(Kit k) {
        return k.pad(k.text(Type.TITLE, "New vault"), 14, 4);
    }

    private static LinearLayout words(Kit k) {
        LinearLayout l = k.column(k.head("A folder that only you can open"));
        say(k, l, "Everything in a vault is encrypted: the files, their names and the folders. Without the password nobody can read any of it,"
                + " not on this device, not on a card that was taken out, and not in a copy of the vault.", k.look.text);
        l.addView(k.head("If you forget the password"));
        say(k, l, "Nobody can open the vault then, and everything in it is lost. There is no other way in, for you as little as for anybody else."
                + " Write the password down and keep it where you keep important papers.", k.look.warn);
        l.addView(k.head("What a vault can't do"));
        say(k, l, "It doesn't hide that there is a vault, how many files are in it, and roughly how large they are.", k.look.text);
        say(k, l, "A file that you move in leaves no copy that can be seen. But flash storage can keep old contents for a while in places that no app reaches."
                + " What is stored in the vault from the start leaves nothing like that behind.", k.look.text);
        l.addView(k.head("A backup"));
        say(k, l, "Copy the vault's whole folder to a card or a computer. The copy opens with the same password, on any device with this app."
                + " The next time, replace that copy or keep both, but never merge the two.", k.look.text);
        return l;
    }

    private static void say(Kit k, LinearLayout to, String s, int ink) {
        to.addView(k.pad(k.text(Type.BODY, s, ink), 14, 4));
    }

    private LinearLayout form(Kit k) {
        field = k.field("Name of the vault", name).onChange(s -> name = s);
        make = k.mainButton(Icons.SAFE, "", this::make);
        bar = k.bar(-1);
        where = k.link(Icons.FOLDER, "Where", VaultPage.where(place), this::choose);
        LinearLayout l = k.column(
                k.pad(k.column(field), 14, 4),
                where,
                k.pad(password.make(k, () -> { }), 14, 4),
                k.pad(k.text(Type.NOTE, "What counts is the length. Four or five words that don't belong together are easy to remember and hard to guess.", k.look.dim), 14, 4),
                k.toggle("I know that nobody can recover a forgotten password", null, knows, b -> {
                    knows = b;
                    show();
                }),
                k.pad(k.column(k.flow(make), k.gap(12), bar), 14, 8));
        show();
        return l;
    }

    private void show() {
        make.enabled(knows && !working);
        make.label(working ? "Making the vault…" : "Make the vault");
        bar.setVisibility(working ? View.VISIBLE : View.INVISIBLE);
    }

    private void choose() {
        Deck.chooseFolder("Where should the vault be?", place, s -> {
            try {
                Vaults.real(s);
            } catch (SourceException e) {
                Say.failed(e);
                return;
            }
            place = s;
            where.note(VaultPage.where(place));
        });
    }

    private void make() {
        if (working) return;
        String called = name.trim();
        field.error(null);
        if (!FilePath.isName(called)) {
            NewPassword.wrong(field, "Please type a name without /.");
            return;
        }
        char[] typed = password.take();
        if (typed == null) return;
        working = true;
        show();
        Spot in = place;
        Work.run(stop -> {
            try {
                return vaults.create(in, called, typed);
            } finally {
                Arrays.fill(typed, '\0');
            }
        }, this::made, e -> {
            working = false;
            show();
            SourceException.Kind kind = SourceException.kind(e);
            if (kind == SourceException.Kind.EXISTS || kind == SourceException.Kind.BAD_NAME) NewPassword.wrong(field, Say.why(e));
            else Say.failed(e);
        });
    }

    private void made(VaultSource v) {
        password.wipe();
        close();
        Runnable open = () -> {
            if (then != null) then.accept(v);
            else Deck.show(new Spot(v, "/"));
        };
        if (!Finger.ready()) {
            open.run();
            return;
        }
        new Ask("Open it with your fingerprint too?").icon(Icons.FINGERPRINT)
                .text("The password works as before, and you still need it: on other devices, and when the fingerprints on this one change. Everybody whose finger this device knows can open the vault then.")
                .main("Use the fingerprint", () -> vaults.useFinger(v, open)).cancel("Only the password").onCancel(open).show();
    }

    /** It takes a few seconds, and there is nothing that could be stopped. */
    @Override
    protected boolean back() {
        return !working;
    }

    @Override
    protected List<Hints.Hint> hints(boolean second) {
        return second ? super.hints(true) : Hints.of("B", "Back");
    }
}
