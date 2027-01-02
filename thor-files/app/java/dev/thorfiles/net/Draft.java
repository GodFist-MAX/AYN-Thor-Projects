package dev.thorfiles.net;

import dev.thorfiles.fs.FilePath;

/** A server while somebody fills in its form. Every field has the text as it was typed. */
final class Draft {
    enum Field { ADDRESS, PORT, USER, FOLDER }

    /** One sentence about one field. */
    static final class Wrong extends Exception {
        final Field field;

        Wrong(Field field, String message) {
            super(message);
            this.field = field;
        }
    }

    Server.Kind kind;
    String address = "", port = "", user = "", domain = "", folder = "", charset = "", name = "";
    Server.Safety safety = Server.Safety.TLS;
    boolean encrypt, useKey;
    /** The server's key or certificate has to be checked again. */
    boolean forget;
    /** A password that stood in the address. Whoever takes it sets this to null. */
    char[] password;
    private final boolean isNew;
    private Server server;

    Draft(Server.Kind kind) {
        this.kind = kind;
        isNew = true;
    }

    Draft(Server s) {
        kind = s.kind;
        isNew = false;
        server = s.copy();
        show(s);
    }

    boolean isNew() {
        return isNew;
    }

    /** As it was saved last. Null if it never was. */
    Server server() {
        return server;
    }

    private void show(Server s) {
        address = Address.of(s);
        port = s.port == 0 || s.kind == Server.Kind.WEBDAV ? "" : Integer.toString(s.port);
        user = s.user;
        domain = s.domain;
        folder = s.start;
        charset = s.charset;
        name = s.name;
        safety = s.safety;
        encrypt = s.encrypt;
        useKey = s.useKey;
    }

    /** Takes the kind of server and its protection from a new address that names them, as sftp://nas does. True if that changed them. */
    boolean heed() {
        Address a = read();
        if (!isNew || a == null || a.kind == null) return false;
        Server.Kind k = kind;
        Server.Safety s = safety;
        heed(a);
        return kind != k || safety != s;
    }

    private void heed(Address a) {
        if (a.kind != null) kind = a.kind;
        if (kind == Server.Kind.WEBDAV) safety = a.safety == Server.Safety.NONE ? a.safety : Server.Safety.TLS;
        else if (a.safety != null) safety = a.safety;
    }

    /**
     * Puts the parts of the address into their own fields, once the user is done with it. It was typed last, so it counts
     * more than what stood there before. True if that changed something.
     */
    boolean adapt() {
        Address a = read();
        if (a == null || !isNew && a.kind != null && a.kind != kind) return false;
        String before = typed();
        spread(a);
        return !typed().equals(before);
    }

    /** Null while it isn't complete. */
    private Address read() {
        try {
            return Address.read(address);
        } catch (Address.Broken e) {
            return null;
        }
    }

    private String typed() {
        return String.join("\n", kind.name(), safety.name(), address, port, user, domain, folder);
    }

    /** A web address keeps its port and its path. */
    private void spread(Address a) {
        heed(a);
        boolean web = kind == Server.Kind.WEBDAV;
        if (!a.user.trim().isEmpty()) user = a.user.trim();
        if (!a.domain.isEmpty()) domain = a.domain;
        if (a.password != null) password = a.password;
        if (!web && a.port != 0) port = Integer.toString(a.port);
        if (!web && a.path.length() > 1) folder = a.path;
        Server s = Server.create(kind);
        s.host = a.host;
        s.port = a.port;
        s.safety = safety;
        s.base = a.path.isEmpty() ? "/" : a.path;
        address = Address.of(s);
    }

    /**
     * The server with everything in its own place, and the fields show it that way too. It keeps its id from one time to
     * the next, unless it has become another kind of server.
     */
    Server finish() throws Wrong {
        Address a;
        try {
            a = Address.read(address);
        } catch (Address.Broken e) {
            throw new Wrong(Field.ADDRESS, e.getMessage());
        }
        if (a.kind != null && a.kind != kind && !isNew) {
            throw new Wrong(Field.ADDRESS, "This is the address of another kind of server. Add it as a new one.");
        }
        spread(a);
        Server s = server != null && server.kind == kind ? server.copy() : Server.create(kind);
        s.host = a.host;
        try {
            s.port = kind == Server.Kind.WEBDAV ? a.port : Address.port(port);
        } catch (Address.Broken e) {
            throw new Wrong(Field.PORT, e.getMessage());
        }
        s.safety = kind == Server.Kind.SMB || kind == Server.Kind.SFTP ? Server.Safety.TLS : safety;
        s.user = user.trim();
        s.domain = kind == Server.Kind.SMB ? domain.trim() : "";
        s.charset = kind == Server.Kind.FTP ? charset : "";
        s.encrypt = kind == Server.Kind.SMB && encrypt;
        s.useKey = kind == Server.Kind.SFTP && useKey;
        s.name = name.trim();
        s.base = kind != Server.Kind.WEBDAV || a.path.isEmpty() ? "/" : a.path;
        s.start = start(folder.trim());
        if (kind == Server.Kind.SFTP && s.user.isEmpty()) throw new Wrong(Field.USER, "SFTP needs a user name.");

        // What the user said yes to was about this one server and this way to reach it.
        boolean same = server != null && server.kind == kind && server.host.equalsIgnoreCase(s.host) && server.realPort() == s.realPort();
        if (!same || forget) s.hostKey = s.certificate = "";
        if (!same || server.safety != s.safety) s.plainAccepted = false;
        forget = false;
        server = s;
        show(s);
        return s.copy();
    }

    /** Takes over what the user has said yes to since then, when the app asked. */
    void accepted(Server now) {
        if (server == null || !server.id.equals(now.id)) return;
        server.hostKey = now.hostKey;
        server.certificate = now.certificate;
        server.plainAccepted = now.plainAccepted;
    }

    private String start(String folder) throws Wrong {
        if (folder.isEmpty()) return "";
        String clean = FilePath.clean(kind == Server.Kind.SMB ? folder.replace('\\', '/') : folder);
        if (clean == null) throw new Wrong(Field.FOLDER, "A folder's path can't have “..” in it.");
        return clean;
    }
}
