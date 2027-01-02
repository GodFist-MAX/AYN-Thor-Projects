package dev.thorfiles.rules;

import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import dev.thorfiles.ui.Kit;
import dev.thorfiles.ui.Press;
import dev.thorfiles.ui.Stage;
import dev.thorfiles.ui.Stages;
import dev.thorfiles.ui.Type;

/** The two halves of a screen: on both displays, beside each other on one, or one at a time where there is no room for that. */
final class Halves {
    private static final int WIDE = 720;

    private Halves() {
    }

    /** Whether there is only room for one of them. */
    static boolean narrow(ViewGroup top, ViewGroup bottom) {
        return bottom == null && top.getResources().getConfiguration().screenWidthDp < WIDE;
    }

    static void fill(ViewGroup top, ViewGroup bottom, View first, View second, boolean showSecond) {
        Kit k = Kit.of(top);
        top.setBackgroundColor(k.look.ground);
        if (bottom != null) {
            bottom.setBackgroundColor(k.look.ground);
            Kit.fill(top, first);
            Kit.fill(bottom, second);
        } else if (narrow(top, null)) {
            Kit.fill(top, showSecond ? second : first);
        } else {
            View line = new View(k.context);
            line.setBackgroundColor(k.look.line);
            LinearLayout l = new LinearLayout(k.context);
            l.addView(first, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1));
            l.addView(line, new LinearLayout.LayoutParams(Math.max(1, k.dp(1)), ViewGroup.LayoutParams.MATCH_PARENT));
            l.addView(second, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1));
            Kit.fill(top, l);
        }
    }

    /** One half: its title, the buttons beside that, and what stands below. */
    static View of(Kit k, String title, View content, View... buttons) {
        TextView t = k.text(Type.TITLE, title);
        LinearLayout bar = k.line(k.grow(t));
        for (View b : buttons) {
            bar.addView(k.gap(8));
            bar.addView(b, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        }
        bar.setBackgroundColor(k.look.bar);
        bar.setMinimumHeight(k.dp(54));
        bar.setPadding(k.dp(18), k.dp(5), k.dp(10), k.dp(5));
        return k.column(bar, k.growDown(content));
    }

    /** L1 or R1, which lead to the other half where only one of them fits. */
    static boolean turns(Press p) {
        return p.is(Press.Key.L1) || p.is(Press.Key.R1);
    }

    /** Gives the focus to a view on either display, and with it the buttons. */
    static void focus(View v) {
        for (View at = v; at != null; at = at.getParent() instanceof View ? (View) at.getParent() : null) {
            if (!(at instanceof Stage)) continue;
            Stages.use((Stage) at);
            ((Stage) at).focus(v);
        }
    }
}
