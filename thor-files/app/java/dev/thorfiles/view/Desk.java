package dev.thorfiles.view;

import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

import dev.thorfiles.ui.Kit;
import dev.thorfiles.ui.PadView;
import dev.thorfiles.ui.Press;

/**
 * Where a viewer's things go. With two displays, what is read or watched has the top one for itself, and its controls and
 * lists have the bottom one. On a single display the controls stand below it and the lists beside it. They never lie
 * over it, and both can be put away.
 */
final class Desk {
    /** Everything is on one display. */
    final boolean one;
    private final View bar, side, edge;

    /** side: the lists; null for none. */
    Desk(Kit k, ViewGroup top, ViewGroup bottom, View content, View bar, View side) {
        one = bottom == null;
        this.bar = bar;
        this.side = side;
        edge = new View(k.context);
        edge.setBackgroundColor(k.look.line);
        int match = ViewGroup.LayoutParams.MATCH_PARENT, wrap = ViewGroup.LayoutParams.WRAP_CONTENT;
        LinearLayout l = new LinearLayout(k.context);
        l.setOrientation(LinearLayout.VERTICAL);
        if (one) {
            LinearLayout across = new LinearLayout(k.context);
            across.addView(content, new LinearLayout.LayoutParams(0, match, 1));
            if (side != null) {
                across.addView(edge, new LinearLayout.LayoutParams(Math.max(1, k.dp(1)), match));
                side.setBackgroundColor(k.look.ground);
                across.addView(side, new LinearLayout.LayoutParams(wide(k), match));
            }
            l.addView(across, new LinearLayout.LayoutParams(match, 0, 1));
            bar.setBackgroundColor(k.look.bar);
            l.addView(bar, new LinearLayout.LayoutParams(match, wrap));
            Kit.fill(top, new Around(l, content));
        } else {
            Kit.fill(top, content);
            l.addView(bar, side == null ? new LinearLayout.LayoutParams(match, 0, 1) : new LinearLayout.LayoutParams(match, wrap));
            if (side != null) l.addView(side, new LinearLayout.LayoutParams(match, 0, 1));
            bottom.setBackgroundColor(k.look.ground);
            Kit.fill(bottom, new Around(l, content));
        }
    }

    private static int wide(Kit k) {
        int all = k.context.getResources().getDisplayMetrics().widthPixels;
        return Math.min(k.dp(380), all * 42 / 100);
    }

    /** What shows on a single display. With two, everything always does. */
    void show(boolean bars, boolean lists) {
        if (!one) return;
        bar.setVisibility(bars ? View.VISIBLE : View.GONE);
        if (side == null) return;
        side.setVisibility(bars && lists ? View.VISIBLE : View.GONE);
        edge.setVisibility(side.getVisibility());
    }

    /** Gives the right stick to what is read, if nothing around the focus can use it. */
    private static final class Around extends FrameLayout implements PadView {
        private final View content;

        Around(View inside, View content) {
            super(inside.getContext());
            this.content = content;
            addView(inside, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        }

        @Override
        public boolean takesFocus() {
            return false;
        }

        @Override
        public boolean press(Press p) {
            return false;
        }

        @Override
        public boolean scroll(float dx, float dy) {
            return content instanceof PadView && ((PadView) content).scroll(dx, dy);
        }
    }
}
