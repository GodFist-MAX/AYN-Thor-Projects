package dev.crossbeat.core;

import android.accounts.Account;
import android.accounts.AccountManager;
import android.accounts.AccountManagerCallback;
import android.accounts.AccountManagerFuture;
import android.accounts.AuthenticatorException;
import android.accounts.OperationCanceledException;
import android.app.Activity;
import android.os.Bundle;
import android.os.Handler;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Stands in for Google: answers requests as a test tells it to, and gives out tokens through Android's accounts. */
final class Google extends AccountManager implements Http {
    static final String API = "https://youtube.googleapis.com/youtube/v3/";

    /** Every address in order, without the part that all of the API's have. */
    final List<String> requests = new ArrayList<>();
    /** The headers of the last request, and what it sent. */
    Map<String, String> headers;
    String form;
    /** Tokens that aren't to be given out any more. */
    final List<String> dropped = new ArrayList<>();
    /** The account, the kind of token, and whether a screen may come up, for each token that was asked for. */
    final List<String> tokensAsked = new ArrayList<>();
    /** Runs while a request is on its way. */
    Runnable meanwhile;
    /** What asking for a token brings: a token, an exception, or null when Google wants to show a screen first. */
    Object token;
    /** The same once the app has dropped that token. */
    Object next;
    private final Map<String, Deque<Object>> replies = new HashMap<>();

    /** Another reply to addresses that start like this. They come in order, and the last one stays. */
    Google on(String start, int status, String body) {
        return add(start, new Reply(status, body));
    }

    /** The same, but nothing arrives. */
    Google fails(String start, String code) {
        return add(start, new MusicException(code, "Google can't be reached."));
    }

    private Google add(String start, Object reply) {
        replies.computeIfAbsent(start, x -> new ArrayDeque<>()).add(reply);
        return this;
    }

    void forget() {
        replies.clear();
        requests.clear();
    }

    @Override
    public Reply send(String url, Map<String, String> headers, String form) throws MusicException {
        String what = url.startsWith(API) ? url.substring(API.length()) : url;
        requests.add(what);
        this.headers = headers;
        this.form = form;
        if (meanwhile != null) meanwhile.run();
        for (Map.Entry<String, Deque<Object>> e : replies.entrySet()) {
            if (!what.startsWith(e.getKey())) continue;
            Object reply = e.getValue().size() > 1 ? e.getValue().poll() : e.getValue().peek();
            if (reply instanceof MusicException) throw (MusicException) reply;
            return (Reply) reply;
        }
        throw new AssertionError("nobody expected " + what);
    }

    @Override
    public AccountManagerFuture<Bundle> getAuthToken(Account account, String type, Bundle options, Activity activity,
                                                     AccountManagerCallback<Bundle> callback, Handler handler) {
        AccountManagerFuture<Bundle> future = future(account, type, true);
        callback.run(future);
        return future;
    }

    @Override
    public AccountManagerFuture<Bundle> getAuthToken(Account account, String type, Bundle options, boolean notifyAuthFailure,
                                                     AccountManagerCallback<Bundle> callback, Handler handler) {
        return future(account, type, notifyAuthFailure);
    }

    private AccountManagerFuture<Bundle> future(Account account, String type, boolean screens) {
        tokensAsked.add(account.type + " " + account.name + " " + type + " " + screens);
        Object result = token;
        return (timeout, unit) -> {
            if (result instanceof OperationCanceledException) throw (OperationCanceledException) result;
            if (result instanceof IOException) throw (IOException) result;
            if (result instanceof AuthenticatorException) throw (AuthenticatorException) result;
            Bundle b = new Bundle();
            if (result != null) b.putString(KEY_AUTHTOKEN, (String) result);
            return b;
        };
    }

    @Override
    public void invalidateAuthToken(String accountType, String token) {
        dropped.add(accountType + " " + token);
        this.token = next;
    }
}
