package dev.thorfiles.net;

import java.security.SecureRandom;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * A server that the user added. It has no password and no key: those are in the store for secrets, under the names that
 * {@link #passwordName()}, {@link #keyName()} and {@link #keyPasswordName()} give.
 */
public final class Server {
    public enum Kind {
        SMB("SMB", 445), FTP("FTP", 21), SFTP("SFTP", 22), WEBDAV("WebDAV", 443);

        public final String title;
        public final int port;

        Kind(String title, int port) {
            this.title = title;
            this.port = port;
        }
    }

    /** How the connection is protected. SFTP is always encrypted, and SMB has {@link #encrypt} instead. */
    public enum Safety { TLS, TLS_AT_ONCE, NONE }

    public final String id;
    public final Kind kind;
    public String name = "";
    public String host = "";
    /** 0: the usual port of this kind. */
    public int port;
    /** Empty: without an account (guest or anonymous). */
    public String user = "";
    public String domain = "";
    public Safety safety = Safety.TLS;
    /** WebDAV: the part of the address after the host. */
    public String base = "/";
    /** Where the place opens. Empty: where the server puts the user. */
    public String start = "";
    /** FTP: the character set of old servers. Empty: UTF-8. */
    public String charset = "";
    /** SMB: refuse a server that can't encrypt. */
    public boolean encrypt;
    /** SFTP: sign in with the key under {@link #keyName()}. */
    public boolean useKey;
    /** The user said yes to a password without protection. */
    public boolean plainAccepted;
    /** SHA-256 of a certificate that Android doesn't trust and the user does. */
    public String certificate = "";
    /** The SSH key that the user checked, such as "ssh-ed25519 AAAA…". */
    public String hostKey = "";

    public Server(String id, Kind kind) {
        this.id = id;
        this.kind = kind;
    }

    public static Server create(Kind kind) {
        byte[] random = new byte[4];
        new SecureRandom().nextBytes(random);
        StringBuilder hex = new StringBuilder(kind.name().toLowerCase(Locale.ROOT)).append('-');
        for (byte b : random) hex.append(String.format(Locale.ROOT, "%02x", b & 0xff));
        return new Server(hex.toString(), kind);
    }

    public int realPort() {
        if (port > 0) return port;
        if (kind == Kind.WEBDAV && safety == Safety.NONE) return 80;
        if (kind == Kind.FTP && safety == Safety.TLS_AT_ONCE) return 990;
        return kind.port;
    }

    public boolean hasAccount() {
        return !user.isEmpty();
    }

    public String passwordName() {
        return secrets() + "password";
    }

    public String keyName() {
        return secrets() + "key";
    }

    public String keyPasswordName() {
        return secrets() + "key-password";
    }

    /** What all the names in the store for secrets start with. */
    public String secrets() {
        return id + "/";
    }

    /** What the user calls it, or else its address. */
    public String label() {
        return name.isEmpty() ? host : name;
    }

    public Server copy() {
        return read(write());
    }

    /** One line per value, for the settings. */
    public String write() {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("id", id);
        m.put("kind", kind.name());
        m.put("name", name);
        m.put("host", host);
        m.put("port", Integer.toString(port));
        m.put("user", user);
        m.put("domain", domain);
        m.put("safety", safety.name());
        m.put("base", base);
        m.put("start", start);
        m.put("charset", charset);
        m.put("encrypt", Boolean.toString(encrypt));
        m.put("useKey", Boolean.toString(useKey));
        m.put("plainAccepted", Boolean.toString(plainAccepted));
        m.put("certificate", certificate);
        m.put("hostKey", hostKey);
        StringBuilder out = new StringBuilder();
        m.forEach((key, value) -> {
            if (value.isEmpty() || value.equals("false") || value.equals("0")) return;
            out.append(key).append('=')
                .append(value.replace("\\", "\\\\").replace("\n", "\\n").replace("\r", "\\r")).append('\n');
        });
        return out.toString();
    }

    /** Null if the text isn't a saved server. Values that this version doesn't know are left out. */
    public static Server read(String text) {
        Map<String, String> m = new LinkedHashMap<>();
        for (String line : text.split("\n")) {
            int eq = line.indexOf('=');
            if (eq > 0) m.put(line.substring(0, eq), plain(line.substring(eq + 1)));
        }
        Kind kind = one(Kind.values(), m.get("kind"), null);
        String id = m.get("id");
        if (kind == null || id == null || id.isEmpty()) return null;
        Server s = new Server(id, kind);
        s.name = m.getOrDefault("name", "");
        s.host = m.getOrDefault("host", "");
        s.port = number(m.get("port"));
        s.user = m.getOrDefault("user", "");
        s.domain = m.getOrDefault("domain", "");
        s.safety = one(Safety.values(), m.get("safety"), Safety.TLS);
        s.base = m.getOrDefault("base", "/");
        s.start = m.getOrDefault("start", "");
        s.charset = m.getOrDefault("charset", "");
        s.encrypt = "true".equals(m.get("encrypt"));
        s.useKey = "true".equals(m.get("useKey"));
        s.plainAccepted = "true".equals(m.get("plainAccepted"));
        s.certificate = m.getOrDefault("certificate", "");
        s.hostKey = m.getOrDefault("hostKey", "");
        return s;
    }

    private static String plain(String value) {
        if (value.indexOf('\\') < 0) return value;
        StringBuilder out = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c != '\\' || i + 1 == value.length()) {
                out.append(c);
                continue;
            }
            char next = value.charAt(++i);
            out.append(next == 'n' ? '\n' : next == 'r' ? '\r' : next);
        }
        return out.toString();
    }

    private static int number(String value) {
        try {
            int n = value == null ? 0 : Integer.parseInt(value);
            return n < 0 || n > 65535 ? 0 : n;
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static <T extends Enum<T>> T one(T[] all, String name, T otherwise) {
        for (T t : all) if (t.name().equals(name)) return t;
        return otherwise;
    }

    /** For messages and logs: never has more than the kind and the id. */
    @Override
    public String toString() {
        return kind + " " + id;
    }
}
