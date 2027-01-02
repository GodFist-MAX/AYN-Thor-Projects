package dev.thorfiles.net;

import java.io.IOException;
import java.util.Locale;

/**
 * What somebody typed or pasted as the address of a server: a name or a number, perhaps with a port and a folder, or
 * the whole address from another program, such as "smb://anna@nas.local/Media", "anna@nas.local:/home" or "\\nas\Media".
 */
final class Address {
    /** One sentence for the user. */
    static final class Broken extends Exception {
        Broken(String message) {
            super(message);
        }
    }

    /** What the address itself says about the kind of server and its protection. Null: nothing. */
    Server.Kind kind;
    Server.Safety safety;
    String host = "", user = "", domain = "";
    /** 0: none. */
    int port;
    /** Starts with "/", or is empty. */
    String path = "";
    /** Null: none. */
    char[] password;

    private Address() {
    }

    static Address read(String text) throws Broken {
        Address a = new Address();
        String s = text.trim();
        if (s.startsWith("\\\\")) {
            a.kind = Server.Kind.SMB;
            s = s.replace('\\', '/');
        }
        int scheme = s.indexOf("://");
        boolean web = scheme >= 0 && a.scheme(s.substring(0, scheme).toLowerCase(Locale.ROOT));
        if (scheme >= 0) s = s.substring(scheme + 3);
        else if (s.startsWith("//")) s = s.substring(2);

        int end = 0;
        while (end < s.length() && s.charAt(end) != '/' && !(web && (s.charAt(end) == '?' || s.charAt(end) == '#'))) end++;
        String rest = s.substring(end);
        if (web) rest = rest.replaceFirst("[?#].*", "");
        // A web address stays as it is. In the others, %XX stands for one sign, but only if it came as a whole address.
        a.path = web || scheme < 0 ? rest : Names.unescape(rest);
        a.authority(s.substring(0, end), scheme >= 0);
        return a;
    }

    /** True for web addresses. */
    private boolean scheme(String name) throws Broken {
        switch (name) {
            case "smb":
            case "cifs":
                kind = Server.Kind.SMB;
                return false;
            case "ftp":
                kind = Server.Kind.FTP;
                return false;
            case "ftps":
                kind = Server.Kind.FTP;
                safety = Server.Safety.TLS_AT_ONCE;
                return false;
            case "ftpes":
                kind = Server.Kind.FTP;
                safety = Server.Safety.TLS;
                return false;
            case "sftp":
            case "ssh":
            case "scp":
            case "fish":
                kind = Server.Kind.SFTP;
                return false;
            case "http":
            case "dav":
            case "webdav":
                kind = Server.Kind.WEBDAV;
                safety = Server.Safety.NONE;
                return true;
            case "https":
            case "davs":
            case "webdavs":
                kind = Server.Kind.WEBDAV;
                safety = Server.Safety.TLS;
                return true;
            default:
                throw new Broken("This app can't use addresses that start with “" + name + "://”.");
        }
    }

    private void authority(String s, boolean whole) throws Broken {
        int at = s.lastIndexOf('@');
        if (at >= 0) who(s.substring(0, at), whole);
        String h = s.substring(at + 1).trim();
        String number = "";
        if (h.startsWith("[")) {
            int close = h.indexOf(']');
            if (close < 0) throw new Broken("The “]” after the address is missing.");
            String after = h.substring(close + 1);
            if (after.startsWith(":")) number = after.substring(1);
            else if (!after.isEmpty()) throw new Broken("This isn't the address of a server.");
            h = h.substring(1, close).replace("%25", "%");
        } else if (h.indexOf(':') >= 0 && h.indexOf(':') == h.lastIndexOf(':')) {
            number = h.substring(h.indexOf(':') + 1);
            h = h.substring(0, h.indexOf(':'));
        }
        if (h.isEmpty()) throw new Broken("Enter the name or the address of the server.");
        try {
            Wire.plain(h);
        } catch (IOException e) {
            throw new Broken("“" + h + "” can't be the name of a server.");
        }
        if (h.chars().anyMatch(c -> c <= ' ' || "\\\"<>|,;()'".indexOf(c) >= 0)) throw new Broken("“" + h + "” can't be the name of a server.");
        host = h;
        port = port(number);
    }

    private void who(String s, boolean whole) {
        int colon = s.indexOf(':');
        String name = colon < 0 ? s : s.substring(0, colon);
        if (colon >= 0) password = plain(s.substring(colon + 1), whole).toCharArray();
        int semicolon = name.indexOf(';');
        if (semicolon > 0) {
            domain = plain(name.substring(0, semicolon), whole);
            name = name.substring(semicolon + 1);
        }
        user = plain(name, whole);
    }

    private static String plain(String s, boolean whole) {
        return whole ? Names.unescape(s) : s;
    }

    /** 0 for nothing. */
    static int port(String s) throws Broken {
        String t = s.trim();
        if (t.isEmpty()) return 0;
        if (t.matches("0*\\d{1,5}") && Integer.parseInt(t) >= 1 && Integer.parseInt(t) <= 65535) return Integer.parseInt(t);
        throw new Broken("A port is a number from 1 to 65535.");
    }

    /** How the form shows it. Only a web address has everything in it. */
    static String of(Server s) {
        String h = s.host.indexOf(':') >= 0 && !s.host.startsWith("[") ? "[" + s.host + "]" : s.host;
        if (s.kind != Server.Kind.WEBDAV || h.isEmpty()) return h;
        return (s.safety == Server.Safety.NONE ? "http://" : "https://") + h + (s.port > 0 ? ":" + s.port : "")
            + (s.base.equals("/") ? "" : s.base);
    }
}
