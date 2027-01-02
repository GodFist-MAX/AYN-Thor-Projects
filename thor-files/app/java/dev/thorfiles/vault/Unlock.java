package dev.thorfiles.vault;

import dev.thorfiles.app.Solver;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.ui.Ask;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.ui.Say;
import dev.thorfiles.ui.Work;
import dev.thorfiles.vault.VaultList.Known;

import java.util.function.Consumer;

/** Opens a vault with the fingerprint or the password when something in it is needed. */
final class Unlock implements Solver {
    private final Vaults vaults;
    private final AppLock lock;

    Unlock(Vaults vaults, AppLock lock) {
        this.vaults = vaults;
        this.lock = lock;
    }

    @Override
    public void solve(FileSource source, SourceException why, Consumer<Boolean> done) {
        VaultSource v = (VaultSource) source;
        if (v.isUnlocked()) done.accept(true);
        else if (vaults.wasJustLocked(v.id())) done.accept(false);
        // Nobody should type a password for a vault that isn't there.
        else Work.run(stop -> vaults.now(v), k -> {
            // Android's own question would lie over the lock of the app.
            if (k.sealed != null) lock.whenOpen(() -> byFinger(v, k, done));
            else byPassword(v, null, done);
        }, e -> new Ask("“" + v.name() + "” doesn't open").icon(Icons.SAFE).text(Say.why(e)).cancel("Close").onClose(() -> done.accept(false)).show());
    }

    private void byFinger(VaultSource v, Known k, Consumer<Boolean> done) {
        Finger.open(k.id, k.sealed, "Unlock “" + v.name() + "”", master -> Work.run(stop -> {
            try {
                return vaults.unlock(v, master);
            } finally {
                Crypto.wipe(master);
            }
        }, ok -> {
            if (ok) done.accept(true);
            else byPassword(v, "The key file of this vault isn't the one that the app knows. Maybe the password was changed somewhere else. This time it takes the password.", done);
        }, e -> {
            Say.failed(e);
            done.accept(false);
        }), (how, why) -> {
            switch (how) {
                case CANCELLED:
                    done.accept(false);
                    break;
                case PASSWORD:
                    byPassword(v, null, done);
                    break;
                case CHANGED:
                    Work.run(() -> vaults.withoutFinger(k.id));
                    byPassword(v, "The fingerprints on this device have changed, so it takes the password. After that you can turn the fingerprint on again.", done);
                    break;
                case FAILED:
                    byPassword(v, why, done);
                    break;
                default:
                    throw new AssertionError(how);
            }
        });
    }

    private void byPassword(VaultSource v, String note, Consumer<Boolean> done) {
        PasswordForm f = new PasswordForm("Unlock “" + v.name() + "”", Icons.LOCK, "Unlock");
        if (note != null) f.text(note);
        boolean[] anyway = new boolean[1];
        f.now("Password").show((now, next, stop) -> {
            try {
                if (!vaults.unlock(v, now, anyway[0])) return "This is not the password of this vault.";
            } catch (Vault.Unsure e) {
                anyway[0] = true;
                f.keep();
                return e.getMessage() + " To open it all the same, press “Unlock” once more.";
            }
            if (stop.stopped()) v.lock();
            return null;
        }, () -> done.accept(true), () -> {
            // The password can have been right in the same moment.
            if (v.isUnlocked()) Work.run(v::lock);
            done.accept(false);
        });
    }
}
