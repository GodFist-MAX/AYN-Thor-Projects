package dev.crossbeat.core;

import android.accounts.AccountManager;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;

/**
 * Signs in with a Google account on the device, through Android's own AccountManager. Google knows the app by its
 * package name and the SHA-1 of its signing certificate, so there is no client secret, no redirect, and no
 * refresh token: tokens stay with the system and in memory.
 *
 * <p>Each app needs an Android OAuth client in the user's Google Cloud project, registered with the package name
 * and SHA-1 that {@link YouTube#status()} shows. The app's activity only starts the chooser:
 *
 * <pre>{@code
 * startActivityForResult(GoogleAccount.chooser(), PICK_ACCOUNT);
 *
 * // in onActivityResult, for PICK_ACCOUNT with RESULT_OK
 * account.signIn(this, data, error -> show(error == null ? "Signed in" : error.getMessage()));
 * }</pre>
 */
public final class GoogleAccount implements TokenSource {
    /** Reading the user's playlists and liked videos, and nothing else. */
    public static final String SCOPE = "https://www.googleapis.com/auth/youtube.readonly";

    static final String TYPE = "com.google";

    /** Hears how signing in went, on the main thread. */
    public interface Callback {
        /** @param error null when the account is signed in */
        void done(MusicException error);
    }

    private final Context context;

    public GoogleAccount(Context context) {
        this.context = context.getApplicationContext();
    }

    /** Android's own dialog to pick a Google account. Start it for a result, and pass the result to {@link #signIn}. */
    public static Intent chooser() {
        return AccountManager.newChooseAccountIntent(null, null, new String[]{TYPE}, null, null, null, null);
    }

    /**
     * Asks Google for access with the chosen account. Google shows its consent screen over the activity the first
     * time.
     *
     * @param chosen the data that the chooser returned
     */
    public void signIn(Activity activity, Intent chosen, Callback callback) {
        callback.done(new MusicException(MusicException.UNSUPPORTED, "Not built yet."));
    }

    @Override
    public String account() {
        return null;
    }

    @Override
    public String token() throws MusicException {
        throw new MusicException(MusicException.SIGNED_OUT, "Sign in with Google first.");
    }

    @Override
    public void drop(String token) {
    }

    @Override
    public void signOut() throws MusicException {
    }
}
