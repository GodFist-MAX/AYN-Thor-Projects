package dev.thorfiles.vault;

import dev.thorfiles.app.Deck;
import dev.thorfiles.app.Part;
import dev.thorfiles.app.Registry;

/** Encrypted folders, and the lock in front of the whole app. */
public final class VaultPart implements Part {
    private static final int FIVE_MINUTES = 300;

    @Override
    public void register(Registry r) {
        AppLock lock = new AppLock();
        Vaults vaults = new Vaults();
        Away away = new Away(Vaults.PREFS, FIVE_MINUTES, Vaults::lockAll);
        r.sources(VaultSource.PREFIX, vaults::make);
        r.solver(VaultSource.PREFIX, new Unlock(vaults, lock));
        r.places(new VaultPlaces(vaults));
        r.folderFile(new VaultFolder(vaults));
        r.action(new MoveIn(vaults).action());
        r.remover(new Original());
        r.gate(lock);
        r.life(lock);
        r.life(away);
        r.settings(new VaultSettings(vaults, away));
        r.settings(new LockSettings(lock));
        if (VaultSettings.screenshots()) Deck.allowScreenshots(true);
    }
}
