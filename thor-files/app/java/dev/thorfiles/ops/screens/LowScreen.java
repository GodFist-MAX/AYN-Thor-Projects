package dev.thorfiles.ops.screens;

import android.view.View;

import dev.thorfiles.app.Screen;
import dev.thorfiles.ui.Stage;
import dev.thorfiles.ui.Stages;

/** A screen with what can be pressed on the bottom display. The focus goes down there with it, and back at the end. */
abstract class LowScreen extends Screen {
    private Stage came;

    final void down(View below) {
        if (came != null) return;
        came = Stages.front();
        Stages.use(Stage.of(below));
    }

    @Override
    protected void closed() {
        if (Stages.all().contains(came)) Stages.use(came);
    }
}
