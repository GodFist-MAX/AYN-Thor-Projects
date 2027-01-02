package dev.thorfiles.net;

import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.SourceException.Kind;
import dev.thorfiles.fs.Stop;
import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.Charset;
import java.nio.charset.IllegalCharsetNameException;
import java.nio.charset.StandardCharsets;
import java.nio.charset.UnsupportedCharsetException;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.net.ssl.SSLException;
import javax.net.ssl.SSLSocket;

/** One signed-in control connection to an FTP server, with its data connections. */
final class FtpLink implements Closeable {
    static final class Reply {
        final int code;
        final String text;

        Reply(int code, String text) {
            this.code = code;
            this.text = text;
        }

        boolean good() {
            return code >= 200 && code < 300;
        }

        /** The first line without its number, for the user. */
        String words() {
            String line = printable(text.split("\n", 2)[0]);
            return line.length() > 160 ? line.substring(0, 160) + "…" : line;
        }

        private static String printable(String s) {
            StringBuilder out = new StringBuilder();
            for (char c : s.toCharArray()) if (c >= ' ' && c != 127 && !Character.isSurrogate(c)) out.append(c);
            return out.toString().trim();
        }
    }

    private static final int LINE = 64 * 1024;
    private static final int LINES = 2_000;
    private static final Pattern EPSV = Pattern.compile("\\((.)\\1\\1(\\d{1,5})\\1\\)");
    private static final Pattern PASV = Pattern.compile("\\d+,\\d+,\\d+,\\d+,(\\d{1,3}),(\\d{1,3})");
    private static final Pattern TOO_MANY = Pattern.compile("(too many|maximum number of( allowed)?) (connections|clients|users|hosts|sessions)", Pattern.CASE_INSENSITIVE);

    private final Server server;
    private final FtpSource owner;
    private final Tls tls;
    private final Charset charset;
    private final InetAddress address;
    private volatile Socket control;
    private volatile Socket data;
    /** The same connections without TLS. Closing these ends every read and write at once. */
    private volatile Socket rawControl;
    private volatile Socket rawData;
    private InputStream in;
    private boolean protect;
    private boolean epsv = true;
    /** A command has no complete answer yet, so the next answer wouldn't fit the next command. */
    private boolean open;
    private boolean spent;
    final Map<String, String> features = new HashMap<>();
    String home = "/";
    String folder;

    FtpLink(FtpSource owner, boolean safe, Stop stop) throws IOException {
        this.owner = owner;
        // Each control connection has its own sessions: a server takes a data connection only with the one that
        // belongs to it.
        tls = safe ? new Tls(owner.server, owner.server.host) : null;
        server = owner.server;
        charset = charset(server);
        control = rawControl = Wire.connect(server, stop);
        address = control.getInetAddress();
        boolean done = false;
        try (Wire.Hold hold = new Wire.Hold(stop, this::cut)) {
            in = new BufferedInputStream(control.getInputStream(), 8192);
            if (server.safety == Server.Safety.TLS_AT_ONCE) protectControl();
            greet();
            if (server.safety == Server.Safety.TLS) {
                Reply r = ask("AUTH TLS");
                if (!r.good()) {
                    throw Question.settings(server, "This server offers no encryption, so nothing was sent to it. "
                        + "To connect anyway, set “Protection” to “None”.");
                }
                protectControl();
            }
            signIn();
            prepare();
            done = true;
        } catch (SSLException e) {
            throw e;
        } catch (IOException e) {
            throw Wire.explain(server, e, stop);
        } finally {
            if (!done) close();
        }
    }

    private static Charset charset(Server server) throws SourceException {
        if (server.charset.isEmpty()) return StandardCharsets.UTF_8;
        try {
            return Charset.forName(server.charset);
        } catch (IllegalCharsetNameException | UnsupportedCharsetException e) {
            throw new SourceException(Kind.UNSUPPORTED, "This device doesn't know the character set “"
                + server.charset + "”.", e);
        }
    }

    private void protectControl() throws IOException {
        if (in.available() > 0) throw new IOException("The server sent something before the encryption began");
        control = tls.wrap(control, server.realPort(), owner.versions());
        in = new BufferedInputStream(control.getInputStream(), 8192);
        protect = true;
    }

    private void greet() throws IOException {
        open = true;
        Reply r = reply();
        while (r.code >= 100 && r.code < 200) r = reply();
        if (r.code == 421) throw new Pool.Full();
        if (!r.good()) throw new SourceException(Kind.OFFLINE, "The server refused the connection: " + r.words());
    }

    private void signIn() throws IOException {
        Reply r;
        if (server.hasAccount()) {
            r = ask("USER", server.user);
            if (r.code == 331) r = askSecret("PASS ", owner.password());
        } else {
            r = ask("USER anonymous");
            if (r.code == 331) r = ask("PASS anonymous@example.com");
        }
        // ProFTPD counts the connections of an account, and says so only now. A password that works elsewhere is right.
        if (r.code == 421 || !r.good() && (TOO_MANY.matcher(r.text).find() || owner.signedIn())) throw new Pool.Full();
        if (!r.good()) {
            if (server.hasAccount()) throw Question.password(server, true);
            throw new SourceException(Kind.SIGN_IN, "This server lets nobody in without an account.");
        }
    }

    private void prepare() throws IOException {
        if (protect) {
            ask("PBSZ 0");
            if (!ask("PROT P").good()) {
                throw new SourceException(Kind.UNSUPPORTED,
                    "This server protects the password but not the files. Nothing was transferred.");
            }
        }
        Reply r = ask("FEAT");
        if (r.good()) {
            for (String line : r.text.split("\n")) {
                String[] f = line.trim().split(" ", 2);
                features.put(f[0].toUpperCase(Locale.ROOT), f.length > 1 ? f[1] : "");
            }
        }
        if (StandardCharsets.UTF_8.equals(charset)) ask("OPTS UTF8 ON");
        if (!ask("TYPE I").good()) {
            throw new SourceException(Kind.UNSUPPORTED, "This server can't send files unchanged.");
        }
        String start = where();
        if (start != null) home = start;
    }

    /** The folder that the server is in, or null if it doesn't say. */
    String where() throws IOException {
        Reply r = ask("PWD");
        int first = r.text.indexOf('"'), last = r.text.lastIndexOf('"');
        if (r.code != 257 || last <= first) return null;
        String path = r.text.substring(first + 1, last).replace("\"\"", "\"");
        return path.startsWith("/") ? FilePath.clean(path) : null;
    }

    boolean has(String feature) {
        return features.containsKey(feature);
    }

    /** Whether the connection is ready for the next command. */
    boolean ready() {
        return !open;
    }

    /**
     * Whether no other transfer can follow. With TLS 1.3 each one uses up a ticket. The server sends the next ticket
     * together with its data, so after an upload there is none.
     */
    boolean spent() {
        return spent;
    }

    boolean alive() {
        try {
            control.setSoTimeout(5_000);
            boolean alive = ask("NOOP").code < 400;
            control.setSoTimeout(Wire.ANSWER);
            return alive;
        } catch (IOException e) {
            return false;
        }
    }

    Reply ask(String command) throws IOException {
        send(command.getBytes(StandardCharsets.US_ASCII));
        return reply();
    }

    Reply ask(String command, String name) throws IOException {
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (c == '\n' || c == '\r' || c == 0) {
                throw new SourceException(Kind.BAD_NAME, "FTP can't handle a name with a line break.");
            }
        }
        byte[] verb = (command + " ").getBytes(StandardCharsets.US_ASCII);
        byte[] rest = Names.encode(name, charset);
        byte[] all = Arrays.copyOf(verb, verb.length + rest.length);
        System.arraycopy(rest, 0, all, verb.length, rest.length);
        send(all);
        return reply();
    }

    private Reply askSecret(String verb, char[] secret) throws IOException {
        ByteBuffer b = charset.encode(CharBuffer.wrap(secret));
        Arrays.fill(secret, '\0');
        byte[] all = Arrays.copyOf(verb.getBytes(StandardCharsets.US_ASCII), verb.length() + b.remaining());
        b.get(all, verb.length(), b.remaining());
        Arrays.fill(b.array(), (byte) 0);
        try {
            for (byte c : all) {
                if (c == '\n' || c == '\r' || c == 0) throw Question.password(server, true);
            }
            send(all);
        } finally {
            Arrays.fill(all, (byte) 0);
        }
        return reply();
    }

    private void send(byte[] line) throws IOException {
        if (open) throw new IOException("The last command isn't finished");
        open = true;
        byte[] all = Arrays.copyOf(line, line.length + 2);
        all[line.length] = '\r';
        all[line.length + 1] = '\n';
        control.getOutputStream().write(all);
        control.getOutputStream().flush();
        Arrays.fill(all, (byte) 0);
    }

    /** Reads one answer, which can have many lines. */
    Reply reply() throws IOException {
        String line = line(in);
        if (line == null) throw new EOFException();
        if (line.length() < 3 || !line.substring(0, 3).matches("[1-6][0-9][0-9]")) {
            throw new SourceException(Kind.UNSUPPORTED, "This isn't an FTP server.");
        }
        int code = Integer.parseInt(line.substring(0, 3));
        StringBuilder text = new StringBuilder(line.length() > 4 ? line.substring(4) : "");
        if (line.length() > 3 && line.charAt(3) == '-') {
            String end = line.substring(0, 3) + " ";
            for (int n = 0;; n++) {
                line = line(in);
                if (line == null) throw new EOFException();
                if (n > LINES) throw new IOException("The answer has no end");
                boolean last = line.startsWith(end) || line.equals(end.trim());
                text.append('\n').append(last ? line.substring(Math.min(4, line.length())) : line);
                if (last) break;
            }
        }
        if (code >= 200) open = false;
        return new Reply(code, text.toString());
    }

    /** One line without its end, or null at the end of the stream. */
    String line(InputStream from) throws IOException {
        ByteArrayOutputStream line = new ByteArrayOutputStream(128);
        while (true) {
            int c = from.read();
            if (c < 0) {
                if (line.size() == 0) return null;
                break;
            }
            if (c == '\n') break;
            line.write(c);
            if (line.size() > LINE) throw new IOException("The line has no end");
        }
        byte[] b = line.toByteArray();
        int length = b.length;
        if (length > 0 && b[length - 1] == '\r') length--;
        return Names.decode(b, 0, length, charset);
    }

    /**
     * Opens a data connection and starts a transfer on it. It always goes to the host that the control connection
     * goes to: a hostile server could name any other address here.
     */
    Socket transfer(long from, String command, String path) throws IOException {
        int port = passive();
        // Android finds the TLS session to share by the port of the socket below, so this one names the control port.
        Socket below = new Socket() {
            @Override
            public int getPort() {
                return server.realPort();
            }
        };
        data = rawData = below;
        boolean done = false;
        try {
            try {
                Wire.connect(below, address, port);
            } catch (IOException e) {
                throw new SourceException(Kind.OFFLINE,
                    "The server's connection for files doesn't work. A firewall may block it.", e);
            }
            if (from > 0) {
                Reply r = ask("REST " + from);
                if (r.code != 350) {
                    throw new SourceException(Kind.UNSUPPORTED, "This server can't send a part of a file.");
                }
            }
            Reply r = path == null ? ask(command) : ask(command, path);
            if (r.code >= 200) {
                if (r.good()) throw new IOException("The transfer ended before it began");
                throw refused(r, path == null ? folder : path);
            }
            if (protect) {
                SSLSocket safe = tls.wrap(below, server.realPort(), owner.versions());
                data = safe;
                spent = command.equals("STOR") && safe.getSession().getProtocol().equals("TLSv1.3");
            }
            done = true;
            return data;
        } finally {
            if (!done) closeData();
        }
    }

    private int passive() throws IOException {
        if (epsv) {
            Reply r = ask("EPSV");
            Matcher m = EPSV.matcher(r.text);
            if (r.code == 229 && m.find()) return port(Integer.parseInt(m.group(2)));
            if (r.code == 421) throw new SourceException(Kind.OFFLINE, "The server ends the connection: " + r.words());
            epsv = false;
        }
        Reply r = ask("PASV");
        Matcher m = PASV.matcher(r.text);
        if (r.code != 227 || !m.find()) {
            throw new SourceException(Kind.OFFLINE, "The server opens no connection for files: " + r.words());
        }
        return port(Integer.parseInt(m.group(1)) * 256 + Integer.parseInt(m.group(2)));
    }

    private static int port(int port) throws IOException {
        if (port < 1 || port > 65535) throw new IOException("Not a port: " + port);
        return port;
    }

    /** Ends the data connection and reads how the transfer went. */
    Reply finish() throws IOException {
        closeData();
        control.setSoTimeout(Wire.SLOW);
        Reply r = reply();
        control.setSoTimeout(Wire.ANSWER);
        return r;
    }

    /** Ends a transfer early. Returns whether the connection can be used again. */
    boolean abort() {
        closeData();
        try {
            control.setSoTimeout(3_000);
            reply();
            control.setSoTimeout(Wire.ANSWER);
            return ready();
        } catch (IOException e) {
            return false;
        }
    }

    private void closeData() {
        Socket s = data;
        data = null;
        Wire.quiet(s);
        Wire.quiet(rawData);
    }

    static SourceException refused(Reply r, String path) {
        String words = r.words();
        // Without the file's name, which could say anything.
        String low = Reply.printable(r.text).replace(Reply.printable(path), "")
            .replace(Reply.printable(FilePath.name(path)), "").toLowerCase(Locale.ROOT);
        if (r.code == 421 || r.code == 425 || r.code == 426) {
            return new SourceException(Kind.OFFLINE, "The server ended the transfer: " + words);
        }
        if (r.code == 452 || r.code == 552 || low.contains("quota") || low.contains("no space")) {
            return new SourceException(Kind.NO_SPACE, "The server has no space left: " + words);
        }
        if (r.code == 451 && low.contains("writing")) {
            return new SourceException(Kind.NO_SPACE, "The server can't write the file. It may be full: " + words);
        }
        if (r.code == 530 || r.code == 532) {
            return new SourceException(Kind.SIGN_IN, "The server asks for an account: " + words);
        }
        if (r.code == 550 && (low.contains("no such") || low.contains("not found") || low.contains("not exist"))) {
            return NetSource.missing(path);
        }
        if (r.code >= 500 && r.code < 505) {
            return new SourceException(Kind.UNSUPPORTED, "This server can't do that: " + words);
        }
        if (!low.contains("denied") && (low.contains("name") || low.contains("character") || low.contains("invalid"))) {
            return new SourceException(Kind.BAD_NAME,
                "The server doesn't take the name " + NetSource.quoted(path) + ": " + words);
        }
        return new SourceException(Kind.DENIED, "The server refused " + NetSource.quoted(path) + ": " + words);
    }

    /** Ends everything at once, from any thread. */
    void cut() {
        Wire.quiet(rawData);
        Wire.quiet(rawControl);
    }

    @Override
    public void close() {
        if (!open && !rawControl.isClosed()) {
            try {
                control.setSoTimeout(1_000);
                send("QUIT".getBytes(StandardCharsets.US_ASCII));
            } catch (IOException ignored) {
                // The server notices the end anyway.
            }
        }
        cut();
    }
}
