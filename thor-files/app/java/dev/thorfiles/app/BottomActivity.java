package dev.thorfiles.app;

import android.app.Activity;
import android.os.Bundle;

/** The pane on the bottom screen. */
public final class BottomActivity extends Activity {
    private FirstList list;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        list = new FirstList(this, "/Download");
        setContentView(list);
    }

    @Override
    protected void onResume() {
        super.onResume();
        list.load();
    }
}
