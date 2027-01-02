package dev.thorfiles.net;

import static dev.thorfiles.Check.fails;
import static dev.thorfiles.Check.same;
import static dev.thorfiles.Check.that;

import dev.thorfiles.Test;

/** What people type as an address, and what becomes of it in the form. */
public final class DraftTest {
    private static void address(String text, Object kind, Object safety, String user, String host, int port, String path) throws Exception {
        Address a = Address.read(text);
        same(kind, a.kind, text + ": the kind");
        same(safety, a.safety, text + ": the protection");
        same(user, a.user, text + ": the user");
        same(host, a.host, text + ": the host");
        same(port, a.port, text + ": the port");
        same(path, a.path, text + ": the path");
    }

    @Test
    public void plainAddresses() throws Exception {
        address("nas", null, null, "", "nas", 0, "");
        address("  nas.local ", null, null, "", "nas.local", 0, "");
        address("192.168.1.20:2222", null, null, "", "192.168.1.20", 2222, "");
        address("nas.local/My Files/50%25", null, null, "", "nas.local", 0, "/My Files/50%25");
        address("anna@nas.local:/home/anna", null, null, "anna", "nas.local", 0, "/home/anna");
        address("fe80::1", null, null, "", "fe80::1", 0, "");
        address("[2001:db8::5]:990/in", null, null, "", "2001:db8::5", 990, "/in");
        address("büro-nas", null, null, "", "büro-nas", 0, "");
        address("//nas/Media", null, null, "", "nas", 0, "/Media");
    }

    @Test
    public void wholeAddresses() throws Exception {
        address("smb://nas.local/Media/Films%20A", Server.Kind.SMB, null, "", "nas.local", 0, "/Media/Films A");
        address("\\\\NAS\\Media\\50%25", Server.Kind.SMB, null, "", "NAS", 0, "/Media/50%25");
        address("FTP://ftp.example.com", Server.Kind.FTP, null, "", "ftp.example.com", 0, "");
        address("ftps://example.com:990/", Server.Kind.FTP, Server.Safety.TLS_AT_ONCE, "", "example.com", 990, "/");
        address("ftpes://example.com", Server.Kind.FTP, Server.Safety.TLS, "", "example.com", 0, "");
        address("sftp://anna%40home@nas:2222/~", Server.Kind.SFTP, null, "anna@home", "nas", 2222, "/~");
        address("ssh://nas", Server.Kind.SFTP, null, "", "nas", 0, "");
        address("http://nas:5005/dav", Server.Kind.WEBDAV, Server.Safety.NONE, "", "nas", 5005, "/dav");
        address("davs://anna@cloud.example.com/remote.php/dav/files/anna%20b/?x=1#top", Server.Kind.WEBDAV, Server.Safety.TLS, "anna",
            "cloud.example.com", 0, "/remote.php/dav/files/anna%20b/");
        address("https://cloud.example.com?x/y", Server.Kind.WEBDAV, Server.Safety.TLS, "", "cloud.example.com", 0, "");

        Address a = Address.read("smb://HOME;anna:b%2Fc:d@nas/x");
        same("HOME", a.domain);
        same("anna", a.user);
        same("b/c:d", new String(a.password));
    }

    @Test
    public void brokenAddresses() {
        for (String s : new String[] {"", "  ", "smb://", "nas:abc", "nas:0", "nas:65536", "nas:999999999999", "my nas", "[fe80::1", "[::1]x",
                "nfs://nas", "://nas", "sftp:///home", "a<b", "@", "x:y:z@"}) {
            try {
                Address.read(s);
            } catch (Address.Broken e) {
                continue;
            }
            that(false, "“" + s + "” is no address");
        }
    }

    @Test
    public void everythingFindsItsPlace() throws Exception {
        Draft d = new Draft(Server.Kind.SMB);
        d.address = "sftp://anna:secret@nas.local:2222/srv/films";
        that(d.adapt() && d.kind == Server.Kind.SFTP, "The address says what it is");
        same("nas.local 2222 anna /srv/films", d.address + " " + d.port + " " + d.user + " " + d.folder, "And everything goes into its field at once");
        that(!d.adapt(), "Only once");
        Server s = d.finish();
        that(s.id.startsWith("sftp-"), "The id says it too: " + s.id);
        same("nas.local", s.host);
        same(2222, s.port);
        same("anna", s.user);
        same("/srv/films", s.start);
        same("secret", new String(d.password));
        same("nas.local", d.address, "The form shows only the host");
        same("2222", d.port);
        same("anna", d.user);
        same("/srv/films", d.folder);
        that(!s.write().contains("secret"), "The password isn't written down");
        s = d.finish();
        same(2222, s.port, "Once more changes nothing");
        same("/srv/films", s.start);
        d.port = "";
        same(0, d.finish().port);
        d.port = "70000";
        same(Draft.Field.PORT, fails(Draft.Wrong.class, d::finish).field);
        d.port = "";
        d.folder = "/a/../../b";
        same(Draft.Field.FOLDER, fails(Draft.Wrong.class, d::finish).field);
        d.folder = "";
        d.user = " ";
        same(Draft.Field.USER, fails(Draft.Wrong.class, d::finish).field);
        d.address = "nas local";
        same(Draft.Field.ADDRESS, fails(Draft.Wrong.class, d::finish).field);
    }

    @Test
    public void whatWasTypedLastCounts() throws Exception {
        Draft d = new Draft(Server.Kind.FTP);
        d.safety = Server.Safety.NONE;
        d.user = "bob";
        d.folder = "/music";
        d.address = "smb://HOME;anna@nas.local";
        that(d.heed(), "Another kind of server");
        same("SMB smb://HOME;anna@nas.local bob", d.kind + " " + d.address + " " + d.user, "While somebody types, the address stays whole");
        that(!d.heed(), "Only once");
        that(d.adapt(), "The user is done");
        same("nas.local anna HOME /music", d.address + " " + d.user + " " + d.domain + " " + d.folder);
        that(!d.adapt(), "Only once");
        d.address = "ftp://";
        that(!d.heed() && !d.adapt(), "Half an address says nothing yet");
        same("SMB ftp://", d.kind + " " + d.address);
        d.address = "ftp://nas.local";
        that(d.heed(), "Yet another kind");
        same(Server.Safety.NONE, d.finish().safety);
        d.address = "bob@nas.local:2121/in";
        that(!d.heed(), "No kind in it");
        that(d.adapt(), "But more than a computer");
        same("nas.local 2121 bob /in", d.address + " " + d.port + " " + d.user + " " + d.folder);

        d = new Draft(Server.Kind.FTP);
        d.safety = Server.Safety.NONE;
        d.kind = Server.Kind.WEBDAV;
        d.address = "https://anna:secret@cloud.example.com/dav/";
        that(d.adapt(), "The name goes into its field");
        same("https://cloud.example.com/dav/ anna", d.address + " " + d.user);
        same("secret", new String(d.password));
        that(!d.adapt(), "A web address stays as it is");
        d.finish();
        same("secret", new String(d.password), "Until somebody takes it");
        d.address = "cloud.example.com";
        same(Server.Safety.TLS, d.finish().safety, "What was chosen for FTP doesn't count here");

        Server saved = Server.create(Server.Kind.SFTP);
        saved.host = "nas.local";
        saved.user = "anna";
        d = new Draft(saved);
        d.address = "ftp://nas.local";
        that(!d.heed() && !d.adapt(), "A saved server stays what it is");
        d.address = "sftp://bob@nas.local:2222";
        that(d.adapt(), "The same kind");
        same("nas.local 2222 bob", d.address + " " + d.port + " " + d.user);
    }

    @Test
    public void webAddresses() throws Exception {
        Draft d = new Draft(Server.Kind.WEBDAV);
        d.address = "cloud.example.com/remote.php/dav/files/anna";
        Server s = d.finish();
        same(Server.Safety.TLS, s.safety, "Encrypted, unless somebody says otherwise");
        same("/remote.php/dav/files/anna", s.base);
        same("", s.start);
        same("https://cloud.example.com/remote.php/dav/files/anna", d.address);
        d.address = "http://nas:5005";
        s = d.finish();
        same(Server.Safety.NONE, s.safety);
        same(5005, s.realPort());
        same("http://nas:5005", d.address);
        d.address = "https://nas";
        same(443, d.finish().realPort());
        same("https://nas", new Draft(d.server()).address);
        d.address = "[2001:db8::5]:81/x";
        same("https://[2001:db8::5]:81/x", new Draft(d.finish()).address);
    }

    @Test
    public void whatNobodyAskedForGoesAway() throws Exception {
        Draft d = new Draft(Server.Kind.FTP);
        d.address = "nas";
        d.safety = Server.Safety.NONE;
        d.charset = "windows-1252";
        d.encrypt = d.useKey = true;
        d.domain = "HOME";
        Server s = d.finish();
        that(!s.encrypt && !s.useKey && s.domain.isEmpty() && s.safety == Server.Safety.NONE && s.charset.equals("windows-1252"), "Only what FTP has: " + s.write());
        String first = s.id;
        same(first, d.finish().id, "It stays the same server");
        d.kind = Server.Kind.SMB;
        d.encrypt = d.useKey = true;
        d.domain = "HOME";
        s = d.finish();
        that(s.id.startsWith("smb-") && !s.useKey && s.charset.isEmpty() && s.encrypt && s.domain.equals("HOME"), "Another kind is another server: " + s.write());
    }

    @Test
    public void aYesIsForOneServer() throws Exception {
        Server saved = Server.create(Server.Kind.FTP);
        saved.host = "nas";
        saved.user = "anna";
        saved.safety = Server.Safety.NONE;
        saved.plainAccepted = true;
        saved.certificate = "AB";
        saved.hostKey = "ssh-ed25519 AAAA";
        Draft d = new Draft(saved);
        d.name = "Cellar";
        Server s = d.finish();
        that(s.plainAccepted && s.certificate.equals("AB") && !s.hostKey.isEmpty() && s.id.equals(saved.id), "Another name changes nothing else");
        d.safety = Server.Safety.TLS;
        s = d.finish();
        that(!s.plainAccepted && s.certificate.equals("AB"), "Protected now, so the old yes doesn't count any more");
        d.port = "2121";
        s = d.finish();
        that(s.certificate.isEmpty() && s.hostKey.isEmpty(), "Another port can be another server");

        d = new Draft(saved);
        d.address = "nas2";
        s = d.finish();
        that(!s.plainAccepted && s.certificate.isEmpty() && s.hostKey.isEmpty() && s.user.equals("anna"), "Another host is another server");

        d = new Draft(saved);
        d.forget = true;
        s = d.finish();
        that(s.plainAccepted && s.certificate.isEmpty() && s.hostKey.isEmpty() && !d.forget, "Forgotten when asked");

        d = new Draft(saved);
        d.address = "sftp://nas";
        that(!d.adapt(), "A saved server stays what it is");
        same(Draft.Field.ADDRESS, fails(Draft.Wrong.class, d::finish).field);
    }

    @Test
    public void savedServersComeBack() {
        Server s = Server.create(Server.Kind.WEBDAV);
        s.name = "Ünder = the\nstairs\\";
        s.host = "nas";
        s.port = 81;
        s.user = "anna=b";
        s.base = "/a b/ü";
        s.start = "/x=y";
        s.safety = Server.Safety.NONE;
        s.plainAccepted = true;
        Server t = Server.read(s.write());
        same(s.write(), t.write());
        same(s.name, t.name);
        same(s.user, t.user);
        same(s.start, t.start);
        same(null, Server.read("host=nas"), "Without a kind and an id it is none");
        same(null, Server.read("kind=NFS\nid=nfs-1"));
        same(0, Server.read("kind=FTP\nid=ftp-1\nport=99999\nsomething=new").port);
        that(!s.toString().contains("nas") && !s.toString().contains("anna"), "Logs say nothing about it");
        same("ftp-1/password", Server.read("kind=FTP\nid=ftp-1").passwordName());
    }
}
