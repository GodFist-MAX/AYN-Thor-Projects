package dev.thorfiles.nav;

import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import dev.thorfiles.fs.Spot;
import dev.thorfiles.ui.Kit;
import dev.thorfiles.ui.Overlay;
import dev.thorfiles.ui.Press;

/** The tree of a pane that has no room for it: it comes in from the left and leaves once something was chosen. */
final class Side extends Overlay implements Tree.Taps {
    private final PaneModel pane;
    private Tree tree;

    Side(PaneModel pane) {
        this.pane = pane;
    }

    @Override
    public void open(Spot folder) {
        close();
        pane.go(folder);
        pane.home.focusList(pane);
    }

    @Override
    public void left() {
        close();
    }

    @Override
    public boolean press(Press p) {
        if (!p.is(Press.Key.START) || p.again) return false;
        close();
        return true;
    }

    @Override
    protected void closed() {
        if (tree != null) tree.close();
        tree = null;
    }

    @Override
    protected int side() {
        return Gravity.LEFT;
    }

    @Override
    protected View first() {
        return tree.list();
    }

    @Override
    protected FrameLayout.LayoutParams place(Kit k, int width, int height) {
        return new FrameLayout.LayoutParams(Math.min(k.dp(310), width - k.dp(56)), ViewGroup.LayoutParams.MATCH_PARENT, Gravity.LEFT);
    }

    @Override
    protected View make(Kit k) {
        if (tree != null) tree.close();
        tree = new Tree(k.pane(!pane.first), pane, this);
        FrameLayout f = new FrameLayout(k.context);
        f.setBackgroundColor(k.look.menu);
        f.setElevation(k.dp(8));
        f.addView(tree.list());
        return f;
    }
}
