package dev.crossbeat.core;

import android.accounts.Account;
import android.accounts.AccountManager;
import android.accounts.AccountManagerFuture;
import android.accounts.AuthenticatorException;
import android.accounts.OperationCanceledException;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;

import org.json.JSONObject;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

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

    static final String TYPE = "com.google", TOKEN_TYPE = "oauth2:" + SCOPE;
    static final String REVOKE = "https://oauth2.googleapis.com/revoke";
    private static final String FILE = "account";
    private static final long TOKEN_SECONDS = 30;

    /** Hears how signing in went, on the main thread. */
    public interface Callback {
        /** @param error null when the account is signed in */
        void done(MusicException error);
    }

    private final AccountManager manager;
    private final SecretStore secrets;
    private final Http http;
    private boolean loaded;
    private String name;
    private volatile boolean refused;

    public GoogleAccount(Context context) {
        this(context, new SecretStore(YouTube.folder(context), new SecretStore.AndroidKeystore()), new Http.Network("Google"));
    }

    GoogleAccount(Context context, SecretStore secrets, Http http) {
        this.manager = AccountManager.get(context.getApplicationContext());
        this.secrets = secrets;
        this.http = http;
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
        String chosenName = chosen == null ? null : chosen.getStringExtra(AccountManager.KEY_ACCOUNT_NAME);
        if (chosenName == null || chosenName.isEmpty()) {
            callback.done(new MusicException(MusicException.CANCELLED, "No Google account was chosen."));
            return;
        }
        manager.getAuthToken(new Account(chosenName, TYPE), TOKEN_TYPE, null, activity, future -> {
            MusicException error = null;
            try {
                tokenIn(future);
                save(chosenName);
            } catch (MusicException e) {
                error = e;
            }
            callback.done(error);
        }, null);
    }

    private synchronized void save(String account) throws MusicException {
        secrets.write(FILE, Json.put(new JSONObject(), "name", account));
        name = account;
        loaded = true;
        refused = false;
    }

    @Override
    public synchronized String account() {
        if (!loaded) {
            JSONObject saved = secrets.read(FILE);
            name = saved == null ? null : Json.textOrNull(saved, "name", 320);
            // What's there and can't be read now may be readable the next time.
            loaded = saved != null || !secrets.has(FILE);
        }
        return name;
    }

    @Override
    public boolean needsSignIn() {
        return refused;
    }

    @Override
    public String token() throws MusicException {
        String account = account();
        if (account == null) throw new MusicException(MusicException.SIGNED_OUT, "Sign in with Google first.");
        try {
            String token = tokenIn(manager.getAuthToken(new Account(account, TYPE), TOKEN_TYPE, null, false, null, null));
            refused = false;
            return token;
        } catch (MusicException e) {
            if (e.code.equals(MusicException.SIGNED_OUT)) refused = true;
            throw e;
        }
    }

    private static String tokenIn(AccountManagerFuture<Bundle> future) throws MusicException {
        try {
            Bundle result = future.getResult(TOKEN_SECONDS, TimeUnit.SECONDS);
            String token = result == null ? null : result.getString(AccountManager.KEY_AUTHTOKEN);
            // Without one there's a screen to show first: Google's consent, or the account's password.
            if (token == null || token.isEmpty()) throw new MusicException(MusicException.SIGNED_OUT, "Google wants you to sign in again.");
            return token;
        } catch (OperationCanceledException e) {
            throw new MusicException(MusicException.CANCELLED, "Signing in with Google was stopped, or took too long.");
        } catch (IOException e) {
            throw new MusicException(MusicException.OFFLINE, "Google can't be reached. Check the internet connection.");
        } catch (AuthenticatorException | IllegalArgumentException e) {
            // Google Play services answer with short codes that nobody documents. These are hints, and no more.
            String why = String.valueOf(e.getMessage()).toLowerCase(Locale.ROOT);
            if (why.contains("unregistered") || why.contains("invalid_client") || why.contains("audience"))
                throw new MusicException(MusicException.REFUSED, "Google doesn't know this app yet. Create an Android OAuth client with the package name and SHA-1"
                        + " from the setup steps, wait a few minutes, and try again.");
            if (why.contains("badauth") || why.contains("needpermission") || why.contains("needremoteconsent") || why.contains("accountdeleted"))
                throw new MusicException(MusicException.SIGNED_OUT, "Google wants you to sign in again.");
            throw new MusicException(MusicException.REFUSED, "Google refused the sign-in. Check the OAuth client and the consent screen in your Google Cloud project.");
        }
    }

    @Override
    public void drop(String token) {
        manager.invalidateAuthToken(TYPE, token);
    }

    @Override
    public void signOut() throws MusicException {
        String token = null;
        MusicException problem = null;
        if (account() != null) {
            try {
                token = token();
            } catch (MusicException e) {
                // Signed out at Google already, or out of reach.
                if (!e.code.equals(MusicException.SIGNED_OUT)) problem = e;
            }
        }
        synchronized (this) {
            secrets.delete(FILE);
            name = null;
            loaded = true;
            refused = false;
        }
        if (token != null) {
            try {
                Http.Reply r = http.send(REVOKE, Collections.singletonMap("Content-Type", "application/x-www-form-urlencoded"),
                        "token=" + URLEncoder.encode(token, StandardCharsets.UTF_8));
                // 400 is for a token that isn't valid any more.
                if (r.status != 200 && r.status != 400) problem = new MusicException(MusicException.REFUSED, "");
            } catch (MusicException e) {
                problem = e;
            }
            drop(token);
        }
        if (problem != null) throw new MusicException(problem.code, "You're signed out here, but Google couldn't be told. You can take the app's access back in your Google account's settings.");
    }
}
