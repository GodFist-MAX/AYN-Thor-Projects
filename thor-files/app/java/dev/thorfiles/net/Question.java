package dev.thorfiles.net;

import dev.thorfiles.fs.SourceException;

/** The server can't be used until the user has answered this. The connection is closed by then. */
public final class Question extends SourceException {
    public enum Ask {
        /** No password is saved, or the server refused it. */
        PASSWORD,
        /** The SSH key needs its own password. */
        KEY_PASSWORD,
        /** The password would travel where others on the network can read it. */
        UNPROTECTED,
        /** The first contact with an SSH server. */
        NEW_KEY,
        /** The SSH server shows another key than the one that the user checked. */
        CHANGED_KEY,
        /** Android doesn't trust the certificate. */
        CERTIFICATE,
        /** Something about this server has to be changed first, such as a missing user name or a key that it refuses. */
        SETTINGS
    }

    public final Ask ask;
    public final String server;
    /** What the user can compare: the fingerprint of the key or the certificate. */
    public final String fingerprint;
    /** The key's type, or why the certificate isn't trusted. */
    public final String detail;
    /** What to save in the {@link Server} if the user says yes. */
    public final String answer;
    /** For a changed key or certificate: the fingerprint that the user said yes to before. */
    public final String before;

    private Question(Ask ask, Server server, String message, String fingerprint, String detail, String answer,
            String before) {
        super(Kind.SIGN_IN, message);
        this.ask = ask;
        this.server = server.id;
        this.fingerprint = fingerprint;
        this.detail = detail;
        this.answer = answer;
        this.before = before;
    }

    public static Question password(Server server, boolean refused) {
        return new Question(Ask.PASSWORD, server,
            refused ? "The server refused this user name or password." : "This server needs a password.", "", "", "", "");
    }

    public static Question keyPassword(Server server, boolean refused) {
        return new Question(Ask.KEY_PASSWORD, server,
            refused ? "This isn't the password of the SSH key." : "The SSH key needs its password.", "", "", "", "");
    }

    public static Question unprotected(Server server) {
        return new Question(Ask.UNPROTECTED, server,
            "The password would be sent without protection. Others on the same network could read it.", "", "", "", "");
    }

    public static Question newKey(Server server, String type, String fingerprint, String line) {
        return new Question(Ask.NEW_KEY, server, "This is the first contact with this server. Check its key.",
            fingerprint, type, line, "");
    }

    public static Question changedKey(Server server, String type, String fingerprint, String line, String before) {
        return new Question(Ask.CHANGED_KEY, server,
            "The server's key has changed. It may be another computer that poses as your server.",
            fingerprint, type, line, before);
    }

    public static Question certificate(Server server, String why, String fingerprint, String answer, String before) {
        return new Question(Ask.CERTIFICATE, server, before.isEmpty()
            ? "Android doesn't trust this server's certificate."
            : "The server's certificate has changed, and Android doesn't trust the new one.",
            fingerprint, why, answer, before);
    }

    public static Question settings(Server server, String why) {
        return new Question(Ask.SETTINGS, server, why, "", "", "", "");
    }

    /** Puts the user's yes into the saved server. */
    public void accept(Server server) {
        switch (ask) {
            case UNPROTECTED: server.plainAccepted = true; break;
            case NEW_KEY:
            case CHANGED_KEY: server.hostKey = answer; break;
            case CERTIFICATE: server.certificate = answer; break;
            case PASSWORD:
            case KEY_PASSWORD:
            case SETTINGS: break;
            default: throw new AssertionError(ask);
        }
    }
}
