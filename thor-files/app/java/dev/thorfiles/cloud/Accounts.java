package dev.thorfiles.cloud;

import dev.thorfiles.fs.Events;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.SourceException.Kind;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.fs.StoppedException;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;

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
    /** By its key, what stood in keys/cloud.properties on the computer that built the app, or null. */
    private final UnaryOperator<String> built;
    private final File spool;
    /** Never changes itself. Another list takes its place. */
    private volatile List<Account> all = new ArrayList<>();
    private final List<Runnable> watchers = new CopyOnWriteArrayList<>();
    private volatile Consumer<Account> user = a -> { };
    private volatile boolean loaded;

    /** Spool: a folder that only this app can read, for files on their way. */
    Accounts(Safe safe, Http http, UnaryOperator<String> built, File spool) {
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
                Account one = id.isEmpty() ? null : read(id);
                if (one != null) found.add(one);
            }
            Spool.clear(spool);
            all = found;
            loaded = true;
        }
        changed();
    }

    /**
     * Null if its entry is gone or makes no sense, so that it doesn't take the other accounts along. If the store doesn't
     * answer, this throws, because then nobody knows what there is, and a list without it must not be written down.
     */
    private Account read(String id) throws IOException {
        String entry = text(ACCOUNT + id), lasting = text(TOKEN + id);
        Json a;
        try {
            a = Json.parse(entry);
        } catch (IOException e) {
            // Nobody could see or end this permission any more.
            if (!lasting.isEmpty()) safe.put(TOKEN + id, null);
            return null;
        }
        Service s = Service.of(a.text("service"));
        if (s == null) return null;
        Account one = new Account(this, http, spool, id, s, new Client(a.text("client"), a.text("secret")), a.text("host"), a.text("who"), a.text("label"),
                a.text("name"), lasting);
        for (Json old : a.at("before").list()) one.before.add(old.text());
        return one;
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

    /** The same account as it is now. A screen may still have the one from before it signed in again. */
    private Account now(Account a) throws SourceException {
        Account now = of(a.id);
        if (now == null) throw new SourceException(Kind.NOT_FOUND, "“" + a.name + "” isn't signed in any more.");
        return now;
    }

    /** Also by a name that it had before, because favorites and rules still have that one. */
    Account named(String name) {
        for (Account a : all) if (a.name.equals(name)) return a;
        for (Account a : all) if (a.before.contains(name)) return a;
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

    /** Gets each account that somebody works with, often and on any thread. */
    void whenUsed(Consumer<Account> user) {
        this.user = user;
    }

    void used(Account a) {
        user.accept(a);
    }

    // What the user got from the services

    /** What was typed into the app, or "". */
    String typed(Service.Value v) throws IOException {
        return text(VALUE + v.key);
    }

    /** What was built into it, or "". */
    String built(Service.Value v) {
        String b = built.apply(v.key);
        return b == null ? "" : b.trim();
    }

    /** What was typed comes first. "" if there is neither. */
    String value(Service.Value v) throws IOException {
        String typed = typed(v);
        return typed.isEmpty() ? built(v) : typed;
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

    /** The same in words, such as "its Client ID and its Client secret", or "". */
    String lacks(Service s) throws IOException {
        StringBuilder b = new StringBuilder();
        for (Service.Value v : missing(s)) b.append(b.length() == 0 ? "its " : " and its ").append(v.label);
        return b.toString();
    }

    Client client(Service s) throws IOException {
        String none = lacks(s);
        if (!none.isEmpty()) throw new SourceException(Kind.SIGN_IN, s.name + " needs " + none + " first.");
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
        if (old != null) now.before.addAll(old.before);
        List<Account> next = new ArrayList<>(all);
        if (old == null) next.add(now);
        else next.set(next.indexOf(old), now);
        safe.put(TOKEN + id, lasting);
        store(now);
        become(next);
        changed();
        return now;
    }

    /** "Google Drive", and "Google Drive 2" for a second account. Never a name that another one had before. */
    private String free(String name) {
        for (int n = 1; ; n++) {
            String one = n == 1 ? name : name + " " + n;
            if (named(one) == null) return one;
        }
    }

    private void store(Account a) throws IOException {
        safe.put(ACCOUNT + a.id, Json.write(Json.of("service", a.service.id, "name", a.name, "before", a.before, "label", a.label, "who", a.who,
                "host", a.host, "client", a.client.id, "secret", a.client.secret)));
    }

    /** These are the accounts from now on. If that can't be written down, it stays as it was. */
    private void become(List<Account> next) throws IOException {
        StringBuilder b = new StringBuilder();
        for (Account a : next) b.append(b.length() == 0 ? "" : " ").append(a.id);
        safe.put(LIST, b.length() == 0 ? null : b.toString());
        all = next;
    }

    /** Why an account can't have this name, or null. */
    SourceException refuses(Account a, String name) {
        if (!FilePath.isName(name)) return new SourceException(Kind.BAD_NAME, "“" + name + "” can't be a name.");
        Account there = named(name);
        return there == null || there.id.equals(a.id) || !there.name.equals(name) ? null : new SourceException(Kind.EXISTS, "“" + name + "” is there already.");
    }

    void rename(Account shown, String name) throws IOException {
        Account other;
        synchronized (this) {
            Account a = now(shown);
            SourceException no = refuses(a, name);
            if (no != null) throw no;
            if (a.name.equals(name)) return;
            other = named(name);
            if (other == a) other = null;
            if (other != null) {
                other.before.remove(name);
                store(other);
            }
            String old = a.name;
            a.before.remove(name);
            a.before.add(old);
            a.name = name;
            try {
                store(a);
            } catch (IOException e) {
                a.name = old;
                a.before.remove(old);
                throw e;
            }
        }
        // Until now, this name led to the other account. A rule must not take its files from this one instead.
        if (other != null) Events.forget(CloudSource.ID, "/" + name);
        changed();
    }

    /**
     * Forgets an account on this device. True if the service has also taken back the permission. Otherwise the user
     * can do that on the service's website.
     */
    boolean signOut(Account shown, Stop stop) throws IOException {
        Account a = now(shown);
        boolean revoked = false;
        try {
            revoked = a.signedIn() && a.branch.remote.revoke(a.lasting(), stop);
        } catch (SourceException e) {
            // Without a connection, or if the permission has ended already, it is still forgotten here.
        }
        synchronized (this) {
            // Somebody has signed in again or out in the meantime, and that counts.
            if (of(a.id) != a) throw new StoppedException();
            List<Account> next = new ArrayList<>(all);
            next.remove(a);
            become(next);
            safe.put(TOKEN + a.id, null);
            safe.put(ACCOUNT + a.id, null);
        }
        Events.forget(CloudSource.ID, "/" + a.name);
        for (String old : a.before) Events.forget(CloudSource.ID, "/" + old);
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
