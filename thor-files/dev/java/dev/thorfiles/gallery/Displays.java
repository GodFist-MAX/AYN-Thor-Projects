package dev.thorfiles.gallery;

import android.content.Context;
import android.util.Log;
import android.view.Display;
import android.view.View;
import android.view.ViewGroup;

import dev.thorfiles.ui.Say;
import dev.thorfiles.ui.Stage;
import dev.thorfiles.ui.Stages;
import dev.thorfiles.ui.Work;

import java.util.HashSet;
import java.util.Set;

/**
 * Complains when a view stands on another display than the one that it was made for. It would have the sizes of that one,
 * and if it is a text field, the next tap on it ends the app.
 */
final class Displays {
    private static final Set<String> TOLD = new HashSet<>();

    static void watch() {
        for (Stage s : Stages.all()) if (s.isAttachedToWindow()) look(s, s.getDisplay(), s.top ? "top" : "bottom");
        Work.later(500, Displays::watch);
    }

    /** Only the outermost of them: what it holds has most likely the same kit. */
    private static void look(View v, Display at, String name) {
        if (of(v.getContext()) != at.getDisplayId()) {
            StringBuilder where = new StringBuilder(v.getClass().getSimpleName());
            for (Object p = v.getParent(); p instanceof View; p = ((View) p).getParent()) where.append(" in ").append(p.getClass().getSimpleName());
            if (!TOLD.add(name + where)) return;
            Log.e("FileDeck", "Made for another display, but on the " + name + " one: " + where);
            Say.it("Wrong kit on the " + name + " display: " + where);
            return;
        }
        if (v instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) look(((ViewGroup) v).getChildAt(i), at, name);
    }

    private static int of(Context c) {
        try {
            return c.getDisplay().getDisplayId();
        } catch (UnsupportedOperationException e) {
            return Display.INVALID_DISPLAY; // The app's own context belongs to none.
        }
    }
}
