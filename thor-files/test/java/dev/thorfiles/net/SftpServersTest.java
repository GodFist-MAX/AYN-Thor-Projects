package dev.thorfiles.net;

import static dev.thorfiles.Check.fails;
import static dev.thorfiles.Check.same;
import static dev.thorfiles.Check.that;

import dev.thorfiles.Test;
import dev.thorfiles.fs.Can;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FileSink;
import dev.thorfiles.fs.SourceContract;
import dev.thorfiles.fs.SourceException.Kind;
import dev.thorfiles.fs.Stop;
import java.io.IOException;
import java.util.Base64;
import java.util.Map;

/** SFTP against OpenSSH, ProFTPD and rclone: passwords, keys, the server's own key, and files. */
public final class SftpServersTest {
    private static Server server(int port) {
        return Servers.server(Server.Kind.SFTP, port, Server.Safety.TLS);
    }

    private static SftpSource source(Server server) {
        return new SftpSource(server, Servers.SECRETS);
    }

    /** Says yes to the server's key, as a user would after a look at it. */
    private static Server trusted(int port) {
        Server server = server(port);
        try (SftpSource s = source(server)) {
            Question q = Servers.asks(Question.Ask.NEW_KEY, () -> s.stat("/", Stop.NEVER));
            that(q.fingerprint.matches("SHA256:[A-Za-z0-9+/]{43}"), "the fingerprint: " + q.fingerprint);
            q.accept(server);
        }
        return server;
    }

    private static void all(int port, String root, NetContract.Limits limits) throws Exception {
        if (!Servers.there(port)) return;
        Server server = trusted(port);
        try (Proxy proxy = new Proxy(Servers.HOST, port, false)) {
            NetContract.all(through -> source(Servers.through(server, through)), proxy, root, limits);
        }
        try (SftpSource s = source(server)) {
            NetContract.files(s, root, limits);
            same(1, SourceContract.read(s, root + "/latin-\udce4.txt").length, "a name that isn't UTF-8");
            same(1, s.connections(), "one connection for everything");
        }
    }

    @Test(seconds = 900)
    public void openssh() throws Exception {
        if (!Servers.there(2222)) return;
        all(2222, "/data", NetContract.Limits.names("", "").goesOn());
        try (SftpSource s = source(trusted(2222))) {
            NetContract.links(s, "/data", NetContract.Limits.names("", ""));
            same("/data", s.home(Stop.NEVER), "home");
            fails(Kind.DENIED, () -> s.makeFolder("/etc/new", Stop.NEVER));
            fails(Kind.DENIED, () -> s.write("/etc/new.txt", 1, false, Stop.NEVER).close());
            fails(Kind.DENIED, () -> SourceContract.read(s, "/etc/shadow"));
            fails(Kind.UNSUPPORTED, () -> s.open("/dev/zero", Stop.NEVER).close());
            fails(Kind.UNSUPPORTED, () -> s.open("/data", Stop.NEVER).close());
        }
    }

    /** This one asks for the password in a dialog, and both sides change their keys every 3 MB. */
    @Test(seconds = 900)
    public void opensshWithADialog() throws Exception {
        all(2223, "/data", NetContract.Limits.names("", "").goesOn());
    }

    @Test(seconds = 900)
    public void proftpd() throws Exception {
        all(2134, "", NetContract.Limits.names("", "").goesOn());
    }

    @Test(seconds = 900)
    public void rclone() throws Exception {
        all(2225, "", NetContract.Limits.names("", ""));
    }

    /** All kinds of files with a key in them, and a server that takes nothing else. */
    @Test
    public void keys() throws Exception {
        if (!Servers.there(2224)) return;
        Server server = trusted(2224);
        that(server.hostKey.startsWith("ssh-rsa "), "the server's key is RSA");
        try (SftpSource s = source(server)) {
            Servers.asks(Question.Ask.SETTINGS, () -> s.stat("/", Stop.NEVER));
        }
        server.useKey = true;
        try (SftpSource files = source(trusted(2222))) {
            for (String name : new String[] {"ed25519", "ed25519-password", "rsa-pem", "rsa-password", "ecdsa", "putty.ppk"}) {
                byte[] key = SourceContract.read(files, "/data2/keys/" + name);
                boolean locked = name.contains("password") || name.contains("putty");
                try (SftpSource s = new SftpSource(server, Servers.secrets(null, key.clone(), locked ? "green tea" : null))) {
                    that(s.stat("/data", Stop.NEVER).folder, name);
                }
                if (!locked) continue;
                try (SftpSource s = new SftpSource(server, Servers.secrets(null, key.clone(), null))) {
                    Servers.asks(Question.Ask.KEY_PASSWORD, () -> s.stat("/data", Stop.NEVER));
                }
                try (SftpSource s = new SftpSource(server, Servers.secrets(null, key.clone(), "black tea"))) {
                    Question q = Servers.asks(Question.Ask.KEY_PASSWORD, () -> s.stat("/data", Stop.NEVER));
                    that(!q.getMessage().contains("black"), "no password in the message");
                }
            }
            byte[] stranger = SourceContract.read(files, "/data2/keys/stranger");
            try (SftpSource s = new SftpSource(server, Servers.secrets(null, stranger, null))) {
                Question q = Servers.asks(Question.Ask.SETTINGS, () -> s.stat("/data", Stop.NEVER));
                that(q.getMessage().contains("key"), q.getMessage());
            }
        }
        try (SftpSource s = new SftpSource(server, Servers.secrets(null, "This is a text.".getBytes(), null))) {
            Servers.asks(Question.Ask.SETTINGS, () -> s.stat("/data", Stop.NEVER));
        }
        try (SftpSource s = new SftpSource(server, Servers.secrets(null, null, null))) {
            Servers.asks(Question.Ask.SETTINGS, () -> s.stat("/data", Stop.NEVER));
        }
    }

    /** Neither a password nor a user name goes out before the yes, and a changed key ends it. */
    @Test
    public void theServersKey() throws Exception {
        if (!Servers.there(2222)) return;
        Server server = server(2222);
        // No password is asked for before the key is checked.
        try (SftpSource s = new SftpSource(server, Servers.secrets(null, null, null))) {
            Servers.asks(Question.Ask.NEW_KEY, () -> s.stat("/", Stop.NEVER)).accept(server);
        }
        try (SftpSource s = new SftpSource(server, Servers.secrets(null, null, null))) {
            Servers.asks(Question.Ask.PASSWORD, () -> s.stat("/", Stop.NEVER));
        }
        String first = server.hostKey;
        // The same address with another computer behind it.
        for (int other : new int[] {2223, 2224}) {
            Server changed = server.copy();
            changed.port = other;
            boolean[] asked = {false};
            Secrets watched = new Secrets() {
                @Override
                public char[] password(Server s) {
                    asked[0] = true;
                    return Servers.PASSWORD.toCharArray();
                }

                @Override
                public byte[] key(Server s) {
                    return null;
                }

                @Override
                public char[] keyPassword(Server s) {
                    return null;
                }
            };
            try (SftpSource s = new SftpSource(changed, watched)) {
                Question q = Servers.asks(Question.Ask.CHANGED_KEY, () -> s.stat("/", Stop.NEVER));
                that(!q.fingerprint.equals(q.before) && q.before.startsWith("SHA256:"), "both fingerprints");
                same(Ssh.fingerprint(Base64.getDecoder().decode(first.split(" ")[1])), q.before, "the old one");
                same(0, s.connections(), "nothing stays open");
                q.accept(changed);
            }
            that(!changed.hostKey.equals(first), "the new key is saved after a yes");
            try (SftpSource s = source(changed)) {
                if (other == 2223) that(s.stat("/data", Stop.NEVER).folder, "it works after the yes");
            }
        }
        // A server with several keys shows the one that is known, also when another one would be its first choice.
        Server rsa = server.copy();
        rsa.hostKey = trusted(2224).hostKey;
        try (SftpSource s = source(rsa)) {
            that(s.stat("/data", Stop.NEVER).folder, "the RSA key of the same server");
        }
    }

    @Test
    public void wrongPasswordAndNobodyThere() throws Exception {
        if (!Servers.there(2222)) return;
        for (int port : new int[] {2222, 2223}) {
            try (SftpSource s = new SftpSource(trusted(port), Servers.secrets("not this one", null, null))) {
                Question q = Servers.asks(Question.Ask.PASSWORD, () -> s.stat("/", Stop.NEVER));
                that(!q.getMessage().contains("not this one"), "no password in the message");
                that(q.getCause() == null || !String.valueOf(q.getCause()).contains("not this one"), "nor in its cause");
            }
        }
        Server nobody = server(9);
        try (SftpSource s = source(nobody)) {
            fails(Kind.OFFLINE, () -> s.stat("/", Stop.NEVER));
        }
        Server web = server(8081);
        try (SftpSource s = source(web)) {
            fails(Kind.UNSUPPORTED, () -> s.stat("/", Stop.NEVER));
        }
        Server noUser = server(2222);
        noUser.user = "";
        try (SftpSource s = source(noUser)) {
            Servers.asks(Question.Ask.SETTINGS, () -> s.stat("/", Stop.NEVER));
        }
    }

    @Test(seconds = 120)
    public void copiesInsideTheServer() throws Exception {
        if (!Servers.there(2222)) return;
        try (SftpSource s = source(trusted(2222))) {
            that(s.can().contains(Can.COPY_INSIDE), "can copy inside");
            String from = "/data/random.bin", to = "/data/copy inside " + System.nanoTime() + ".bin";
            that(s.copyInside(from, to, Stop.NEVER), "copied");
            FileItem a = s.stat(from, Stop.NEVER), b = s.stat(to, Stop.NEVER);
            same(a.size, b.size, "its size");
            same(a.modified, b.modified, "its time");
            same(SourceContract.read(s, from), SourceContract.read(s, to), "its content");
            fails(Kind.EXISTS, () -> s.copyInside(from, to, Stop.NEVER));
            s.delete(to, Stop.NEVER);
            fails(Kind.NOT_FOUND, () -> s.copyInside(from, "/data/no folder here/x", Stop.NEVER));
            fails(Kind.NOT_FOUND, () -> s.copyInside("/data/nothing here", to, Stop.NEVER));
        }
    }

    /** A script stays one that can be run, after an editor has saved it. */
    @Test
    public void aReplacedFileKeepsItsPermissions() throws Exception {
        if (!Servers.there(2222)) return;
        try (SftpSource s = source(trusted(2222))) {
            String path = "/data/script " + System.nanoTime() + ".sh";
            write(s, path, "one", false);
            s.mode(path, 0750);
            write(s, path, "two", true);
            same("two", new String(SourceContract.read(s, path)), "the new text");
            same(0750, s.mode(path), "the permissions");
            s.delete(path, Stop.NEVER);
        }
    }

    private static void write(SftpSource s, String path, String text, boolean replace) throws IOException {
        try (FileSink out = s.write(path, -1, replace, Stop.NEVER)) {
            out.write(text.getBytes());
            out.commit();
        }
    }

    @Test
    public void aBigFolder() throws Exception {
        if (!Servers.there(2222)) return;
        try (SftpSource s = source(trusted(2222))) {
            Map<String, FileItem> all = SourceContract.list(s, "/usr/lib/x86_64-linux-gnu");
            that(all.size() > 300, "files in a big folder: " + all.size());
        }
    }
}
