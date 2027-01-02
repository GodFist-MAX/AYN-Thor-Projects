package dev.thorfiles.vault;

import dev.thorfiles.app.Deck;
import dev.thorfiles.app.Form;
import dev.thorfiles.app.SettingsPage;
import dev.thorfiles.ui.Icon;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.ui.Type;
import dev.thorfiles.vault.VaultList.Known;

final class VaultSettings implements SettingsPage {
    private static final String SCREENSHOTS = "screenshots";

    private final Vaults vaults;
    private final Away away;
    private Form form;

    VaultSettings(Vaults vaults, Away away) {
        this.vaults = vaults;
        this.away = away;
        vaults.onChange(() -> {
            if (form != null && form.shows()) form.again();
        });
    }

    static boolean screenshots() {
        return Vaults.PREFS.is(SCREENSHOTS, false);
    }

    @Override
    public String id() {
        return "vault";
    }

    @Override
    public String name() {
        return "Vaults";
    }

    @Override
    public String note() {
        return "Encrypted folders, and when they lock";
    }

    @Override
    public Icon icon() {
        return Icons.SAFE;
    }

    @Override
    public void build(Form f) {
        form = f;
        f.text("A vault is a folder whose files are encrypted. Only its password opens it, or your fingerprint if you want that.");
        for (Known k : vaults.all()) {
            f.link(Icons.SAFE, k.folder.getName(), vaults.says(k.id), () -> vaults.with(k.id, v -> VaultPage.open(vaults, v)));
        }
        f.link(Icons.PLUS, "Make a new vault", (String) null, () -> Deck.open(new NewVault(vaults, null)));
        f.link(Icons.FOLDER, "Open one that is there already", "For example on a card, or a copy from another device", () -> VaultPlaces.openOther(vaults));

        f.head("Locking");
        away.lines(f, false);
        f.text("A vault waits until a copy or a move has ended. After a restart of the device, every vault is locked.");

        f.head("Screenshots");
        f.toggle(Vaults.PREFS, SCREENSHOTS, false, "Allow pictures of private things", "Otherwise Android leaves vaults out of screenshots, recordings and the list of recent apps", Deck::allowScreenshots);

        f.head("How safe it is");
        f.view(f.k.pad(f.k.text(Type.BODY, "Files and names are encrypted with AES-256. Every change from outside is noticed, and such a file doesn't open."
                + " The key comes from your password in a way that is slow on purpose, so that trying many passwords takes very long."
                + " A long password is what makes a vault safe.\n\n"
                + "While a vault is unlocked, its key is in the memory of the device. Whoever holds your unlocked device then can read it, and so can a harmful app with root."
                + " Other apps can see and delete the encrypted folder, but not read it. So keep a backup of it."), 14, 6));
    }
}
