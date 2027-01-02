package dev.thorfiles.vault;

import android.widget.LinearLayout;

import dev.thorfiles.ui.Kit;
import dev.thorfiles.ui.Password;

import java.util.Arrays;

/** Two fields for a new password, which have to be the same. */
final class NewPassword {
    private final int least;
    private Password one, two;

    /** Least is how many characters it has to have. */
    NewPassword(int least) {
        this.least = least;
    }

    /** Done runs after the last field and can be null. */
    LinearLayout make(Kit k, Runnable done) {
        one = k.password("New password, at least " + least + " characters");
        two = k.password("The same password again");
        one.onDone(two::type);
        two.onDone(done);
        return k.column(one, k.gap(10), two);
    }

    void type() {
        one.type();
    }

    /** What was typed. Null if it can't be used, and then the fields say why. */
    char[] take() {
        char[] a = one.chars(), b = two.chars();
        boolean same = Arrays.equals(a, b);
        Arrays.fill(b, '\0');
        if (a.length >= least && same) return a;
        if (a.length < least) one.error("Take at least " + least + " characters.");
        else two.error("This is not the same password as above.");
        Arrays.fill(a, '\0');
        return null;
    }

    void error(String s) {
        one.error(s);
    }

    void wipe() {
        one.wipe();
        two.wipe();
    }
}
