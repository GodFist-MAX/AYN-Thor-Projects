package dev.thorfiles.vault;

import android.os.Environment;

import dev.thorfiles.app.Deck;
import dev.thorfiles.app.Part;
import dev.thorfiles.app.Registry;
import dev.thorfiles.app.Secrets;
import dev.thorfiles.app.Volumes;
import dev.thorfiles.fs.Events;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.ui.Work;

import java.io.File;
import java.io.IOException;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** Encrypted folders, and the lock in front of the whole app. */
public final class VaultPart implements Part {
    private static final int FIVE_MINUTES = 300;

    @Override
    public void register(Registry r) {
        AppLock lock = new AppLock();
        Vaults vaults = new Vaults();
        Away away = new Away(Vaults.PREFS, FIVE_MINUTES, Vaults::lockAll);
        Original original = new Original(VaultPart::isOnCard, new HalfDone());
        r.sources(VaultSource.PREFIX, vaults::make);
        r.solver(VaultSource.PREFIX, new Unlock(vaults, lock));
        r.places(new VaultPlaces(vaults));
        r.folderFile(new VaultFolder(vaults));
        r.action(new MoveIn(vaults).action());
        r.remover(original);
        r.gate(lock);
        r.life(lock);
        r.life(away);
        r.life(vaults);
        r.settings(new VaultSettings(vaults, away));
        r.settings(new LockSettings(lock));
        Events.listen(new MediaList());
        if (VaultSettings.screenshots()) Deck.allowScreenshots(true);
        Work.run(() -> {
            vaults.look();
            original.finish(Stop.NEVER);
        });
        Volumes.onChange(() -> Work.run(() -> original.finish(Stop.NEVER)));
    }

    /** Where originals are being written over, in the store that only this app can read. */
    private static final class HalfDone implements Original.Memory {
        private static final String NAME = "vault/half-done", BETWEEN = "\0";

        @Override
        public List<String> read() throws IOException {
            String s = Secrets.text(NAME);
            return s == null ? Collections.emptyList() : Arrays.asList(s.split(BETWEEN));
        }

        @Override
        public void write(List<String> folders) throws IOException {
            if (folders.isEmpty()) Secrets.remove(NAME);
            else Secrets.put(NAME, String.join(BETWEEN, folders));
        }
    }

    private static boolean isOnCard(File f) {
        try {
            return Environment.isExternalStorageRemovable(f);
        } catch (IllegalArgumentException e) {
            return false;
        }
    }
}
