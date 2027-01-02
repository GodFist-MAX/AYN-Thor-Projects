package dev.thorfiles.scan.screens;

import android.view.View;
import android.view.ViewGroup;

import dev.thorfiles.app.Screen;
import dev.thorfiles.ui.Kit;
import dev.thorfiles.ui.Stage;
import dev.thorfiles.ui.Stages;

/** A screen with a picture on top and everything to touch below. The buttons go down with it, and back when it closes. */
abstract class LowScreen extends Screen {
    /** From this width on, in dp, one display has room for both halves side by side. */
    private static final int BESIDE = 760;

    private Stage came;
    private boolean went;

    /** To call at the end of {@link #attach}, with a view of the lower half. */
    final void down(View below) {
        if (went) return;
        went = true;
        came = Stages.front();
        Stage s = Stage.of(below);
        if (s != null) Stages.use(s);
    }

    static boolean isWide(ViewGroup place, Kit k) {
        int width = place.getWidth() > 0 ? place.getWidth() : k.context.getResources().getDisplayMetrics().widthPixels;
        return width >= k.dp(BESIDE);
    }

    @Override
    protected void closed() {
        if (came != null && Stages.all().contains(came)) Stages.use(came);
    }
}
