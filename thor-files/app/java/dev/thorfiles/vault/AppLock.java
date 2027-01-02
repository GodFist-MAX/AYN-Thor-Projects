package dev.thorfiles.vault;

import android.os.SystemClock;
import android.provider.Settings;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import dev.thorfiles.app.Deck;
import dev.thorfiles.app.Gate;
import dev.thorfiles.app.Life;
import dev.thorfiles.app.Prefs;
import dev.thorfiles.fs.NewFile;
import dev.thorfiles.fs.StopSwitch;
import dev.thorfiles.ui.Bar;
import dev.thorfiles.ui.Flow;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.ui.Kit;
import dev.thorfiles.ui.Password;
import dev.thorfiles.ui.Say;
import dev.thorfiles.ui.Stage;
import dev.thorfiles.ui.Stages;
import dev.thorfiles.ui.Texts;
import dev.thorfiles.ui.Type;
import dev.thorfiles.ui.Work;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * The lock in front of the whole app. It keeps out whoever has the device in the hands, and it encrypts nothing. Its
 * password is kept like that of a vault: as a key file with a key in it that opens nothing else.
 */
final class AppLock implements Gate, Life {
    private static final Prefs PREFS = Prefs.of("lock");
    private static final String TRIES = "tries", WRONG = "This is not the password.";
    /** What the key for the fingerprint is called. */
    static final String FINGER = "app";

    private final File file = new File(Deck.context().getNoBackupFilesDir(), "lock.key");
    private final File finger = new File(Deck.context().getNoBackupFilesDir(), "lock.finger");
    /** It counts the time, and {@link #front} and the others pass on what it has to know. */
    final Away away = new Away(PREFS, 0, this::close);
    private final List<Runnable> waiting = new ArrayList<>();
    private final Runnable clock = this::count, begin = this::begin;
    private boolean on = file.exists(), open;
    private Password field;
    private TextView wait;
    private Bar bar;
    private StopSwitch work;
    private boolean asking;
    /** The app has just come to the front, and nobody has answered anything yet. */
    private boolean fresh;

    @Override
    public boolean isOn() {
        return on;
    }

    /** It is asked before the app knows that it is back, so the time that it was away counts here as well. */
    @Override
    public boolean closed() {
        if (open && away.tooLong()) open = false;
        return on && !open;
    }

    void close() {
        if (!on) return;
        open = fresh = false;
        Deck.gate();
    }

    private void open() {
        open = true;
        fresh = false;
        Deck.gate();
        List<Runnable> all = new ArrayList<>(waiting);
        waiting.clear();
        for (Runnable r : all) r.run();
    }

    /** At once, or as soon as the lock is open. */
    void whenOpen(Runnable r) {
        if (closed()) waiting.add(r);
        else r.run();
    }

    @Override
    public void front() {
        away.front();
        fresh = true;
        soon();
    }

    /** Android refuses its question and its keyboard while the app is still on its way to the front. */
    private void soon() {
        Work.never(begin);
        Work.later(400, begin);
    }

    /** There is nothing else to do than to open it, so that begins by itself. */
    private void begin() {
        if (hasFinger()) ask();
        else type();
    }

    private void type() {
        if (field != null && !count()) NewPassword.type(field);
    }

    @Override
    public void back() {
        away.back();
    }

    @Override
    public void dark() {
        away.dark();
    }

    // What shows while it is closed

    @Override
    public void attach(ViewGroup main, ViewGroup second) {
        // With two displays, the lower one is where the hands are. Each one has a context of its own.
        Kit k = Kit.of(main);
        View sign = k.empty(Icons.LOCK, Deck.name(), "Locked", null);
        main.setBackgroundColor(k.look.ground);
        if (second == null) {
            Kit.fill(main, k.scroll(k.column(sign, form(k))));
        } else {
            Kit b = Kit.of(second).pane(true);
            Kit.fill(main, sign);
            Kit.fill(second, b.scroll(form(b)));
            second.setBackgroundColor(b.look.ground);
            sign.setOnTouchListener((v, e) -> {
                here();
                return false;
            });
        }
        field.post(this::here);
        count();
        // The second display comes a moment after the first one, and then the field is another one.
        if (fresh) soon();
    }

    /** Buttons and keys go to the display that was used last, but only the one with the field has something for them. */
    private void here() {
        Stage s = field == null ? null : Stage.of(field);
        if (s == null) return;
        Stages.use(s);
        s.focus(field);
    }

    private View form(Kit k) {
        field = k.password("Password");
        field.onDone(this::check);
        wait = k.text(Type.NOTE, "", k.look.warn);
        k.pad(wait, 4, 5);
        bar = k.bar(-1);
        bar.setVisibility(work == null ? View.INVISIBLE : View.VISIBLE);
        Flow buttons = k.flow(k.mainButton(Icons.UNLOCK, "Open", this::check));
        if (hasFinger()) buttons.addView(k.button(Icons.FINGERPRINT, "Fingerprint", this::ask));
        LinearLayout l = k.column(k.column(field, wait, k.gap(10), bar, k.gap(10), buttons));
        k.pad(l, 20, 20);
        return l;
    }

    @Override
    public void detach() {
        Work.never(clock);
        field = null;
    }

    private void ask() {
        if (asking || field == null) return;
        asking = true;
        byte[] sealed;
        try {
            sealed = Files.readAllBytes(finger.toPath());
        } catch (IOException e) {
            asking = false;
            return;
        }
        Finger.open(FINGER, sealed, "Open the app", key -> {
            asking = false;
            Crypto.wipe(key);
            PREFS.remove(TRIES);
            open();
        }, (how, why) -> {
            asking = fresh = false;
            if (how == Finger.End.CHANGED) {
                withoutFinger();
                why = "The fingerprints on this device have changed, so it takes the password.";
            }
            if (why != null && field != null) NewPassword.wrong(field, why);
            else if (how == Finger.End.PASSWORD) type();
        });
    }

    private static long starts() {
        return Settings.Global.getInt(Deck.context().getContentResolver(), Settings.Global.BOOT_COUNT, 0);
    }

    /** How long it still takes until the next try, in one sentence. Null if there is nothing to wait for. */
    private static String pause() {
        long left = new Patience(PREFS.text(TRIES, "")).left(starts(), SystemClock.elapsedRealtime());
        return left <= 0 ? null : "Too many wrong passwords. The next try is possible in " + Texts.length(left + 999) + ".";
    }

    /** For right before each try, so that it doesn't help to end the app while it checks. */
    private static void tried() {
        Patience p = new Patience(PREFS.text(TRIES, ""));
        p.tried(starts(), SystemClock.elapsedRealtime());
        PREFS.put(TRIES, p.save());
    }

    /** Shows how long it still takes until the next try. True if there is anything to wait for. */
    private boolean count() {
        Work.never(clock);
        if (field == null) return false;
        String pause = pause();
        wait.setVisibility(pause == null ? View.GONE : View.VISIBLE);
        if (pause == null) return false;
        wait.setText(pause);
        Work.later(500, clock);
        return true;
    }

    private void check() {
        if (work != null || field == null || count()) return;
        if (field.isEmpty()) {
            NewPassword.wrong(field, "Type the password.");
            return;
        }
        tried();
        char[] typed = field.chars();
        bar.setVisibility(View.VISIBLE);
        work = Work.run(stop -> isPassword(typed), this::checked, e -> {
            checked(false);
            Say.failed(e);
        });
    }

    private void checked(boolean right) {
        work = null;
        if (right) {
            PREFS.remove(TRIES);
            if (field != null) field.wipe();
            open();
        } else if (field != null) {
            bar.setVisibility(View.INVISIBLE);
            NewPassword.wrong(field, WRONG);
            if (!count()) NewPassword.again(field);
        }
    }

    // What the settings do with it. In the background.

    /**
     * Null if this is the password, and otherwise what is wrong. It counts together with what is typed into the lock
     * itself, or this would be the place to try passwords without an end.
     */
    String wrong(char[] typed) throws IOException {
        String pause = pause();
        if (pause != null) return pause;
        tried();
        if (!isPassword(typed)) return WRONG;
        PREFS.remove(TRIES);
        return null;
    }

    /** Overwrites what was typed. */
    private boolean isPassword(char[] typed) throws IOException {
        try {
            byte[] key = Vaults.atOnce(() -> KeyFile.read(Files.readAllBytes(file.toPath())).open(typed));
            Crypto.wipe(key);
            return key != null;
        } finally {
            Arrays.fill(typed, '\0');
        }
    }

    /** From now on this is the password, and the lock is on. It closes when the app is left the next time. */
    void password(char[] next) throws IOException {
        // Nobody can take this file away and try passwords on it elsewhere, so the check can be a quick one.
        NewFile.write(file, Vaults.atOnce(() -> KeyFile.make(Crypto.random(Id.SIZE), 0, Crypto.random(Crypto.KEY), next, SlowKey.LEAST)).bytes());
        Work.main(() -> {
            open = true;
            on = true;
            PREFS.remove(TRIES);
            Deck.gate();
        });
    }

    void turnOff() {
        on = false;
        file.delete();
        withoutFinger();
        Deck.gate();
    }

    boolean hasFinger() {
        return finger.exists() && Finger.ready();
    }

    /** Takes the sealed key of the fingerprint. What is in it doesn't matter, only that it can be opened. */
    void finger(byte[] sealed) throws IOException {
        NewFile.write(finger, sealed);
    }

    void withoutFinger() {
        finger.delete();
        Work.run(() -> Finger.forget(FINGER));
    }
}
