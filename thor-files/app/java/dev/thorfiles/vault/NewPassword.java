package dev.thorfiles.vault;

import android.graphics.Rect;
import android.widget.LinearLayout;

import dev.thorfiles.ui.Field;
import dev.thorfiles.ui.Kit;
import dev.thorfiles.ui.Password;
import dev.thorfiles.ui.Stage;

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
        one.onDone(() -> type(two));
        two.onDone(done);
        return k.column(one, k.gap(10), two);
    }

    void type() {
        type(one);
    }

    /** Goes on with typing in this field. The ring goes along, because it says where the next letter goes. */
    static void type(Field next) {
        Stage s = Stage.of(next);
        if (s != null) s.focus(next);
        next.type();
    }

    /** The same after a wrong password. Nobody finds a mistake between dots, so what gets typed takes the place of all of it. */
    static void again(Password wrong) {
        wrong.selectAll();
        type(wrong);
    }

    /** What was typed. Null if it can't be used, and then the fields say why. */
    char[] take() {
        one.error(null);
        two.error(null);
        char[] a = one.chars(), b = two.chars();
        boolean same = Arrays.equals(a, b);
        Arrays.fill(b, '\0');
        if (a.length >= least && same) return a;
        if (a.length < least) wrong(one, "Take at least " + least + " characters.");
        else wrong(two, "This is not the same password as above.");
        Arrays.fill(a, '\0');
        return null;
    }

    void error(String s) {
        wrong(one, s);
    }

    /** Says below a field what is wrong, and brings both into view. Above a keyboard there isn't much room. */
    static void wrong(Field field, String why) {
        field.error(why);
        field.post(() -> field.requestRectangleOnScreen(new Rect(0, 0, field.getWidth(), field.getHeight())));
    }

    void wipe() {
        one.wipe();
        two.wipe();
    }
}
