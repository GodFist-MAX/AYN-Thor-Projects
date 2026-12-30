package dev.thor.livewallpaper;

import android.graphics.drawable.ColorDrawable;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;

/** Windows that use the whole screen. */
final class FullScreen {
    private FullScreen() {
    }

    /** Puts the system bars away until a swipe. Call it after the content is set. */
    static void fill(Window window, int background) {
        window.setBackgroundDrawable(new ColorDrawable(background));
        window.setDecorFitsSystemWindows(false);
        WindowInsetsController bars = window.getInsetsController();
        if (bars == null) return;
        bars.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        bars.hide(WindowInsets.Type.systemBars());
    }
}
