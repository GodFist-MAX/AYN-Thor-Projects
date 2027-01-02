package dev.thorfiles.cloud;

import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Stop;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * An account's permission to use its service. What is stored is the lasting part of it. Most services only give out
 * short-lived tokens for that, which stay in memory. One thread renews them while the others wait.
 */
final class Token {
    /** Writes changes down, and returns when they are safe. */
    interface Keeper {
        void renewed(String lasting) throws IOException;

        /** The service doesn't accept it any more, so the user has to sign in again. */
        void ended();

        /** Adds to a SIGN_IN who has to do that. */
        default SourceException who(SourceException why) {
            return why;
        }
    }

    private static final class Access {
        String token;
        long until;
    }

    private final Service service;
    private final Client client;
    private final Api plain;
    private final Keeper keeper;
    private final Map<String, Access> now = new HashMap<>();
    private String lasting;

    Token(Service service, Client client, Http http, String lasting, Keeper keeper) {
        this.service = service;
        this.client = client;
        this.plain = new Api(service, http, null);
        this.lasting = lasting;
        this.keeper = keeper;
    }

    /** A token that works now. Audience: the server it is for, or null for the service's usual one. */
    synchronized String get(String audience, Stop stop) throws IOException {
        if (lasting.isEmpty()) throw signIn();
        Access a = now.get(audience);
        if (a != null && a.until - System.nanoTime() > 0) return a.token;
        Request q = service.renew(client, lasting, audience);
        if (q == null) return lasting;
        try {
            return take(plain.json(q.open(), stop), audience);
        } catch (ApiException e) {
            if (e.kind != SourceException.Kind.SIGN_IN) throw e;
            end();
            throw who(e);
        }
    }

    SourceException who(SourceException e) {
        return e.kind == SourceException.Kind.SIGN_IN ? keeper.who(e) : e;
    }

    /** Keeps what came with a token, and gives back the token itself. */
    synchronized String take(Json answer, String audience) throws IOException {
        String next = answer.text("refresh_token");
        // First written down and then used: Microsoft's old one doesn't work for long after that.
        if (!next.isEmpty() && !next.equals(lasting)) {
            keeper.renewed(next);
            lasting = next;
        }
        Access a = new Access();
        a.token = answer.text("access_token");
        if (a.token.isEmpty()) throw signIn();
        a.until = System.nanoTime() + TimeUnit.SECONDS.toNanos(Math.max(30, answer.number("expires_in", 600) - 60));
        now.put(audience, a);
        return a.token;
    }

    /** The service didn't accept this one. */
    synchronized void refused(String used) {
        now.values().removeIf(a -> a.token.equals(used));
        if (used.equals(lasting)) end();
    }

    private void end() {
        lasting = "";
        now.clear();
        keeper.ended();
    }

    private SourceException signIn() {
        return who(new SourceException(SourceException.Kind.SIGN_IN, service.sentence(SourceException.Kind.SIGN_IN, "")));
    }
}
