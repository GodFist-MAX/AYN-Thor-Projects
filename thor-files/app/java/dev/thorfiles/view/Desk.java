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
 * lists have the bottom one. On a single display the controls stand below it, and the lists beside it or, where that would
 * leave too little room for both, between the two. They never lie over it, and both can be put away.
 */
final class Desk {
    /** Everything is on one display. */
    final boolean one;
    private final View bar, side, edge;
    /** How much of the height the lists get when they stand below the content. */
    private double share = 0.5;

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
            LinearLayout both = narrow(k) ? new Below(k) : new LinearLayout(k.context);
            int line = Math.max(1, k.dp(1));
            both.addView(content, narrow(k) ? new LinearLayout.LayoutParams(match, 0, 1) : new LinearLayout.LayoutParams(0, match, 1));
            if (side != null) {
                both.addView(edge, narrow(k) ? new LinearLayout.LayoutParams(match, line) : new LinearLayout.LayoutParams(line, match));
                side.setBackgroundColor(k.look.ground);
                both.addView(side, narrow(k) ? new LinearLayout.LayoutParams(match, 0) : new LinearLayout.LayoutParams(wide(k), match));
            }
            l.addView(both, new LinearLayout.LayoutParams(match, 0, 1));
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

    /** A single display has too little room for the lists beside the content, and for words on all buttons. */
    static boolean narrow(Kit k) {
        return wide(k) < k.dp(300);
    }

    /** The content above, and the lists below it. */
    private final class Below extends LinearLayout {
        private final int least;

        Below(Kit k) {
            super(k.context);
            least = k.dp(190);
            setOrientation(VERTICAL);
        }

        @Override
        protected void onMeasure(int w, int h) {
            int all = MeasureSpec.getSize(h);
            // While Android's keyboard is there, hardly any room is left, and that belongs to the field it types into.
            if (side != null) side.getLayoutParams().height = Math.min(all, Math.max((int) (all * share), least));
            super.onMeasure(w, h);
        }
    }

    /** What shows on a single display. With two, everything always does. share: how much of the height the lists get if they stand below. */
    void show(boolean bars, boolean lists, double share) {
        if (!one) return;
        this.share = share;
        bar.setVisibility(bars ? View.VISIBLE : View.GONE);
        if (side == null) return;
        side.setVisibility(bars && lists ? View.VISIBLE : View.GONE);
        edge.setVisibility(side.getVisibility());
        ((View) side.getParent()).requestLayout();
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
