package dev.thorfiles.net;

import com.jcraft.jsch.HostKey;
import com.jcraft.jsch.HostKeyRepository;
import com.jcraft.jsch.Identity;
import com.jcraft.jsch.JSch;
import com.jcraft.jsch.JSchAlgoNegoFailException;
import com.jcraft.jsch.JSchException;
import com.jcraft.jsch.JSchHostKeyException;
import com.jcraft.jsch.JSchSessionDisconnectException;
import com.jcraft.jsch.KeyPair;
import com.jcraft.jsch.Session;
import com.jcraft.jsch.SocketFactory;
import com.jcraft.jsch.UIKeyboardInteractive;
import com.jcraft.jsch.UserInfo;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.SourceException.Kind;
import dev.thorfiles.fs.Stop;
import java.io.BufferedInputStream;
import java.io.EOFException;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;

/**
 * The SSH connection under SFTP. The server's key is checked before the user name, a password or a signature goes to it.
 * An unknown key and a changed one both end the connection, with a {@link Question}.
 */
final class Ssh {
    private static final String[] KEYS = {"ssh-ed25519", "ecdsa-sha2-nistp256", "ecdsa-sha2-nistp384",
        "ecdsa-sha2-nistp521", "rsa-sha2-512", "rsa-sha2-256"};

    private final Server server;
    private final Secrets secrets;
    /** How this server takes the password: most in one piece, some only as the answer to a question. */
    private volatile String way = "password";

    Ssh(Server server, Secrets secrets) {
        this.server = server;
        this.secrets = secrets;
    }

    SftpLink connect(Stop stop) throws IOException {
        if (!server.hasAccount()) throw Question.settings(server, "SFTP needs a user name.");
        // Before the first contact, the key comes first, so that nobody types a password for the wrong computer.
        boolean known = !server.hostKey.isEmpty();
        char[] password = server.useKey ? null : secrets.password(server);
        if (!server.useKey && password == null && known) throw Question.password(server, false);
        try {
            return connect(password, stop);
        } finally {
            if (password != null) Arrays.fill(password, '\0');
        }
    }

    private SftpLink connect(char[] password, Stop stop) throws IOException {
        JSch jsch = new JSch();
        Key key = server.useKey ? key(jsch) : null;
        for (int i = 0;; i++) {
            try {
                return connect(jsch, key, password, stop);
            } catch (JSchException e) {
                stop.check();
                String say = String.valueOf(e.getMessage());
                if (key == null && i == 0 && say.startsWith("Auth fail") && !offers(say, way) && offers(say, other())) {
                    way = other();
                    continue;
                }
                throw explain(e, say, key != null, password != null);
            }
        }
    }

    private String other() {
        return way.equals("password") ? "keyboard-interactive" : "password";
    }

    private static boolean offers(String say, String method) {
        int from = say.indexOf('\'');
        return from >= 0 && Arrays.asList(say.substring(from + 1).replace("'", "").split(",")).contains(method);
    }

    private SftpLink connect(JSch jsch, Key key, char[] password, Stop stop) throws IOException, JSchException {
        Socket socket = Wire.connect(server, stop);
        Keys keys = new Keys();
        Listener in = new Listener(socket.getInputStream());
        boolean good = false;
        try (Wire.Hold hold = new Wire.Hold(stop, socket)) {
            jsch.setHostKeyRepository(keys);
            Session session = jsch.getSession(server.user, server.host, server.realPort());
            session.setDaemonThread(true);
            session.setSocketFactory(new SocketFactory() {
                @Override
                public Socket createSocket(String host, int port) {
                    return socket;
                }

                @Override
                public InputStream getInputStream(Socket s) {
                    return new BufferedInputStream(in, 64 << 10);
                }

                @Override
                public OutputStream getOutputStream(Socket s) throws IOException {
                    return s.getOutputStream();
                }
            });
            session.setConfig("StrictHostKeyChecking", "yes");
            session.setConfig("server_host_key", String.join(",", keys.types()));
            session.setConfig("prefer_known_host_key_types", "no");
            session.setConfig("PreferredAuthentications", key != null ? "publickey" : way);
            if (key != null) {
                jsch.removeAllIdentity();
                jsch.addIdentity(key, null);
            } else if (password != null) {
                if (way.equals("password")) {
                    byte[] bytes = utf8(password);
                    session.setPassword(bytes);
                    Arrays.fill(bytes, (byte) 0);
                } else {
                    session.setUserInfo(new Answers(password));
                }
            }
            try {
                session.connect(Wire.ANSWER);
            } catch (JSchHostKeyException e) {
                if (keys.question != null) throw keys.question;
                throw e;
            } catch (JSchException e) {
                if (!in.other()) throw e;
                throw new SourceException(Kind.UNSUPPORTED, "On port " + server.realPort() + " answers something else than an SSH server.", e);
            }
            session.setTimeout(0);
            SftpLink link = new SftpLink(session, socket, stop);
            in.link = link;
            good = true;
            return link;
        } finally {
            if (!good) Wire.quiet(socket);
        }
    }

    private IOException explain(JSchException e, String say, boolean key, boolean password) {
        for (Throwable t = e.getCause(); t != null; t = t.getCause()) {
            if (t instanceof IOException) return (IOException) t;
        }
        boolean tooOften = e instanceof JSchSessionDisconnectException && say.toLowerCase(Locale.ROOT).contains("too many auth");
        if (say.startsWith("Auth") || tooOften) {
            if (key) return Question.settings(server, "The server doesn't accept this SSH key for " + server.user + ".");
            if (!password) return Question.password(server, false);
            if (!offers(say, "password") && !offers(say, "keyboard-interactive") && !tooOften) {
                return Question.settings(server, "This server takes no passwords, only an SSH key.");
            }
            return Question.password(server, true);
        }
        if (e instanceof JSchAlgoNegoFailException) {
            return new SourceException(Kind.UNSUPPORTED, "This server knows only old encryption that isn't safe any more.", e);
        }
        if (say.contains("closed by foreign")) {
            return new SourceException(Kind.OFFLINE, "The server closed the connection at once. Perhaps it takes no more at the moment.", e);
        }
        if (say.startsWith("timeout")) return new SocketTimeoutException();
        return new EOFException();
    }

    private Key key(JSch jsch) throws IOException {
        byte[] file = secrets.key(server);
        if (file == null) throw Question.settings(server, "The SSH key for this server is missing.");
        char[] own = null;
        byte[] bytes = null;
        try {
            KeyPair pair = KeyPair.load(jsch, file, null);
            if (pair.isEncrypted()) {
                own = secrets.keyPassword(server);
                if (own == null) throw Question.keyPassword(server, false);
                bytes = utf8(own);
                if (!opens(pair, bytes)) throw Question.keyPassword(server, true);
            }
            return new Key(pair);
        } catch (JSchException | RuntimeException e) {
            throw Question.settings(server, "This file has no SSH key that this app can use.");
        } finally {
            Arrays.fill(file, (byte) 0);
            if (own != null) Arrays.fill(own, '\0');
            if (bytes != null) Arrays.fill(bytes, (byte) 0);
        }
    }

    private static boolean opens(KeyPair pair, byte[] password) {
        try {
            return pair.decrypt(password);
        } catch (RuntimeException e) {
            // What a wrong password makes of some files can't even be read.
            return false;
        }
    }

    /** What the user sees of an SSH key, in the form that OpenSSH uses. */
    static String fingerprint(byte[] key) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(key);
            return "SHA256:" + Base64.getEncoder().withoutPadding().encodeToString(hash);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private static byte[] utf8(char[] text) {
        ByteBuffer b = StandardCharsets.UTF_8.encode(CharBuffer.wrap(text));
        byte[] bytes = new byte[b.remaining()];
        b.get(bytes);
        Arrays.fill(b.array(), (byte) 0);
        return bytes;
    }

    /** Tells the link that the server is alive, with every byte that arrives. */
    private static final class Listener extends FilterInputStream {
        volatile SftpLink link;
        private byte[] start = {};

        Listener(InputStream in) {
            super(in);
        }

        @Override
        public int read(byte[] b, int from, int length) throws IOException {
            int n = in.read(b, from, length);
            SftpLink l = link;
            if (l != null) l.alive();
            else if (n > 0 && start.length == 0) start = Arrays.copyOfRange(b, from, from + n);
            return n;
        }

        /** Whether the first thing that came wasn't an SSH server's hello. */
        boolean other() {
            return start.length > 0 && !new String(start, StandardCharsets.ISO_8859_1).contains("SSH-");
        }
    }

    /** The key that the user said yes to, compared with what the server shows. */
    private final class Keys implements HostKeyRepository {
        private final String[] saved = server.hostKey.split(" ");
        Question question;

        /** The type of the saved key comes first, because a server with several keys would show another one otherwise. */
        Set<String> types() {
            Set<String> all = new LinkedHashSet<>();
            if (saved[0].equals("ssh-rsa")) all.addAll(Arrays.asList("rsa-sha2-512", "rsa-sha2-256"));
            else if (Arrays.asList(KEYS).contains(saved[0])) all.add(saved[0]);
            all.addAll(Arrays.asList(KEYS));
            return all;
        }

        @Override
        public int check(String host, byte[] key) {
            String type;
            try {
                type = new SshPacket(key, 0, key.length).text();
            } catch (IOException e) {
                return NOT_INCLUDED;
            }
            String line = type + " " + Base64.getEncoder().encodeToString(key);
            if (line.equals(server.hostKey)) return OK;
            if (server.hostKey.isEmpty()) {
                question = Question.newKey(server, type, fingerprint(key), line);
                return NOT_INCLUDED;
            }
            question = Question.changedKey(server, type, fingerprint(key), line, before());
            return CHANGED;
        }

        private String before() {
            try {
                return fingerprint(Base64.getDecoder().decode(saved[1]));
            } catch (RuntimeException e) {
                return "";
            }
        }

        @Override
        public void add(HostKey key, UserInfo ui) {
        }

        @Override
        public void remove(String host, String type) {
        }

        @Override
        public void remove(String host, String type, byte[] key) {
        }

        @Override
        public String getKnownHostsRepositoryID() {
            return "";
        }

        @Override
        public HostKey[] getHostKey() {
            return new HostKey[0];
        }

        @Override
        public HostKey[] getHostKey(String host, String type) {
            return new HostKey[0];
        }
    }

    private static final class Key implements Identity {
        private final KeyPair pair;

        Key(KeyPair pair) {
            this.pair = pair;
        }

        @Override
        public boolean setPassphrase(byte[] passphrase) {
            return true;
        }

        @Override
        public byte[] getPublicKeyBlob() {
            return pair.getPublicKeyBlob();
        }

        @Override
        public byte[] getSignature(byte[] data) {
            return pair.getSignature(data);
        }

        @Override
        public byte[] getSignature(byte[] data, String alg) {
            return pair.getSignature(data, alg);
        }

        @Override
        public String getAlgName() {
            return pair.getKeyTypeString();
        }

        @Override
        public String getName() {
            return "key";
        }

        @Override
        public boolean isEncrypted() {
            return false;
        }

        @Override
        public void clear() {
            pair.dispose();
        }
    }

    /** Gives the password when the server asks for exactly that. Anything else, such as a second code, stays without answer. */
    private static final class Answers implements UserInfo, UIKeyboardInteractive {
        private final char[] password;
        private boolean given;

        Answers(char[] password) {
            this.password = password;
        }

        @Override
        public String[] promptKeyboardInteractive(String to, String name, String instruction, String[] prompt, boolean[] echo) {
            if (prompt.length == 0) return new String[0];
            if (prompt.length > 1 || echo[0] || given) return null;
            given = true;
            return new String[] {new String(password)};
        }

        @Override
        public String getPassphrase() {
            return null;
        }

        @Override
        public String getPassword() {
            return null;
        }

        @Override
        public boolean promptPassword(String message) {
            return false;
        }

        @Override
        public boolean promptPassphrase(String message) {
            return false;
        }

        @Override
        public boolean promptYesNo(String message) {
            return false;
        }

        @Override
        public void showMessage(String message) {
        }
    }
}
