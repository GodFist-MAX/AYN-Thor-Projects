package dev.thorfiles.vault;

import android.view.View;
import android.widget.LinearLayout;

import dev.thorfiles.fs.Stop;
import dev.thorfiles.fs.StopSwitch;
import dev.thorfiles.ui.Ask;
import dev.thorfiles.ui.Bar;
import dev.thorfiles.ui.Icon;
import dev.thorfiles.ui.Kit;
import dev.thorfiles.ui.Password;
import dev.thorfiles.ui.Say;
import dev.thorfiles.ui.Work;

import java.util.Arrays;

/** A question for a password, a new one, or both. What was typed is checked in the background, which takes a moment. */
final class PasswordForm {
    interface Check {
        /**
         * Does what the password is for, in the background. Returns null, or what is wrong in one sentence. Each of the
         * two is null if it wasn't asked for, and both are overwritten after this.
         */
        String wrong(char[] now, char[] next, Stop stop) throws Exception;
    }

    private final Ask ask;
    private final String button;
    private String label;
    private NewPassword next;
    private Password now;
    private Bar bar;
    private StopSwitch work;
    private Check check;
    private Runnable done;
    private boolean right;
    private volatile boolean keep;

    PasswordForm(String title, Icon icon, String button) {
        ask = new Ask(title).icon(icon);
        this.button = button;
    }

    PasswordForm text(String s) {
        ask.text(s);
        return this;
    }

    /** A field for the password that counts until now. */
    PasswordForm now(String label) {
        this.label = label;
        return this;
    }

    PasswordForm next(int least) {
        next = new NewPassword(least);
        return this;
    }

    /**
     * Done runs when the check has nothing to say. Cancelled runs when the user gives up, or when the question goes away
     * because its place was locked. One of the two always does, on the main thread.
     */
    void show(Check check, Runnable done, Runnable cancelled) {
        this.check = check;
        this.done = done;
        ask.view(this::make).mainIf(button, () -> {
            start();
            return false;
        }).cancel("Cancel").onClose(() -> {
            if (right) return;
            if (work != null) work.stop();
            if (cancelled != null) cancelled.run();
        }).show();
    }

    /** For a check that has something to say although the password is right. It stays in the field then. From any thread. */
    void keep() {
        keep = true;
    }

    private View make(Kit k) {
        LinearLayout l = k.column();
        if (label != null) {
            now = k.password(label);
            now.onDone(next == null ? this::start : next::type);
            l.addView(now);
            l.addView(k.gap(10));
        }
        if (next != null) {
            l.addView(next.make(k, this::start));
            l.addView(k.gap(10));
        }
        bar = k.bar(-1);
        bar.setVisibility(work == null ? View.INVISIBLE : View.VISIBLE);
        l.addView(bar);
        return l;
    }

    private void start() {
        if (work != null) return;
        if (now != null) now.error(null);
        if (now != null && now.isEmpty()) {
            NewPassword.wrong(now, "Type the password.");
            return;
        }
        char[] b = next == null ? null : next.take();
        if (next != null && b == null) return;
        char[] a = now == null ? null : now.chars();
        keep = false;
        bar.setVisibility(View.VISIBLE);
        work = Work.run(stop -> {
            try {
                return check.wrong(a, b, stop);
            } finally {
                if (a != null) Arrays.fill(a, '\0');
                if (b != null) Arrays.fill(b, '\0');
            }
        }, this::end, e -> end(Say.why(e)));
    }

    private void end(String wrong) {
        work = null;
        bar.setVisibility(View.INVISIBLE);
        if (wrong == null) {
            if (now != null) now.wipe();
            if (next != null) next.wipe();
            right = true;
            ask.close();
            done.run();
        } else if (now == null) {
            next.error(wrong);
        } else {
            NewPassword.wrong(now, wrong);
            if (!keep) NewPassword.again(now);
        }
    }
}
