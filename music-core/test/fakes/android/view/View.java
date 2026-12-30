package android.view;

import android.content.Context;

public class View {
    public static final int VISIBLE = 0, GONE = 8;

    private final Context context;
    /** Whether it's on screen. */
    public boolean shown = true;

    public View(Context context) {
        this.context = context;
    }

    public final Context getContext() {
        return context;
    }

    public boolean isShown() {
        return shown;
    }

    public int getWindowVisibility() {
        return shown ? VISIBLE : GONE;
    }
}
