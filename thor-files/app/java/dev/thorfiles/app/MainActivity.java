package dev.thorfiles.app;

import android.content.Intent;
import android.os.Bundle;

/** The app's front door. On the top display it brings {@link SecondActivity} along. */
public final class MainActivity extends DeckActivity {
    private boolean launched;

    @Override
    protected void onCreate(Bundle state) {
        launched = true;
        super.onCreate(state);
        if (state == null) Openings.arrived(getIntent());
    }

    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        setIntent(i);
        // The icon was tapped again. Both displays are wanted then, also if another app has taken one of them.
        if (Intent.ACTION_MAIN.equals(i.getAction())) Screens.bringSecond(this);
        Openings.arrived(i);
        Openings.waiting();
    }

    @Override
    boolean coming() {
        boolean now = launched;
        launched = false;
        return now && Screens.bringSecond(this);
    }
}
