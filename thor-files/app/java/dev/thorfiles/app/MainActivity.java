package dev.thorfiles.app;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.Display;

/** The app's front door, and the pane on the top screen. */
public final class MainActivity extends Activity {
    private FirstList list;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        list = new FirstList(this, "/");
        setContentView(list);
    }

    @Override
    protected void onResume() {
        super.onResume();
        list.load();
        Display bottom = Screens.bottom(this);
        if (bottom != null && Screens.isTop(getDisplay())) {
            startActivity(new Intent(this, BottomActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION),
                    Screens.on(bottom));
        }
    }
}
