package dev.thorfiles.net;

import static dev.thorfiles.Check.fails;
import static dev.thorfiles.Check.same;
import static dev.thorfiles.Check.that;

import dev.thorfiles.Test;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.SourceContract;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.SourceException.Kind;
import dev.thorfiles.fs.Stop;
import java.util.Map;
import java.util.Set;

/** SMB against Samba, which speaks a different version of it on each port. */
public final class SmbServersTest {
    private static final String BAD = "\\:*?\"<>|";

    private static Server server(int port) {
        return Servers.server(Server.Kind.SMB, port, Server.Safety.TLS);
    }

    private static SmbSource source(Server server) {
        return new SmbSource(server, Servers.SECRETS);
    }

    private static void all(int port, String share) throws Exception {
        if (!Servers.there(port)) return;
        Server server = server(port);
        NetContract.Limits limits = NetContract.Limits.names(BAD, BAD).goesOn();
        try (Proxy proxy = new Proxy(Servers.HOST, port, false)) {
            NetContract.all(through -> source(Servers.through(server, through)), proxy, share, limits);
        }
        try (SmbSource s = source(server)) {
            if (share.equals("/Files")) NetContract.files(s, share, limits);
            s.stat(share, Stop.NEVER);
            same(1, s.connections(), "one connection for everything");
        }
    }

    @Test(seconds = 900)
    public void encrypted() throws Exception {
        all(4445, "/Files");
    }

    @Test(seconds = 900)
    public void encryptionRequired() throws Exception {
        all(4446, "/Photos of Ä & B");
    }

    @Test(seconds = 900)
    public void smb2WithoutEncryption() throws Exception {
        all(4448, "/Files");
    }

    @Test(seconds = 900)
    public void smb302() throws Exception {
        all(4449, "/Files");
    }

    @Test
    public void shares() throws Exception {
        if (!Servers.there(4445)) return;
        try (SmbSource s = source(server(4445))) {
            Map<String, FileItem> all = SourceContract.list(s, "/");
            same(Set.of("Files", "Photos of Ä & B", "Read only", "Open"), all.keySet(), "the shares");
            that(all.values().stream().allMatch(i -> i.folder), "they are folders");
            that(s.stat("/", Stop.NEVER).folder, "the top");
            that(s.stat("/Files", Stop.NEVER).folder, "a share");
            same(null, s.stat("/No such share", Stop.NEVER), "a share that isn't there");
            that(s.stat("/Hidden$", Stop.NEVER).folder, "a hidden share");
            fails(Kind.NOT_FOUND, () -> SourceContract.list(s, "/No such share"));
            fails(Kind.NOT_FOUND, () -> SourceContract.list(s, "/Files/random.bin"));
            same("/Files", s.volume("/Files/a/b"), "a volume");
            same("/Files", s.volume("/Files"), "a volume");
            fails(Kind.UNSUPPORTED, () -> s.makeFolder("/New", Stop.NEVER));
            fails(Kind.UNSUPPORTED, () -> s.write("/new.txt", 1, false, Stop.NEVER).close());
            fails(Kind.UNSUPPORTED, () -> s.delete("/Files", Stop.NEVER));
            fails(Kind.UNSUPPORTED, () -> s.move("/Files", "/Files2", Stop.NEVER));
            fails(Kind.UNSUPPORTED, () -> s.move("/Files/random.bin", "/Photos of Ä & B/random.bin", Stop.NEVER));
            fails(Kind.UNSUPPORTED, () -> s.open("/Files", Stop.NEVER).close());
            fails(Kind.DENIED, () -> s.makeFolder("/Read only/new", Stop.NEVER));
            fails(Kind.DENIED, () -> s.write("/Read only/new.txt", 1, false, Stop.NEVER).close());
            fails(Kind.DENIED, () -> s.delete("/Read only/random.bin", Stop.NEVER));
            that(s.space("/Files", Stop.NEVER).total > 0, "the size of the disk");
            same(null, s.space("/", Stop.NEVER), "the top has no disk of its own");
            for (String bad : new String[] {"/Files/a:b", "/Files/ ", "/Files/a\\b", "/Files/what?", "/Files/\ud800", "/a:b/c"}) {
                fails(Kind.BAD_NAME, () -> s.stat(bad, Stop.NEVER));
            }
            for (String bad : new String[] {"/Files/dot.", "/Files/space "}) {
                fails(Kind.BAD_NAME, () -> s.makeFolder(bad, Stop.NEVER));
                fails(Kind.BAD_NAME, () -> s.write(bad, 1, false, Stop.NEVER).close());
            }
            NetContract.links(s, "/Files", NetContract.Limits.names(BAD, BAD));
        }
    }

    @Test
    public void aGuest() throws Exception {
        if (!Servers.there(4445)) return;
        Server server = server(4445);
        server.user = "";
        for (int port : new int[] {4445, 4448, 4449}) {
            server.port = port;
            try (SmbSource s = new SmbSource(server, Servers.secrets(null, null, null))) {
                that(SourceContract.list(s, "/").containsKey("Open"), "a guest sees the shares");
                that(SourceContract.list(s, "/Open").size() > 0, "the open share");
                fails(Kind.DENIED, () -> SourceContract.list(s, "/Files"));
            }
        }
        server.port = 4446;
        try (SmbSource s = new SmbSource(server, Servers.secrets(null, null, null))) {
            Question q = Servers.asks(Question.Ask.SETTINGS, () -> SourceContract.list(s, "/"));
            that(q.getMessage().contains("user name"), q.getMessage());
        }
        // A guest has no key, so nothing can be encrypted.
        server.port = 4445;
        server.encrypt = true;
        try (SmbSource s = new SmbSource(server, Servers.secrets(null, null, null))) {
            Servers.asks(Question.Ask.SETTINGS, () -> SourceContract.list(s, "/"));
            same(0, s.connections(), "nothing stays open");
        }
    }

    @Test
    public void wrongPasswordAndNobodyThere() throws Exception {
        if (!Servers.there(4445)) return;
        Server server = server(4445);
        try (SmbSource s = new SmbSource(server, Servers.secrets(null, null, null))) {
            Servers.asks(Question.Ask.PASSWORD, () -> s.stat("/Files", Stop.NEVER));
        }
        try (SmbSource s = new SmbSource(server, Servers.secrets("not this one", null, null))) {
            Question q = Servers.asks(Question.Ask.PASSWORD, () -> s.stat("/Files", Stop.NEVER));
            that(!q.getMessage().contains("not this one") && q.getCause() == null, "no password in the message");
        }
        // Samba takes an unknown name for a guest.
        server.user = "nobody here";
        try (SmbSource s = source(server)) {
            Servers.asks(Question.Ask.PASSWORD, () -> s.stat("/Files", Stop.NEVER));
        }
        server.user = "WORKGROUP\\tester";
        try (SmbSource s = source(server)) {
            that(s.stat("/Files", Stop.NEVER).folder, "a name with its domain");
        }
        try (SmbSource s = source(server(9))) {
            fails(Kind.OFFLINE, () -> s.stat("/Files", Stop.NEVER));
        }
        for (int port : new int[] {8081, 2121, 2222}) {
            try (SmbSource s = source(server(port))) {
                fails(SourceException.class, () -> s.stat("/Files", Stop.NEVER));
            }
        }
    }

    @Test
    public void smb1StaysOut() throws Exception {
        if (!Servers.there(4447)) return;
        try (SmbSource s = source(server(4447))) {
            SourceException e = fails(Kind.UNSUPPORTED, () -> s.stat("/Files", Stop.NEVER));
            that(e.getMessage().contains("SMB 1"), e.getMessage());
        }
    }

    @Test
    public void onlyWithEncryption() throws Exception {
        if (!Servers.there(4448)) return;
        Server server = server(4448);
        server.encrypt = true;
        boolean[] asked = {false};
        try (SmbSource s = source(server)) {
            Servers.asks(Question.Ask.SETTINGS, () -> s.stat("/Files", Stop.NEVER));
        }
        Server good = server(4445);
        good.encrypt = true;
        try (SmbSource s = source(good)) {
            that(s.stat("/Files", Stop.NEVER).folder, "a server that can");
        }
    }

    @Test(seconds = 120)
    public void copiesInsideTheServer() throws Exception {
        if (!Servers.there(4445)) return;
        try (SmbSource s = source(server(4445))) {
            String from = "/Files/random.bin";
            for (String folder : new String[] {"/Files", "/Photos of Ä & B"}) {
                String to = folder + "/copy inside " + System.nanoTime() + ".bin";
                that(s.copyInside(from, to, Stop.NEVER), "copied to " + folder);
                FileItem a = s.stat(from, Stop.NEVER), b = s.stat(to, Stop.NEVER);
                same(a.size, b.size, "its size");
                that(Math.abs(a.modified - b.modified) < 2, "its time");
                same(SourceContract.read(s, from), SourceContract.read(s, to), "its content");
                fails(Kind.EXISTS, () -> s.copyInside(from, to, Stop.NEVER));
                s.delete(to, Stop.NEVER);
                fails(Kind.NOT_FOUND, () -> s.copyInside(from, folder + "/no folder here/x", Stop.NEVER));
                fails(Kind.NOT_FOUND, () -> s.copyInside("/Files/nothing here", to, Stop.NEVER));
            }
            same(false, s.copyInside("/Files", "/Photos of Ä & B/Files", Stop.NEVER), "a share");
        }
    }
}
