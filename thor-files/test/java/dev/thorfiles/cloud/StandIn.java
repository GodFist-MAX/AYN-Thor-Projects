package dev.thorfiles.cloud;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeSet;

/**
 * Plays one of the services: its sign-in and its files. It follows what the service's documentation says, and every
 * request has to be one of {@link Calls}, with no field that isn't in there.
 */
abstract class StandIn implements Server.Player {
    static final class Item {
        String id, parent, name;
        boolean folder, trashed;
        byte[] data = new byte[0];
        /** Milliseconds. */
        long modified = 1_700_000_000_000L;
        int version = 1;
        /** What only one service has. */
        final Map<String, String> more = new HashMap<>();
    }

    private static final class Grant {
        String client, redirect, challenge, scope;
        boolean used;
    }

    final Server server;
    final Random random = new Random(11);
    final Map<String, Item> items = new LinkedHashMap<>();
    /** The client IDs that this service knows, with their secret or "". */
    final Map<String, String> clients = new HashMap<>();
    /** The lasting tokens that still work. */
    final Set<String> lasting = new TreeSet<>();
    /** The short-lived ones, with the server that each of them is for. */
    final Map<String, String> access = new HashMap<>();
    private final Map<String, Grant> grants = new HashMap<>();
    private final Calls calls;
    /** For people: asks before it goes back to the app. Tests are always allowed in. */
    boolean asks;
    /** How many items a page of a list has at most. */
    int pageSize = 1000;
    /** Each list starts with an empty page, as the services say it may. */
    boolean emptyFirst;
    /** One byte of each upload changes on its way. */
    boolean garbles;
    /** How many bytes of a piece get kept, for a service that may take only its start. */
    int keeps = Integer.MAX_VALUE;
    String user = "anna@example.com";
    /** What takes up room in the account and isn't a file here. */
    long other;

    StandIn(Server server) throws IOException {
        this.server = server;
        calls = new Calls();
        server.with(this);
    }

    // Files

    synchronized Item item(String id, String parent, String name, boolean folder) {
        Item i = new Item();
        i.id = id;
        i.parent = parent;
        i.name = name;
        i.folder = folder;
        items.put(id, i);
        return i;
    }

    synchronized List<Item> in(String parent) {
        List<Item> all = new ArrayList<>();
        for (Item i : items.values()) if (i.parent.equals(parent) && !i.trashed) all.add(i);
        return all;
    }

    /** Of a service whose names aren't case-sensitive, when any is set. */
    synchronized Item child(String parent, String name, boolean any) {
        for (Item i : in(parent)) if (any ? i.name.equalsIgnoreCase(name) : i.name.equals(name)) return i;
        return null;
    }

    boolean isIn(Item i, String folder) {
        for (; i != null; i = items.get(i.parent)) if (i.id.equals(folder)) return true;
        return false;
    }

    synchronized byte[] data(String parent, String name) {
        Item i = child(parent, name, false);
        return i == null ? null : i.data;
    }

    synchronized void emptyTrash() {
        items.values().removeIf(i -> {
            if (i.trashed) i.data = new byte[0];
            return i.trashed;
        });
    }

    /** What is left of data that was sent here. */
    byte[] arrived(byte[] data) {
        if (!garbles || data.length == 0) return data;
        byte[] b = data.clone();
        b[b.length / 2] ^= 1;
        return b;
    }

    static boolean same(byte[] data, String kind, String digits) {
        return Sum.hex(Sum.digest(kind).digest(data)).equals(digits);
    }

    static String sum(String kind, byte[] data) {
        return Sum.hex(Sum.digest(kind).digest(data));
    }

    String random(int length, String from) {
        StringBuilder b = new StringBuilder();
        while (b.length() < length) b.append(from.charAt(random.nextInt(from.length())));
        return b.toString();
    }

    String random(int length) {
        return random(length, "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789");
    }

    // Requests

    void mistake(String what) {
        if (what != null) server.mistakes.add(what);
    }

    /** Checks the request against the list of calls. */
    void check(Server.Call c, Set<String> bodyFields) {
        mistake(calls.wrong(c, bodyFields));
    }

    Server.Answer json(Server.Call c, Object value) throws IOException {
        mistake(calls.wrong(c, Json.parse(Json.write(value))));
        return Server.Answer.json(200, value);
    }

    // Sign-in

    /** The answer of a server for sign-ins to a request that it doesn't accept. */
    static Server.Answer no(String error, String why) {
        return Server.Answer.json(400, Json.of("error", error, "error_description", why));
    }

    /** The page where a user allows the app in, or not. */
    Server.Answer allow(Server.Call c, String shown) throws IOException {
        Map<String, String> q = c.fields();
        boolean answered = q.remove("answer.allow") != null, cancelled = q.remove("answer.cancel") != null;
        c.query = c.query.replaceAll("&answer\\.(allow|cancel)=1", "");
        check(c, Collections.emptySet());
        if (asks && !answered && !cancelled) {
            return Server.Answer.page("<!DOCTYPE html><meta name=viewport content='width=device-width'><title>" + shown + "</title><style>body{font:18px sans-serif;max-width:30em;margin:2em auto;padding:0 1em}"
                    + "a{display:inline-block;padding:.7em 1.4em;margin:1em 1em 0 0;border-radius:6px;background:#1a66d9;color:#fff;text-decoration:none}</style><h1>" + shown + "</h1>"
                    + "<p>This page belongs to a stand-in for tests, not to " + shown + ".</p><p>FileDeck wants to see and change the files of <b>" + user + "</b>.</p>"
                    + "<a href='" + c.path + "?" + c.query.replace("'", "%27") + "&answer.allow=1'>Allow</a><a href='" + c.path + "?" + c.query.replace("'", "%27") + "&answer.cancel=1'>Cancel</a>");
        }
        Grant g = new Grant();
        g.client = q.get("client_id");
        g.redirect = q.get("redirect_uri");
        g.challenge = q.get("code_challenge");
        g.scope = q.get("scope");
        String code = random(43);
        grants.put(code, g);
        if (g.redirect == null) return Server.Answer.page("<h1>" + code + "</h1>");
        List<Object> back = new ArrayList<>();
        Collections.addAll(back, "state", q.get("state"), cancelled ? "error" : "code", cancelled ? "access_denied" : code);
        if (!cancelled) back.addAll(extra());
        return new Server.Answer(302).header("Location", Request.url(g.redirect, back.toArray()));
    }

    /** What else comes back with the code. */
    List<Object> extra() {
        return Collections.emptyList();
    }

    /** What is wrong with a code, or null if it can be traded. It works once, with the right verifier, and for the same address. */
    String wrongCode(Map<String, String> f, boolean pkce) {
        Grant g = grants.get(f.get("code"));
        if (g == null || g.used) return "The code isn't known, or was used already.";
        g.used = true;
        if (!g.client.equals(f.get("client_id"))) return "The code belongs to another client.";
        if (!pkce) return null;
        if (g.redirect != null && !g.redirect.equals(f.get("redirect_uri"))) return "The address isn't the one that the code was made for.";
        String v = f.getOrDefault("code_verifier", "");
        byte[] sum = Sum.digest("SHA-256").digest(v.getBytes(StandardCharsets.US_ASCII));
        String wanted = Base64.getUrlEncoder().withoutPadding().encodeToString(sum);
        return v.length() >= 43 && v.length() <= 128 && wanted.equals(g.challenge) ? null : "The code verifier doesn't fit.";
    }

    String scope(String code) {
        return grants.get(code).scope;
    }

    synchronized String newAccess(String audience) {
        String t = "access-" + random(24);
        access.put(t, audience);
        return t;
    }

    synchronized String newLasting() {
        String t = "lasting-" + random(24);
        lasting.add(t);
        return t;
    }

    /** All short-lived tokens run out. */
    synchronized void expire() {
        access.clear();
    }

    /** Whether the request has a token for this server. */
    synchronized boolean in(Server.Call c, String audience) {
        String h = c.header("Authorization");
        return h.startsWith("Bearer ") && audience.equals(access.get(h.substring(7)));
    }

    /** As if the app had just started, with an account that is signed in. */
    Branch branch(File spool) {
        Service s = service();
        Client client = new Client(clients.keySet().iterator().next(), clients.values().iterator().next());
        Token token = new Token(s, client, new Http(server::detour), newLasting(), new Token.Keeper() {
            @Override
            public void renewed(String now) {
            }

            @Override
            public void ended() {
            }
        });
        return new Branch(s.remote(new Api(s, new Http(server::detour), token), host()), s.id, spool);
    }

    abstract Service service();

    String host() {
        return "";
    }
}
