package dev.thorfiles.cloud;

import android.app.Activity;
import android.net.Uri;
import android.os.Bundle;

/**
 * What the browser opens when it goes back to the app: with the answer to a sign-in, or because the user wants to. It
 * shows nothing itself. Any app can open it, so it believes nothing that doesn't belong to the sign-in that is open.
 */
public final class BackActivity extends Activity {
    static final String DONE = "dev.thorfiles:/done";

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        Uri u = getIntent().getData();
        SignInScreen.back(u == null ? "" : u.toString());
        Browser.back(this);
        finish();
    }
}
