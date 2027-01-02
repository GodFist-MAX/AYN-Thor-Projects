package dev.thorfiles.vault;

import android.view.ViewGroup;
import android.widget.LinearLayout;

import dev.thorfiles.app.Deck;
import dev.thorfiles.app.Jobs;
import dev.thorfiles.app.Registry;
import dev.thorfiles.app.Screen;
import dev.thorfiles.app.Volumes;
import dev.thorfiles.fs.Events;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.FileSink;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Sources;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.ui.Ask;
import dev.thorfiles.ui.Hints;
import dev.thorfiles.ui.Icon;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.ui.Kit;
import dev.thorfiles.ui.Menu;
import dev.thorfiles.ui.Say;
import dev.thorfiles.ui.Texts;
import dev.thorfiles.ui.Type;
import dev.thorfiles.ui.Work;
import dev.thorfiles.vault.VaultList.Known;

import java.io.Closeable;
import java.io.IOException;
import java.util.List;
import java.util.function.Function;

/** One vault: its lock, its password, its fingerprint, and a check of everything in it. */
final class VaultPage extends Screen {
    private static final int MOST = 200;

    private final Vaults vaults;
    private final VaultSource vault;
    private final Closeable heard;

    private VaultPage(Vaults vaults, VaultSource vault) {
        this.vaults = vaults;
        this.vault = vault;
        heard = vaults.onChange(() -> {
            if (vaults.get(vault.id()) == null) close();
            else again();
            changed();
        });
    }

    static VaultPage open(Vaults vaults, VaultSource vault) {
        VaultPage p = new VaultPage(vaults, vault);
        Deck.open(p);
        return p;
    }

    @Override
    protected String title() {
        return vault.name();
    }

    @Override
    protected boolean both() {
        return false;
    }

    /** The results of a check have the names of files in them. */
    @Override
    protected boolean isPrivate() {
        return vaults.checked(vault.id()) != null;
    }

    @Override
    protected void closed() {
        try {
            heard.close();
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }

    @Override
    protected List<Hints.Hint> hints(boolean second) {
        return second ? super.hints(true) : Hints.of("B", "Back");
    }

    @Override
    protected void attach(ViewGroup top, ViewGroup bottom) {
        Kit k = Kit.of(top);
        Known known = vaults.get(vault.id());
        if (known == null) return;
        boolean open = vault.isUnlocked();
        String trouble = Vaults.trouble(known), reading = vault.onlyReading();
        LinearLayout l = k.column();
        l.addView(k.pad(k.column(k.text(Type.TITLE, vault.name()), k.gap(2), k.text(Type.BODY, vaults.says(known), trouble == null ? k.look.dim : k.look.warn), k.gap(10),
                open ? k.flow(k.mainButton(Icons.FOLDER_LINES, "Open", this::show), k.button(Icons.LOCK, "Lock", () -> Vaults.lock(vault)))
                        : k.flow(k.mainButton(Icons.UNLOCK, "Unlock", () -> unlocked(this::show)))), 14, 6));
        if (reading != null) note(k, l, reading, k.look.warn);
        Checkup.Result r = vaults.checked(vault.id());
        if (r != null) result(k, l, r);

        l.addView(k.head("This vault"));
        finger(k, l);
        if (reading == null) l.addView(k.link(Icons.KEY, "Change the password", null, this::changePassword));
        l.addView(k.link(Icons.SHIELD, "Check the vault",
                reading == null ? "Reads every file, finds damage, and puts right what a crash has left behind" : "Reads every file and finds damage", this::check));
        Spot at = Volumes.spot(known.folder);
        if (trouble != null || at == null) l.addView(k.row(Icons.WARNING, "Where it was last", at == null ? known.folder.getPath() : where(at)));
        else l.addView(k.link(Icons.FOLDER, "Show the encrypted folder", where(at), () -> Deck.show(at)));
        l.addView(k.link(Icons.MINUS, "Take it off the list", "The vault stays where it is, with everything in it", this::forget));

        l.addView(k.head("A backup"));
        l.addView(k.pad(k.text(Type.NOTE, "Copy the encrypted folder as a whole, for example to a computer. The copy opens with the same password on any device with this app."
                + " Lock the vault before, so that nothing changes while it is copied."
                + " The next time, replace that copy or keep both. Never merge the two folders, because that mixes old pieces with new ones.", k.look.dim), 14, 4));
        Kit.fill(top, k.scroll(k.pad(l, 6, 8)));
        top.setBackgroundColor(k.look.ground);
    }

    static String where(Spot folder) {
        return folder.source.name() + (folder.path.equals("/") ? "" : folder.path.replace("/", "  ›  "));
    }

    private void show() {
        Deck.show(new Spot(vault, "/"));
    }

    /** Runs something that needs the vault open. */
    private void unlocked(Runnable then) {
        if (vault.isUnlocked()) then.run();
        else Deck.solve(vault, Vault.locked(), ok -> {
            if (ok) then.run();
            else again();
        });
    }

    private void finger(Kit k, LinearLayout l) {
        boolean on = vaults.hasFinger(vault.id());
        if (on || Finger.ready()) {
            l.addView(k.toggle("Unlock with the fingerprint", "The password works as before. Everybody whose finger this device knows can open the vault.", on, use -> {
                if (use) useFinger();
                else Work.run(() -> vaults.withoutFinger(vault.id()));
            }));
        } else if (Finger.empty()) {
            l.addView(k.row(Icons.FINGERPRINT, "Unlock with the fingerprint", "Set up a fingerprint in Android's settings first.").enabled(false));
        }
    }

    private void useFinger() {
        new PasswordForm("Unlock with the fingerprint", Icons.FINGERPRINT, "Go on").text("First the password of this vault. Otherwise anybody who holds the device while the vault is open could add a finger.")
                .now("Password").show((now, next, stop) -> vaults.isPassword(vault, now) ? null : vaults.wrong(vault), () -> vaults.useFinger(vault, this::again), this::again);
    }

    private void changePassword() {
        new PasswordForm("Change the password", Icons.KEY, "Change it")
                .text("The old password doesn't open the vault any more then. A copy of the vault that you made before keeps the old one.")
                .now("Present password").next(NewVault.LEAST)
                .show((now, next, stop) -> vaults.changePassword(vault, now, next) ? null : vaults.wrong(vault),
                        () -> Say.it("“" + vault.name() + "” has its new password."), null);
    }

    void check() {
        unlocked(() -> Registry.get().jobs().start("Checking a vault", (p, stop) -> {
            Checkup.Result r = vaults.check(vault, (path, bytes, all) -> {
                p.total(all, -1);
                p.done(bytes, -1);
            }, stop);
            Work.main(() -> {
                if (!vault.isUnlocked()) Say.it("“" + vault.name() + "”: " + (r.whole() ? "everything is fine." : "not everything is as it was stored. Unlock it and check it again to see more."));
                else if (!isOpen()) Say.it("“" + vault.name() + "”: " + (r.whole() ? "everything is fine." : "not everything is as it was stored."), "Show", () -> open(vaults, vault));
            });
        }));
    }

    private void result(Kit k, LinearLayout l, Checkup.Result r) {
        l.addView(k.head("The last check"));
        note(k, l, Texts.count(r.files, "file", "files") + " in " + Texts.count(r.folders, "folder", "folders") + ", " + Texts.size(r.bytes)
                + (r.whole() ? ". Everything is as it was stored." : "."), r.whole() ? k.look.good : k.look.text);
        if (r.stuck != null) note(k, l, "Not everything could be put right: " + r.stuck, k.look.bad);
        for (String s : r.repaired.subList(0, Math.min(MOST, r.repaired.size()))) note(k, l, s, k.look.text);
        if (r.badSpots > 0) {
            note(k, l, "The storage can't read parts of " + Texts.count(r.badSpots, "item", "items") + " right now. If that stays so, the card is wearing out: bring everything to another one.", k.look.bad);
        }
        if (r.foreign > 0) {
            note(k, l, Texts.count(r.foreign, "item belongs", "items belong") + " to another vault that was copied into the same folder, or to a newer version of this app. " + (r.foreign == 1 ? "It stays as it is." : "They stay as they are."), k.look.text);
        }
        list(k, l, "Damaged files", "Something has changed them from outside, or the storage has lost a part. If you have a backup, replace them from there. If not, what is left of them can still be copied.",
                Icons.FILE, r.damaged, p -> () -> damaged(p));
        list(k, l, "Folders that lost what was in them", "Their files are gone from the storage. Maybe they weren't copied along.",
                Icons.FOLDER, r.gone, p -> () -> Deck.show(new Spot(vault, p)));
        if (r.unreadable.isEmpty()) return;
        l.addView(k.head("Without a name"));
        note(k, l, Texts.count(r.unreadable.size(), "item is", "items are") + " so damaged that nobody can read what it was, not even the name. If you have a backup of the whole vault, it is in there.", k.look.text);
        if (vault.onlyReading() == null) l.addView(k.pad(k.flow(k.dangerButton(Icons.TRASH, "Delete", () -> deleteUnreadable(r))), 14, 4));
    }

    private static void note(Kit k, LinearLayout l, String s, int ink) {
        l.addView(k.pad(k.text(Type.BODY, s, ink), 14, 4));
    }

    private static void list(Kit k, LinearLayout l, String title, String why, Icon icon, List<String> paths, Function<String, Runnable> open) {
        if (paths.isEmpty()) return;
        l.addView(k.head(title));
        note(k, l, why, k.look.text);
        for (String p : paths.subList(0, Math.min(MOST, paths.size()))) l.addView(k.link(icon, p.substring(1), null, open.apply(p)));
        if (paths.size() > MOST) note(k, l, "And " + Texts.count(paths.size() - MOST, "more", "more") + ". The next check shows them once these are replaced or deleted.", k.look.text);
    }

    private void damaged(String path) {
        new Menu(FilePath.name(path)).icon(Icons.FILE, 0).add(Icons.COPY, "Copy what can be read", () -> rescue(path))
                .add(Icons.FOLDER, "Show it in its folder", () -> Deck.showItem(new Spot(vault, path))).show();
    }

    private void rescue(String path) {
        Deck.chooseFolder("Where should the copy go?", new Spot(vault, FilePath.parent(path)),
                to -> Registry.get().jobs().start("Copying a damaged file", (p, stop) -> Say.it(rescue(path, to, p, stop))));
    }

    /** Under a new name, so that nobody takes it for the whole file. Returns what became of it. */
    private String rescue(String path, Spot to, Jobs.Progress p, Stop stop) throws IOException {
        FileSource at = Sources.hold(to.source);
        try (Closeable ignored = at.busy()) {
            FileItem i = vault.stat(path, stop);
            if (i == null) throw new SourceException(SourceException.Kind.NOT_FOUND, "“" + FilePath.name(path) + "” isn't in the vault any more.");
            p.total(i.size, 1);
            String stem = FilePath.stem(i.name), first = stem + " (damaged)" + i.name.substring(stem.length()), name = first;
            for (int n = 2; at.stat(FilePath.join(to.path, name), stop) != null; n++) name = FilePath.numbered(first, n);
            long lost;
            try (FileSink copy = at.write(FilePath.join(to.path, name), i.size, false, stop)) {
                copy.setTime(i.modified);
                lost = vault.rescue(path, copy, n -> p.done(n, 0), stop);
                if (lost > 0 && lost == i.size) return "Nothing of “" + i.name + "” can be read any more.";
                copy.commit();
            }
            Events.changed(at.id(), to.path);
            return "“" + name + "” is there. " + (lost == 0 ? "All of it could be read." : Texts.size(lost) + " of " + Texts.size(i.size) + " couldn't be read, and there it has only zeros.");
        } finally {
            Sources.release(at);
        }
    }

    private void deleteUnreadable(Checkup.Result r) {
        new Ask("Delete what can't be read?").icon(Icons.TRASH).text("This can't be taken back. Everything that can still be read stays.")
                .danger("Delete", () -> Work.run(stop -> {
                    vaults.deleteUnreadable(vault, r);
                    return null;
                }, x -> { }, Say::failed)).cancel("Keep it").show();
    }

    private void forget() {
        if (vault.isUsed()) {
            Say.it("Something still works with the files of this vault, such as a copy. Wait until that is done.");
            return;
        }
        new Ask("Take “" + vault.name() + "” off the list?").icon(Icons.MINUS)
                .text("Nothing is deleted. The vault stays in its folder, and it is in the list again when you open its file vault.key."
                        + (vaults.hasFinger(vault.id()) ? " Its fingerprint has to be set up again then." : ""))
                .main("Take it off", () -> Work.run(stop -> {
                    vaults.forget(vault.id());
                    return null;
                }, x -> { }, Say::failed)).cancel("Keep it").show();
    }
}
