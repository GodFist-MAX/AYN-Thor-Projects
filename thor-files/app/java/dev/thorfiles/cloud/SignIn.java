package dev.thorfiles.cloud;

import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.SourceException.Kind;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.fs.StoppedException;

import java.io.IOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;

/**
 * One sign-in: the page for the browser, the answer that comes back from it, and the trade of that answer for a token.
 * PKCE ties them together, so an answer is worth nothing to another app that gets hold of it:
 * https://www.rfc-editor.org/rfc/rfc7636
 */
final class SignIn {
    final Service service;
    final Client client;
    /** The address that the browser goes back to, or null if its page shows a code to copy. */
    final String redirect;
    final String state = random(), verifier = random(), challenge;
    /** The address of the account that signs in again, or null. */
    final String hint;
    /** There is an account of this service already, and this is to be one more. */
    final boolean another;

    private final CountDownLatch there = new CountDownLatch(1);
    private volatile Map<String, String> answer;
    private String host = "";

    SignIn(Service service, Client client, String redirect, String hint, boolean another) {
        this.service = service;
        this.client = client;
        this.redirect = redirect;
        this.hint = hint;
        this.another = another;
        byte[] sum = Sum.digest("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII));
        challenge = Base64.getUrlEncoder().withoutPadding().encodeToString(sum);
    }

    /** 256 random bits in 43 letters, digits, "-" and "_". */
    private static String random() {
        byte[] b = new byte[32];
        new SecureRandom().nextBytes(b);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
    }

    String page() {
        return service.page(this);
    }

    /**
     * Takes the address that the browser came back to, or the code that its page showed. False if it isn't an answer to
     * this sign-in. Only the first one counts.
     */
    boolean back(String text) {
        Map<String, String> got = new HashMap<>();
        String t = text.trim();
        int i = t.indexOf('?');
        if (i < 0) {
            if (redirect != null || !t.matches("[A-Za-z0-9._~+/=-]{8,2048}")) return false;
            got.put("code", t);
        } else {
            int end = t.indexOf('#', i);
            for (String pair : t.substring(i + 1, end < 0 ? t.length() : end).split("&")) {
                int j = pair.indexOf('=');
                if (j > 0) got.putIfAbsent(decode(pair.substring(0, j)), decode(pair.substring(j + 1)));
            }
            if (!state.equals(got.get("state")) || !got.containsKey("code") && !got.containsKey("error")) return false;
        }
        synchronized (this) {
            if (answer != null) return false;
            answer = got;
        }
        there.countDown();
        return true;
    }

    private static String decode(String s) {
        try {
            return URLDecoder.decode(s, StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            return "";
        }
    }

    /** Waits for the browser, and gives back the service's answer with the tokens in it. */
    Json finish(Http http, Stop stop) throws IOException {
        Runnable wake = there::countDown;
        stop.onStop(wake);
        try {
            there.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new StoppedException();
        } finally {
            stop.forget(wake);
        }
        stop.check();
        String error = answer.getOrDefault("error", ""), why = answer.getOrDefault("error_description", "");
        if (error.equals("access_denied")) throw new SourceException(Kind.DENIED, "The sign-in was cancelled.");
        if (!error.isEmpty()) throw refused(Json.parse(Json.write(Json.of("error", error, "error_description", why))), null);
        Json tokens = swap(http, stop);
        if (!service.enough(tokens)) {
            throw new SourceException(Kind.DENIED, "The app needs every permission on " + service.name + "'s page. Sign in again and tick them all.");
        }
        return tokens;
    }

    /** The browser says which of the service's servers has the account. A code that was typed is tried on each. */
    private Json swap(Http http, Stop stop) throws IOException {
        List<String> hosts = service.hosts();
        String named = answer.getOrDefault("hostname", "");
        ApiException last = null;
        for (String h : hosts.contains(named) ? Arrays.asList(named) : hosts) {
            try {
                Json tokens = new Api(service, http, null).json(service.swap(this, answer.get("code"), h).open(), stop);
                host = h;
                return tokens;
            } catch (ApiException e) {
                if (e.kind == Kind.OFFLINE) throw e;
                last = e;
            }
        }
        throw refused(last.answer, last);
    }

    /** The server that has the account, as soon as {@link #finish} is done. */
    String host() {
        return host;
    }

    private SourceException refused(Json a, Throwable cause) {
        return new SourceException(Kind.DENIED, service.name + " refused the sign-in: " + Service.words(a), cause);
    }
}
