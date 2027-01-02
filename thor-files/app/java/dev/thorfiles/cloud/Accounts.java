package dev.thorfiles.cloud;

import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.SourceException.Kind;
import dev.thorfiles.fs.Stop;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * The accounts that are signed in, and the client IDs that the user got from the services. All of it is in the app's
 * store for passwords, so everything that can throw an IOException belongs on a background thread.
 */
public final class Accounts {
    /** Keeps secrets encrypted. */
    public interface Safe {
        /** Null if there is nothing with this name. */
        String get(String name) throws IOException;

        /** Returns when it is safe on the disk. Null takes the name out. */
        void put(String name, String value) throws IOException;
    }

    private static final String LIST = "cloud.accounts", ACCOUNT = "cloud.account.", TOKEN = "cloud.token.", VALUE = "cloud.value.";

    private final Safe safe;
    private final Http http;
    /** From keys/cloud.properties on the computer that built the app. */
    private final Map<String, String> built;
    private final File spool;
    private final List<Account> all = new CopyOnWriteArrayList<>();
    private final List<Runnable> watchers = new CopyOnWriteArrayList<>();
    private volatile boolean loaded;

    /** Spool: a folder that only this app can read, for files on their way. */
    Accounts(Safe safe, Http http, Map<String, String> built, File spool) {
        this.safe = safe;
        this.http = http;
        this.built = built;
        this.spool = spool;
    }

    /** Reads the accounts, if nobody has done that yet. Until then there seem to be none. */
    void load() throws IOException {
        if (loaded) return;
        synchronized (this) {
            if (loaded) return;
            List<Account> found = new ArrayList<>();
            for (String id : text(LIST).split(" ")) {
                Json a = id.isEmpty() ? Json.NONE : Json.parse(text(ACCOUNT + id));
                Service s = Service.of(a.text("service"));
                if (s == null) continue;
                found.add(new Account(this, http, spool, id, s, new Client(a.text("client"), a.text("secret")), a.text("host"), a.text("who"), a.text("label"),
                        a.text("name"), text(TOKEN + id)));
            }
            Spool.clear(spool);
            all.addAll(found);
            loaded = true;
        }
        changed();
    }

    boolean loaded() {
        return loaded;
    }

    private String text(String name) throws IOException {
        String t = safe.get(name);
        return t == null ? "" : t;
    }

    public List<Account> all() {
        return all;
    }

    /** Null if there is none with this ID. */
    public Account of(String id) {
        for (Account a : all) if (a.id.equals(id)) return a;
        return null;
    }

    Account named(String name) {
        for (Account a : all) if (a.name.equals(name)) return a;
        return null;
    }

    /** Calls back, on any thread, when an account comes or goes or needs the user. */
    void watch(Runnable changed) {
        watchers.add(changed);
    }

    void unwatch(Runnable changed) {
        watchers.remove(changed);
    }

    private void changed() {
        for (Runnable w : watchers) w.run();
    }

    // What the user got from the services

    /** What was typed into the app. Otherwise what was built into it, and "" if there is neither. */
    String value(Service.Value v) throws IOException {
        String typed = text(VALUE + v.key);
        return typed.isEmpty() ? built.getOrDefault(v.key, "").trim() : typed;
    }

    /** "" goes back to what was built into the app. */
    void value(Service.Value v, String text) throws IOException {
        safe.put(VALUE + v.key, text.trim().isEmpty() ? null : text.trim());
        changed();
    }

    /** The values that the service still needs before anybody can sign in. */
    List<Service.Value> missing(Service s) throws IOException {
        List<Service.Value> none = new ArrayList<>();
        for (Service.Value v : s.values) if (v.needed && value(v).isEmpty()) none.add(v);
        return none;
    }

    Client client(Service s) throws IOException {
        List<Service.Value> none = missing(s);
        if (!none.isEmpty()) {
            StringBuilder b = new StringBuilder(s.name + " needs its ");
            for (Service.Value v : none) b.append(v == none.get(0) ? "" : " and its ").append(v.label);
            throw new SourceException(Kind.SIGN_IN, b + " first.");
        }
        return new Client(value(s.values.get(0)), s.values.size() > 1 ? value(s.values.get(1)) : "");
    }

    // Signing in and out

    /**
     * Waits for the end of a sign-in, asks whose account it is, and keeps it. An account that is here already gets the
     * new permission and stays the same folder.
     */
    Account finish(SignIn s, Stop stop) throws IOException {
        load();
        Json tokens = s.finish(http, stop);
        String lasting = tokens.text(s.service.lasts());
        if (lasting.isEmpty()) throw new SourceException(Kind.DENIED, s.service.name + " gave no lasting permission. Try to sign in again.");
        // This one isn't in the store yet, so nothing of it is left behind if the next step fails.
        String[] last = {lasting};
        Token token = new Token(s.service, s.client, http, lasting, new Token.Keeper() {
            @Override
            public void renewed(String now) {
                last[0] = now;
            }

            @Override
            public void ended() {
                last[0] = "";
            }
        });
        token.take(tokens, null);
        Remote.Who who = s.service.remote(new Api(s.service, http, token), s.host()).who(stop);
        if (who.id.isEmpty()) throw new SourceException(Kind.DENIED, s.service.name + " didn't say whose account it is. Try to sign in again.");
        return keep(s, who, last[0]);
    }

    private synchronized Account keep(SignIn s, Remote.Who who, String lasting) throws IOException {
        Account old = null;
        for (Account a : all) if (a.service == s.service && a.who.equals(who.id)) old = a;
        String id = old == null ? UUID.randomUUID().toString().substring(0, 8) : old.id, name = old == null ? free(s.service.name) : old.name;
        Account now = new Account(this, http, spool, id, s.service, s.client, s.host(), who.id, who.label, name, lasting);
        safe.put(TOKEN + id, lasting);
        store(now);
        if (old == null) all.add(now);
        else all.set(all.indexOf(old), now);
        storeList();
        changed();
        return now;
    }

    /** "Google Drive", and "Google Drive 2" for a second account. */
    private String free(String name) {
        for (int n = 1; ; n++) {
            String one = n == 1 ? name : name + " " + n;
            if (named(one) == null) return one;
        }
    }

    private void store(Account a) throws IOException {
        safe.put(ACCOUNT + a.id, Json.write(Json.of("service", a.service.id, "name", a.name, "label", a.label, "who", a.who, "host", a.host,
                "client", a.client.id, "secret", a.client.secret)));
    }

    private void storeList() throws IOException {
        StringBuilder b = new StringBuilder();
        for (Account a : all) b.append(b.length() == 0 ? "" : " ").append(a.id);
        safe.put(LIST, b.length() == 0 ? null : b.toString());
    }

    synchronized void rename(Account a, String name) throws IOException {
        if (!FilePath.isName(name)) throw new SourceException(Kind.BAD_NAME, "“" + name + "” can't be a name.");
        Account there = named(name);
        if (there != null && there != a) throw new SourceException(Kind.EXISTS, "“" + name + "” is there already.");
        String before = a.name;
        a.name = name;
        try {
            store(a);
        } catch (IOException e) {
            a.name = before;
            throw e;
        }
        changed();
    }

    /**
     * Forgets an account on this device. True if the service has also taken back the permission. Otherwise the user
     * can do that on the service's website.
     */
    boolean signOut(Account a, Stop stop) throws IOException {
        boolean revoked = false;
        try {
            revoked = a.signedIn() && a.branch.remote.revoke(a.lasting(), stop);
        } catch (SourceException e) {
            // Without a connection, or if the permission has ended already, it is still forgotten here.
        }
        synchronized (this) {
            all.remove(a);
            storeList();
            safe.put(TOKEN + a.id, null);
            safe.put(ACCOUNT + a.id, null);
        }
        changed();
        return revoked;
    }

    /** An account that was replaced or signed out in the meantime has nothing to write any more. */
    synchronized void token(Account a, String lasting) throws IOException {
        if (of(a.id) == a) safe.put(TOKEN + a.id, lasting);
    }

    void ended(Account a) {
        synchronized (this) {
            if (of(a.id) != a) return;
            try {
                safe.put(TOKEN + a.id, null);
            } catch (IOException e) {
                // Then it is tried once more after the next start, and ends again.
            }
        }
        changed();
    }
}
