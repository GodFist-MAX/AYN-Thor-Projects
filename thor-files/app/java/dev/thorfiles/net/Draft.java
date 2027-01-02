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

    /** Takes an address apart that names its own kind of server, as soon as somebody pastes one. True if that changed the kind. */
    boolean adapt() {
        if (!isNew || !address.contains("://") && !address.startsWith("\\\\")) return false;
        try {
            Server.Kind now = Address.read(address).kind;
            if (now == null || now == kind) return false;
            kind = now;
            return true;
        } catch (Address.Broken e) {
            return false; // It may not be complete yet.
        }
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
        if (a.kind != null && a.kind != kind) {
            if (!isNew) throw new Wrong(Field.ADDRESS, "This is the address of another kind of server. Add it as a new one.");
            kind = a.kind;
        }
        Server s = server != null && server.kind == kind ? server.copy() : Server.create(kind);
        s.host = a.host;
        try {
            s.port = a.port != 0 || kind == Server.Kind.WEBDAV ? a.port : Address.port(port);
        } catch (Address.Broken e) {
            throw new Wrong(Field.PORT, e.getMessage());
        }
        s.safety = kind == Server.Kind.SMB || kind == Server.Kind.SFTP ? Server.Safety.TLS : a.safety != null ? a.safety : safety;
        if (kind == Server.Kind.WEBDAV && s.safety == Server.Safety.TLS_AT_ONCE) s.safety = Server.Safety.TLS;
        s.user = user.trim().isEmpty() ? a.user.trim() : user.trim();
        s.domain = kind == Server.Kind.SMB ? domain.trim().isEmpty() ? a.domain : domain.trim() : "";
        s.charset = kind == Server.Kind.FTP ? charset : "";
        s.encrypt = kind == Server.Kind.SMB && encrypt;
        s.useKey = kind == Server.Kind.SFTP && useKey;
        s.name = name.trim();
        s.base = kind != Server.Kind.WEBDAV || a.path.isEmpty() ? "/" : a.path;
        s.start = start(!folder.trim().isEmpty() || kind == Server.Kind.WEBDAV || a.path.equals("/") ? folder.trim() : a.path);
        if (kind == Server.Kind.SFTP && s.user.isEmpty()) throw new Wrong(Field.USER, "SFTP needs a user name.");

        // What the user said yes to was about this one server and this way to reach it.
        boolean same = server != null && server.kind == kind && server.host.equalsIgnoreCase(s.host) && server.realPort() == s.realPort();
        if (!same || forget) s.hostKey = s.certificate = "";
        if (!same || server.safety != s.safety) s.plainAccepted = false;
        forget = false;
        password = a.password;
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
