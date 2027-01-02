package dev.thorfiles.cloud;

import dev.thorfiles.fs.SourceException;

import java.io.File;
import java.io.IOException;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/** One account at a service, which shows as a folder at the top of {@link CloudSource}. */
public final class Account implements Token.Keeper {
    /** Stays the same for as long as the account is there. */
    public final String id;
    final Service service;
    /** What it signed in with, because the user may have another client ID by now and this one still works. */
    final Client client;
    /** pCloud: the server that has the account. */
    final String host;
    /** The service's own ID for it. */
    final String who;
    /** What the service calls it, normally an email address. */
    final String label;
    final Branch branch;
    private final Accounts all;
    /** The name of its folder. */
    volatile String name;
    /** The names that it had before this one. */
    final List<String> before = new CopyOnWriteArrayList<>();
    private volatile String lasting;

    Account(Accounts all, Http http, File spool, String id, Service service, Client client, String host, String who, String label, String name, String lasting) {
        this.all = all;
        this.id = id;
        this.service = service;
        this.client = client;
        this.host = host;
        this.who = who;
        this.label = label;
        this.name = name;
        this.lasting = lasting;
        branch = new Branch(service.remote(new Api(service, http, new Token(service, client, http, lasting, this)), host), CloudSource.ID + "-" + id, spool);
    }

    /** False: the user has to sign in again before anything works. */
    public boolean signedIn() {
        return !lasting.isEmpty();
    }

    String lasting() {
        return lasting;
    }

    @Override
    public void renewed(String now) throws IOException {
        all.token(this, now);
        lasting = now;
    }

    @Override
    public void ended() {
        lasting = "";
        all.ended(this);
    }

    @Override
    public SourceException who(SourceException why) {
        return new SignInException(this, why);
    }
}
