package dev.crossbeat.core;

import android.accounts.AuthenticatorException;
import android.accounts.OperationCanceledException;
import android.content.Intent;

import java.io.IOException;
import java.util.Arrays;
import java.util.Collections;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;

/** Signing in through Android's accounts, as far as it goes without a Google account. */
final class GoogleAccountTest extends Test {
    private static final String NAME = "someone@example.com", WANTED = "com.google " + NAME + " oauth2:https://www.googleapis.com/auth/youtube.readonly ";

    private final Google google = new Google();
    private final SecretStore.Keys keys = new SecretStore.Keys() {
        @Override
        public SecretKey get(boolean create) {
            return new SecretKeySpec(new byte[32], "AES");
        }

        @Override
        public void delete() {
        }
    };
    private Device.App app;
    private GoogleAccount account;

    private void start() {
        app = new Device(dir).install("dev.example.player", "Player", "certificate");
        app.accounts = google;
        account = new GoogleAccount(app, new SecretStore(dir, keys), google);
    }

    private MusicException signIn(String name) {
        MusicException[] got = new MusicException[1];
        int[] calls = new int[1];
        account.signIn(app, name == null ? new Intent() : new Intent().putExtra("authAccount", name), e -> {
            got[0] = e;
            calls[0]++;
        });
        eq(1, calls[0]);
        return got[0];
    }

    private void signedIn() {
        start();
        google.token = google.next = "made-up-token";
        eq(null, signIn(NAME));
        google.tokensAsked.clear();
    }

    void onlyGoogleAccountsAreOffered() {
        eq("com.google", GoogleAccount.chooser().getStringExtra("types"));
    }

    void theChosenAccountIsKept() throws Exception {
        start();
        eq(null, account.account());
        fails(MusicException.SIGNED_OUT, () -> account.token());
        google.token = google.next = "made-up-token";
        eq(null, signIn(NAME));
        // Google may show its consent screen now, and not later on.
        eq(Collections.singletonList(WANTED + "true"), google.tokensAsked);
        for (int i = 0; i < 2; i++) {
            eq(NAME, account.account());
            eq("made-up-token", account.token());
            no(account.needsSignIn());
            start();
        }
        eq(WANTED + "false", google.tokensAsked.get(1));
        eq(0, google.requests.size());
    }

    void aSignInThatDoesntWorkSaysWhy() throws Exception {
        start();
        eq(MusicException.CANCELLED, signIn(null).code);
        eq(MusicException.CANCELLED, signIn("").code);
        account.signIn(app, null, e -> eq(MusicException.CANCELLED, e.code));
        eq(0, google.tokensAsked.size());
        why(new OperationCanceledException(), MusicException.CANCELLED, "stopped");
        why(new IOException("NetworkError"), MusicException.OFFLINE, "internet connection");
        why(new AuthenticatorException("UNREGISTERED_ON_API_CONSOLE"), MusicException.REFUSED, "Android OAuth client");
        why(new AuthenticatorException("BadAuthentication"), MusicException.SIGNED_OUT, "sign in again");
        why(new AuthenticatorException("somethingNew " + NAME), MusicException.REFUSED, "consent screen");
        why(new AuthenticatorException(null), MusicException.REFUSED, "consent screen");
        why(null, MusicException.SIGNED_OUT, "sign in again");
        eq(null, account.account());
        eq(0, dir.listFiles().length);
    }

    private void why(Object result, String code, String part) {
        google.token = result;
        MusicException e = signIn(NAME);
        eq(code, e.code);
        if (!e.getMessage().contains(part)) throw new AssertionError(e.getMessage());
        no(e.getMessage().contains(NAME));
    }

    void itKnowsWhenGoogleWantsTheUserAgain() throws Exception {
        signedIn();
        google.token = null;
        fails(MusicException.SIGNED_OUT, () -> account.token());
        yes(account.needsSignIn());
        eq(NAME, account.account());
        google.token = "made-up-token";
        eq("made-up-token", account.token());
        no(account.needsSignIn());
        // No connection says nothing about the sign-in.
        google.token = new IOException();
        fails(MusicException.OFFLINE, () -> account.token());
        no(account.needsSignIn());

        google.token = null;
        fails(MusicException.SIGNED_OUT, () -> account.token());
        google.token = "made-up-token";
        eq(null, signIn(NAME));
        no(account.needsSignIn());
    }

    void signingOutWithdrawsTheAccess() throws Exception {
        signedIn();
        google.on(GoogleAccount.REVOKE, 200, "{}");
        account.signOut();
        eq(Collections.singletonList("https://oauth2.googleapis.com/revoke"), google.requests);
        eq("token=made-up-token", google.form);
        eq("application/x-www-form-urlencoded", google.headers.get("Content-Type"));
        eq(Collections.singletonList("com.google made-up-token"), google.dropped);
        eq(null, account.account());
        eq(0, dir.listFiles().length);
        account.signOut();
        eq(1, google.requests.size());
        start();
        eq(null, account.account());
    }

    void signingOutWorksHereWithoutGoogle() throws Exception {
        for (Object token : Arrays.asList("made-up-token", new IOException(), new AuthenticatorException("x"))) {
            signedIn();
            google.forget();
            google.fails(GoogleAccount.REVOKE, MusicException.OFFLINE);
            google.token = token;
            String code = token instanceof AuthenticatorException ? MusicException.REFUSED : MusicException.OFFLINE;
            yes(fails(code, () -> account.signOut()).getMessage().contains("Google account's settings"));
            eq(null, account.account());
            eq(0, dir.listFiles().length);
        }
        signedIn();
        google.forget();
        google.on(GoogleAccount.REVOKE, 503, "");
        fails(MusicException.REFUSED, () -> account.signOut());
        eq(null, account.account());
    }

    void signedOutAtGoogleAlreadyIsFine() throws Exception {
        signedIn();
        google.token = null;
        account.signOut();
        eq(null, account.account());
        eq(0, google.requests.size());
        // As Google answers when it doesn't know the token any more.
        signedIn();
        google.on(GoogleAccount.REVOKE, 400, "{\"error\":\"invalid_token\"}");
        account.signOut();
        eq(null, account.account());
    }
}
