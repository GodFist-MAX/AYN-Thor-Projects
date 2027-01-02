package dev.thorfiles.vault;

import dev.thorfiles.app.Form;
import dev.thorfiles.app.SettingsPage;
import dev.thorfiles.ui.Icon;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.ui.Say;
import dev.thorfiles.ui.Work;

import java.util.Arrays;

final class LockSettings implements SettingsPage {
    private static final int LEAST = 4;

    private final AppLock lock;

    LockSettings(AppLock lock) {
        this.lock = lock;
    }

    @Override
    public String id() {
        return "lock";
    }

    @Override
    public String name() {
        return "App lock";
    }

    @Override
    public String note() {
        return "A password before anybody can use this app";
    }

    @Override
    public Icon icon() {
        return Icons.LOCK;
    }

    @Override
    public void build(Form f) {
        f.text("Asks for a password before anybody can use this app. It encrypts nothing: with another app or a computer, your files can be read as before. What nobody may read belongs into a vault.");
        f.view(f.k.toggle("Lock this app", null, lock.isOn(), on -> {
            if (on) turnOn(f);
            else turnOff(f);
        }));
        if (!lock.isOn()) return;
        f.link(Icons.KEY, "Change the password", (String) null, () -> change(f));
        finger(f);
        f.link(Icons.LOCK, "Lock it now", (String) null, lock::close);
        f.head("When it locks");
        lock.away.lines(f, true);
        f.text("It also asks each time the app was closed completely.");
        f.head("If you forget the password");
        f.text("Then only Android's settings help: delete this app's data there. Your files and your vaults stay, but the app forgets its own settings and stored passwords.");
    }

    private void turnOn(Form f) {
        new PasswordForm("Lock this app", Icons.LOCK, "Turn it on").text("Only for this app, and not the password of a vault.").next(LEAST).show((now, next, stop) -> {
            lock.password(next);
            return null;
        }, f::again, f::again);
    }

    private void turnOff(Form f) {
        new PasswordForm("Turn the lock off", Icons.UNLOCK, "Turn it off").now("Password").show((now, next, stop) -> lock.wrong(now), () -> {
            lock.turnOff();
            f.again();
        }, f::again);
    }

    private void change(Form f) {
        new PasswordForm("Change the password", Icons.KEY, "Change it").now("Present password").next(LEAST).show((now, next, stop) -> {
            String wrong = lock.wrong(now);
            if (wrong == null) lock.password(next);
            return wrong;
        }, () -> Say.it("The app has its new password."), null);
    }

    private void finger(Form f) {
        if (!lock.hasFinger() && !Finger.ready()) return;
        f.view(f.k.toggle("Open with the fingerprint", "The password works as before", lock.hasFinger(), on -> {
            if (!on) {
                lock.withoutFinger();
                return;
            }
            new PasswordForm("Open with the fingerprint", Icons.FINGERPRINT, "Go on").text("First the password of this app. Otherwise anybody who holds the device while the app is open could add a finger.")
                    .now("Password").show((now, next, stop) -> lock.wrong(now), () -> useFinger(f), f::again);
        }));
    }

    private void useFinger(Form f) {
        byte[] key = Crypto.random(Crypto.KEY);
        Finger.seal(AppLock.FINGER, key, "Use the fingerprint for this app", sealed -> {
            Arrays.fill(key, (byte) 0);
            Work.run(stop -> {
                lock.finger(sealed);
                return null;
            }, x -> f.again(), Say::failed);
        }, (how, why) -> {
            if (why != null) Say.it(why);
            f.again();
        });
    }
}
