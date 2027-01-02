package dev.thorfiles.vault;

import dev.thorfiles.app.Action;
import dev.thorfiles.app.Deck;
import dev.thorfiles.app.Pick;
import dev.thorfiles.app.Registry;
import dev.thorfiles.fs.Can;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.ui.Ask;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.ui.Menu;
import dev.thorfiles.ui.Say;
import dev.thorfiles.vault.VaultList.Known;

import java.io.File;
import java.util.List;

/** Moves files from anywhere into a vault. */
final class MoveIn {
    private final Vaults vaults;

    MoveIn(Vaults vaults) {
        this.vaults = vaults;
    }

    Action action() {
        return Action.onItems("vault.movein", "Move into a vault", Icons.SAFE).group(Action.Group.TRANSFER).brief("To vault")
                .when(p -> p.can(Can.WRITE) && !p.can(Can.PRIVATE)).run(this::start);
    }

    private void start(Pick p) {
        List<Known> all = vaults.all();
        all.removeIf(k -> Vaults.trouble(k) != null);
        if (all.isEmpty()) {
            new Ask("There is no vault yet").icon(Icons.SAFE)
                    .text("A vault is a folder whose files are encrypted. Only its password opens it. Once you have made one, these files move into it.")
                    .main("Make a vault", () -> make(p)).cancel("Cancel").show();
        } else if (all.size() == 1) {
            into(p, all.get(0));
        } else {
            Menu m = new Menu("Into which vault?").icon(Icons.SAFE, 0);
            for (Known k : all) m.add(Icons.SAFE, k.folder.getName() + (vaults.isShared(k) ? " (" + Vault.ownKey(k.key.vault) + ")" : ""), () -> into(p, k));
            m.line().add(Icons.PLUS, "A new one", () -> make(p)).show();
        }
    }

    private void make(Pick p) {
        Deck.open(new NewVault(vaults, v -> move(p, v)));
    }

    private void into(Pick p, Known k) {
        for (FileItem i : p.items) {
            File f = p.source.file(i.path);
            if (f != null && (VaultList.isIn(f, k.folder) || VaultList.isIn(k.folder, f))) {
                Say.it("The vault “" + k.folder.getName() + "” can't go into itself.");
                return;
            }
        }
        vaults.with(k.id, v -> {
            if (v.isUnlocked()) move(p, v);
            else Deck.solve(v, Vault.locked(), ok -> {
                if (ok) move(p, v);
            });
        });
    }

    /** Into the folder that the other pane shows, if that is one of this vault. */
    private static void move(Pick p, VaultSource v) {
        if (v.onlyReading() != null) {
            Say.it(v.onlyReading());
            return;
        }
        String folder = p.other != null && p.other.source == v ? p.other.path : "/";
        if (p.pane != null) p.pane.unmark();
        Registry.get().jobs().move(p.source, p.paths(), v, folder);
    }
}
