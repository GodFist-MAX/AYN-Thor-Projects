package dev.thorfiles.net;

import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.SourceException.Kind;
import dev.thorfiles.fs.Stop;
import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.Closeable;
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
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * HTTP/1.1 to one server. It sends the password nowhere else, follows no redirect by itself, and checks every length,
 * so that a file that arrives only in part never passes for a whole one.
 */
final class Http implements Pool.Maker<Http.Line>, Closeable {
    /** One connection. */
    static final class Line implements Closeable {
        private final Socket raw;
        private final InputStream in;
        private final OutputStream out;
        private boolean used;
        private boolean ready = true;

        Line(Socket raw, Socket s) throws IOException {
            this.raw = raw;
            in = new BufferedInputStream(s.getInputStream(), 64 * 1024);
            out = s.getOutputStream();
        }

        @Override
        public void close() {
            Wire.quiet(raw);
        }
    }

    private static final class Cookie {
        final String value;
        final String path;

        Cookie(String value, String path) {
            this.value = value;
            this.path = path;
        }
    }

    static final class Request {
        final String method;
        final String path;
        final Map<String, String> headers = new LinkedHashMap<>();
        byte[] body;
        /** How long the server may take, in milliseconds. */
        int patience = Wire.ANSWER;

        Request(String method, String path) {
            this.method = method;
            this.path = path;
        }

        Request with(String name, String value) {
            headers.put(name, value);
            return this;
        }

        Request body(String type, String text) {
            body = text.getBytes(StandardCharsets.UTF_8);
            return with("Content-Type", type);
        }
    }

    final class Answer implements Closeable {
        final int status;
        final Map<String, String> headers;
        final InputStream body;
        private final Line line;
        private final Body counted;
        private boolean done;

        Answer(Line line, int status, Map<String, String> headers, Body body) {
            this.line = line;
            this.status = status;
            this.headers = headers;
            this.body = counted = body;
        }

        String header(String name) {
            return headers.get(name);
        }

        long length() {
            return counted.length;
        }

        /** Reads what is left if it is little, so that the connection can be used again. */
        @Override
        public void close() {
            if (done) return;
            done = true;
            try {
                if (!counted.over) counted.skipRest(64 * 1024);
            } catch (IOException e) {
                line.ready = false;
            }
            line.ready &= counted.over && !counted.untilClose;
            back(line);
        }

        void cut() {
            line.close();
        }
    }

    /** The body of an answer, which ends where the server said that it ends. */
    private static final class Body extends FilterInputStream {
        final long length;
        final boolean untilClose;
        private final boolean chunked;
        private long left;
        private boolean broken;
        boolean over;

        Body(InputStream in, long length, boolean chunked) {
            super(in);
            this.length = length;
            this.chunked = chunked;
            untilClose = length < 0 && !chunked;
            left = chunked ? 0 : length;
            over = length == 0;
        }

        @Override
        public int read() throws IOException {
            byte[] one = new byte[1];
            return read(one, 0, 1) < 0 ? -1 : one[0] & 0xff;
        }

        @Override
        public int read(byte[] b, int from, int n) throws IOException {
            if (over) return -1;
            if (broken) throw new IOException("The answer is broken");
            if (n == 0) return 0;
            broken = true;
            int got = next(b, from, n);
            broken = false;
            return got;
        }

        private int next(byte[] b, int from, int n) throws IOException {
            if (chunked && left == 0 && !chunk()) return -1;
            int got = in.read(b, from, untilClose ? n : (int) Math.min(n, left));
            if (got < 0) {
                if (!untilClose) throw new EOFException();
                over = true;
                return -1;
            }
            if (untilClose) return got;
            left -= got;
            if (left == 0) {
                if (!chunked) over = true;
                else if (!line(in).isEmpty()) throw new IOException("A part has the wrong length");
            }
            return got;
        }

        private boolean chunk() throws IOException {
            String size = line(in).split(";", 2)[0].trim();
            try {
                left = Long.parseLong(size, 16);
            } catch (NumberFormatException e) {
                throw new IOException("A part has no length");
            }
            if (left < 0) throw new IOException("A part has no length");
            if (left > 0) return true;
            for (int i = 0; !line(in).isEmpty(); i++) if (i > 100) throw new IOException("The end has no end");
            over = true;
            return false;
        }

        void skipRest(int most) throws IOException {
            if (untilClose || !chunked && left > most) return;
            byte[] b = new byte[8192];
            for (int n, all = 0; all <= most && (n = read(b, 0, b.length)) >= 0;) all += n;
        }

        @Override
        public long skip(long n) throws IOException {
            byte[] b = new byte[(int) Math.min(n, 8192)];
            return Math.max(0, read(b, 0, b.length));
        }

        @Override
        public int available() {
            return 0;
        }

        @Override
        public void close() {
            // The answer decides what happens to the connection.
        }
    }

    private static final int HEAD = 256 * 1024;
    private static final Pattern STATUS = Pattern.compile("HTTP/1\\.([01]) ([1-5]\\d\\d)(?: .*)?");
    private static final Pattern FIELD = Pattern.compile("([A-Za-z0-9-]+)\\s*=\\s*(?:\"((?:[^\"\\\\]|\\\\.)*)\"|([^\\s,]+))");

    private final Server server;
    private final Secrets secrets;
    private final boolean safe;
    private final Pool<Line> pool = new Pool<>(6, this);
    private final SecureRandom random = new SecureRandom();
    /** Whether the server tells before an upload that it wants the file. */
    private volatile boolean tells = true;
    private Tls tls;
    /** What the server asked for: null before the first answer, then "Basic" or the fields of its Digest question. */
    private volatile Map<String, String> challenge;
    private int count;
    /**
     * What the server wants to hear again, only in memory. Without its cookie, Nextcloud checks the password anew with
     * every request, and that takes it longer than the request itself.
     */
    private final Map<String, Cookie> cookies = new LinkedHashMap<>();

    Http(Server server, Secrets secrets) {
        this.server = server;
        this.secrets = secrets;
        safe = server.safety != Server.Safety.NONE;
    }

    /** The start of every address here, such as "https://example.com:8443". */
    String origin() {
        return (safe ? "https://" : "http://") + host();
    }

    private String host() {
        String h = server.host.indexOf(':') >= 0 && !server.host.startsWith("[") ? "[" + server.host + "]" : server.host;
        try {
            if (!h.startsWith("[")) h = Wire.plain(h);
        } catch (IOException e) {
            // Then connecting fails with the right words.
        }
        int port = server.realPort();
        return port == (safe ? 443 : 80) ? h : h + ":" + port;
    }

    private synchronized Tls tls() throws IOException {
        if (tls == null) tls = new Tls(server, server.host);
        return tls;
    }

    @Override
    public Line make(Stop stop) throws IOException {
        if (!safe && server.hasAccount() && !server.plainAccepted) throw Question.unprotected(server);
        if (server.hasAccount()) Arrays.fill(password(), '\0');
        Socket raw = Wire.connect(server, stop);
        try (Wire.Hold hold = new Wire.Hold(stop, raw)) {
            return new Line(raw, safe ? tls().wrap(raw, server.realPort(), "TLSv1.3", "TLSv1.2") : raw);
        } catch (IOException e) {
            Wire.quiet(raw);
            throw Wire.explain(server, e, stop);
        }
    }

    private char[] password() throws IOException {
        char[] password = secrets.password(server);
        if (password == null) throw Question.password(server, false);
        return password;
    }

    /** A server says nothing on a resting connection unless it ends it. */
    @Override
    public boolean alive(Line line) {
        try {
            line.raw.setSoTimeout(1);
            line.in.read();
            return false;
        } catch (SocketTimeoutException e) {
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    private void back(Line line) {
        if (line.ready) pool.give(line);
        else pool.drop(line);
    }

    /**
     * Sends a request and reads the head of the answer. Signs in if the server asks for it. A request that reached a
     * connection that the server had just ended goes out once more.
     */
    Answer ask(Request r, Stop stop) throws IOException {
        boolean again = true, signed = false;
        while (true) {
            Line line = pool.take(stop);
            boolean old = line.used;
            Answer a = null;
            boolean sent = false;
            try (Wire.Hold hold = new Wire.Hold(stop, line)) {
                line.ready = false;
                line.raw.setSoTimeout(r.patience);
                String proof = proof(r);
                send(line, r, proof, r.body == null ? null : Integer.toString(r.body.length), false);
                if (r.body != null) line.out.write(r.body);
                line.out.flush();
                sent = true;
                a = answer(line, r.method);
                if (a.status != 401 || !server.hasAccount()) return a;
                boolean stale = learn(a, proof != null);
                if (signed && !stale) throw Question.password(server, true);
                signed |= proof != null || !stale;
                a.close();
                a = null;
            } catch (IOException e) {
                if (a == null) pool.drop(line);
                else a.close();
                IOException known = Wire.explain(server, e, stop);
                if (!old || !again || !Wire.lost(known) || sent && !repeatable(r.method) && !(e instanceof EOFException)) throw known;
                again = false;
            }
        }
    }

    private static boolean repeatable(String method) {
        return method.equals("GET") || method.equals("PROPFIND") || method.equals("OPTIONS") || method.equals("HEAD");
    }

    private void send(Line line, Request r, String proof, String length, boolean wait) throws IOException {
        StringBuilder head = new StringBuilder(512);
        head.append(r.method).append(' ').append(r.path).append(" HTTP/1.1\r\nHost: ").append(host())
            .append("\r\nUser-Agent: thor-files\r\nAccept: */*\r\nAccept-Encoding: identity\r\n");
        for (Map.Entry<String, String> h : r.headers.entrySet()) {
            if (h.getValue().indexOf('\n') >= 0 || h.getValue().indexOf('\r') >= 0) throw new IOException("A line break in " + h.getKey());
            head.append(h.getKey()).append(": ").append(h.getValue()).append("\r\n");
        }
        if (length != null) head.append(length.isEmpty() ? "Transfer-Encoding: chunked" : "Content-Length: " + length).append("\r\n");
        if (wait) head.append("Expect: 100-continue\r\n");
        if (proof != null) head.append("Authorization: ").append(proof).append("\r\n");
        String cookies = cookies(r.path);
        if (!cookies.isEmpty()) head.append("Cookie: ").append(cookies).append("\r\n");
        line.out.write(head.append("\r\n").toString().getBytes(StandardCharsets.ISO_8859_1));
    }

    private Answer answer(Line line, String method) throws IOException {
        while (true) {
            Answer a = head(line, method);
            if (a.status >= 200) return a;
            if (a.status == 101) throw new IOException("The server changes the protocol");
        }
    }

    private Answer head(Line line, String method) throws IOException {
        Matcher m = STATUS.matcher(line(line.in));
        if (!m.matches()) throw new SourceException(Kind.UNSUPPORTED, "This isn't a web server.");
        line.used = true;
        int status = Integer.parseInt(m.group(2));
        Map<String, String> headers = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        int size = 0;
        for (String l; !(l = line(line.in)).isEmpty();) {
            size += l.length();
            int colon = l.indexOf(':');
            if (size > HEAD) throw new IOException("The head has no end");
            if (colon <= 0) continue;
            String name = l.substring(0, colon).trim(), value = l.substring(colon + 1).trim();
            if (name.equalsIgnoreCase("Set-Cookie")) keep(value);
            else headers.merge(name, value, (a, b) -> a + ", " + b);
        }
        if (status < 200) return new Answer(line, status, headers, new Body(line.in, 0, false));
        String connection = headers.getOrDefault("Connection", "").toLowerCase(Locale.ROOT);
        line.ready = m.group(1).equals("1") ? !connection.contains("close") : connection.contains("keep-alive");
        boolean chunked = headers.getOrDefault("Transfer-Encoding", "").toLowerCase(Locale.ROOT).contains("chunked");
        long length = -1;
        if (method.equals("HEAD") || status == 204 || status == 304) {
            length = 0;
            chunked = false;
        } else if (!chunked && headers.containsKey("Content-Length")) {
            length = FtpList.number(headers.get("Content-Length").split(",")[0]);
            if (length < 0) throw new IOException("The length is no number");
        }
        return new Answer(line, status, headers, new Body(line.in, length, chunked));
    }

    private void keep(String cookie) {
        String[] parts = cookie.split(";");
        int is = parts[0].indexOf('=');
        if (is <= 0) return;
        String name = parts[0].substring(0, is).trim(), value = parts[0].substring(is + 1).trim(), path = "/";
        boolean over = false, limited = false;
        for (int i = 1; i < parts.length; i++) {
            String[] a = parts[i].trim().split("=", 2);
            String what = a[0].trim().toLowerCase(Locale.ROOT), how = a.length < 2 ? "" : a[1].trim();
            if (what.equals("secure") && !safe) return;
            if (what.equals("path") && how.startsWith("/")) path = how;
            if (what.equals("max-age")) {
                limited = true;
                over = FtpList.number(how) <= 0;
            } else if (what.equals("expires") && !limited) {
                long end = DavAnswer.time(how);
                over = end > 0 && end < System.currentTimeMillis();
            }
        }
        synchronized (cookies) {
            cookies.remove(name);
            if (!over && cookies.size() < 30 && name.length() + value.length() < 4096) cookies.put(name, new Cookie(value, path));
        }
    }

    private String cookies(String path) {
        StringBuilder out = new StringBuilder();
        synchronized (cookies) {
            for (Map.Entry<String, Cookie> c : cookies.entrySet()) {
                String only = c.getValue().path;
                if (!path.startsWith(only) || !only.endsWith("/") && path.length() > only.length() && path.charAt(only.length()) != '/') continue;
                out.append(out.length() == 0 ? "" : "; ").append(c.getKey()).append('=').append(c.getValue().value);
            }
        }
        return out.toString();
    }

    private static String line(InputStream in) throws IOException {
        ByteArrayOutputStream line = new ByteArrayOutputStream(80);
        for (int c; (c = in.read()) != '\n';) {
            if (c < 0) throw new EOFException();
            line.write(c);
            if (line.size() > HEAD) throw new IOException("The line has no end");
        }
        String s = new String(line.toByteArray(), StandardCharsets.ISO_8859_1);
        return s.endsWith("\r") ? s.substring(0, s.length() - 1) : s;
    }

    // --- Signing in

    /** Reads what the server asks for. Returns whether only the number that it gave before had expired. */
    private boolean learn(Answer a, boolean sent) throws IOException {
        String asked = a.headers.getOrDefault("WWW-Authenticate", "");
        Map<String, String> best = null;
        Matcher start = Pattern.compile("(?i)(?:^|,)\\s*(basic|digest)\\s+").matcher(asked);
        int from = -1;
        String kind = null;
        while (true) {
            boolean more = start.find();
            if (kind != null) {
                Map<String, String> f = fields(asked.substring(from, more ? start.start() : asked.length()));
                f.put("kind", kind);
                if (kind.equals("digest") ? hash(f) != null : best == null) best = f;
            }
            if (!more) break;
            kind = start.group(1).toLowerCase(Locale.ROOT);
            from = start.end();
        }
        if (best == null && asked.toLowerCase(Locale.ROOT).startsWith("basic")) {
            best = new TreeMap<>();
            best.put("kind", "basic");
        }
        if (best == null) {
            throw new SourceException(Kind.UNSUPPORTED, "This server wants a way to sign in that this app doesn't know.");
        }
        synchronized (this) {
            Map<String, String> before = challenge;
            challenge = best;
            count = 0;
            return sent && "digest".equals(best.get("kind")) && ("true".equalsIgnoreCase(best.get("stale"))
                || before != null && "digest".equals(before.get("kind")) && !before.get("nonce").equals(best.get("nonce"))
                    && before.containsKey("worked"));
        }
    }

    private static Map<String, String> fields(String text) {
        Map<String, String> f = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        Matcher m = FIELD.matcher(text);
        while (m.find()) f.put(m.group(1), m.group(2) != null ? m.group(2).replaceAll("\\\\(.)", "$1") : m.group(3));
        return f;
    }

    private static MessageDigest hash(Map<String, String> f) {
        if (!f.containsKey("nonce") || !f.containsKey("realm")) return null;
        String qop = f.get("qop");
        if (qop != null && !Arrays.asList(qop.toLowerCase(Locale.ROOT).split("\\s*,\\s*")).contains("auth")) return null;
        String name = f.getOrDefault("algorithm", "MD5").toUpperCase(Locale.ROOT).replaceAll("-SESS$", "");
        if (!name.equals("MD5") && !name.equals("SHA-256")) return null;
        try {
            return MessageDigest.getInstance(name);
        } catch (NoSuchAlgorithmException e) {
            return null;
        }
    }

    /** What shows the server who asks, or null before it wanted to know. */
    private String proof(Request r) throws IOException {
        Map<String, String> f = challenge;
        if (f == null || !server.hasAccount()) return null;
        char[] password = password();
        try {
            return f.get("kind").equals("basic") ? basic(password) : digest(r, f, password);
        } finally {
            Arrays.fill(password, '\0');
        }
    }

    private String basic(char[] password) {
        byte[] user = (server.user + ":").getBytes(StandardCharsets.UTF_8);
        ByteBuffer secret = StandardCharsets.UTF_8.encode(CharBuffer.wrap(password));
        byte[] all = Arrays.copyOf(user, user.length + secret.remaining());
        secret.get(all, user.length, secret.remaining());
        Arrays.fill(secret.array(), (byte) 0);
        String text = "Basic " + Base64.getEncoder().encodeToString(all);
        Arrays.fill(all, (byte) 0);
        return text;
    }

    private String digest(Request r, Map<String, String> f, char[] password) {
        MessageDigest md = hash(f);
        String realm = f.get("realm"), nonce = f.get("nonce");
        md.update((server.user + ":" + realm + ":").getBytes(StandardCharsets.UTF_8));
        ByteBuffer secret = StandardCharsets.UTF_8.encode(CharBuffer.wrap(password));
        md.update(secret.array(), 0, secret.limit());
        Arrays.fill(secret.array(), (byte) 0);
        String one = hex(md.digest());
        byte[] own = new byte[12];
        random.nextBytes(own);
        String mine = hex(own);
        if (f.getOrDefault("algorithm", "").toLowerCase(Locale.ROOT).endsWith("-sess")) {
            one = hex(md.digest((one + ":" + nonce + ":" + mine).getBytes(StandardCharsets.UTF_8)));
        }
        String two = hex(md.digest((r.method + ":" + r.path).getBytes(StandardCharsets.UTF_8)));
        StringBuilder out = new StringBuilder("Digest username=\"").append(escape(server.user)).append("\", realm=\"")
            .append(escape(realm)).append("\", nonce=\"").append(escape(nonce)).append("\", uri=\"").append(r.path).append('"');
        if (f.containsKey("algorithm")) out.append(", algorithm=").append(f.get("algorithm"));
        if (f.containsKey("opaque")) out.append(", opaque=\"").append(escape(f.get("opaque"))).append('"');
        String answer;
        if (f.containsKey("qop")) {
            String n;
            synchronized (this) {
                n = String.format(Locale.ROOT, "%08x", ++count);
            }
            answer = hex(md.digest((one + ":" + nonce + ":" + n + ":" + mine + ":auth:" + two).getBytes(StandardCharsets.UTF_8)));
            out.append(", qop=auth, nc=").append(n).append(", cnonce=\"").append(mine).append('"');
        } else {
            answer = hex(md.digest((one + ":" + nonce + ":" + two).getBytes(StandardCharsets.UTF_8)));
        }
        return out.append(", response=\"").append(answer).append('"').toString();
    }

    private static String escape(String s) {
        return s.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    private static String hex(byte[] b) {
        StringBuilder out = new StringBuilder(b.length * 2);
        for (byte x : b) out.append(Character.forDigit(x >> 4 & 15, 16)).append(Character.forDigit(x & 15, 16));
        return out.toString();
    }

    // --- Sending a file

    /** @param size -1: not known, then the body goes out in chunks */
    Upload upload(Request r, long size, Stop stop) throws IOException {
        for (int n = 0;; n++) {
            Line line = pool.take(stop);
            boolean old = line.used;
            Upload up = new Upload(line, r.method, size, stop);
            boolean good = false;
            try {
                String proof = proof(r);
                up.start(r, proof);
                if (up.early != null && up.early.status == 401 && server.hasAccount()) {
                    if (!learn(up.early, proof != null) && proof != null || n > 1) throw Question.password(server, true);
                    continue;
                }
                good = true;
                return up;
            } catch (IOException e) {
                IOException known = Wire.explain(server, e, stop);
                if (!old || n > 1 || !Wire.lost(known)) throw known;
            } finally {
                if (!good) up.close();
            }
        }
    }

    /** A request whose body is written piece by piece. */
    final class Upload implements Closeable {
        private final Line line;
        private final String method;
        private final long size;
        private final Wire.Hold hold;
        private final Wire.Guard guard;
        private final Stop stop;
        private long count;
        private Answer early;
        private boolean over;

        private Upload(Line line, String method, long size, Stop stop) {
            this.line = line;
            this.method = method;
            this.size = size;
            this.stop = stop;
            hold = new Wire.Hold(stop, line);
            guard = new Wire.Guard(line);
        }

        private void start(Request r, String proof) throws IOException {
            line.ready = false;
            line.raw.setSoTimeout(Wire.ANSWER);
            boolean ask = tells && size != 0;
            send(line, r, proof, size < 0 ? "" : Long.toString(size), ask);
            line.out.flush();
            if (ask) listen(2_000);
        }

        /** Servers that know the question answer it at once. Others say nothing and wait for the file. */
        private void listen(int millis) throws IOException {
            line.raw.setSoTimeout(millis);
            line.in.mark(1);
            try {
                if (line.in.read() < 0) throw new EOFException();
            } catch (SocketTimeoutException e) {
                tells = false;
                return;
            } finally {
                line.raw.setSoTimeout(Wire.ANSWER);
            }
            line.in.reset();
            Answer a = head(line, method);
            if (a.status < 200) return;
            early = a;
            // The server may still wait for the file, so nothing else can follow on this connection.
            line.ready = false;
        }

        /** The answer if the server refused before it had the whole file, else null. */
        Answer refused() {
            return early;
        }

        void write(byte[] b, int from, int length) throws IOException {
            if (length == 0) return;
            if (size >= 0 && count + length > size) throw new IOException("More than announced");
            guard.begin();
            try {
                if (size < 0) line.out.write((Integer.toHexString(length) + "\r\n").getBytes(StandardCharsets.US_ASCII));
                line.out.write(b, from, length);
                if (size < 0) line.out.write("\r\n".getBytes(StandardCharsets.US_ASCII));
                count += length;
            } catch (IOException e) {
                why();
                throw Wire.explain(server, e, stop);
            } finally {
                guard.end();
            }
        }

        /** A server that stops to read, such as one with a full disk, has often said why. */
        private void why() {
            try {
                if (!stop.stopped()) listen(1_000);
            } catch (IOException e) {
                // It hasn't.
            }
        }

        Answer finish() throws IOException {
            try {
                if (size >= 0 && count < size) throw new IOException("Less than announced");
                if (size < 0) line.out.write("0\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
                line.out.flush();
                line.raw.setSoTimeout(Wire.SLOW);
                Answer a = answer(line, method);
                line.raw.setSoTimeout(Wire.ANSWER);
                over = true;
                hold.close();
                guard.close();
                return a;
            } catch (IOException e) {
                throw Wire.explain(server, e, stop);
            }
        }

        long count() {
            return count;
        }

        /** Without an answer yet, the request ends here and the server gets no complete file. */
        @Override
        public void close() {
            if (over) return;
            over = true;
            hold.close();
            guard.close();
            pool.drop(line);
        }
    }

    // --- Addresses

    /** A path as it stands in an address. Everything that could mean something else there is written as %XX. */
    static String encode(String path) {
        StringBuilder out = new StringBuilder(path.length() + 16);
        for (byte b : Names.encode(path)) {
            char c = (char) (b & 0xff);
            if (c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z' || c >= '0' && c <= '9' || "-._~/".indexOf(c) >= 0) out.append(c);
            else out.append(String.format(Locale.ROOT, "%%%02X", (int) c));
        }
        return out.toString();
    }

    /** One part of a path, without its %XX. */
    static String decode(String part) {
        byte[] in = part.getBytes(StandardCharsets.UTF_8);
        byte[] out = new byte[in.length];
        int n = 0;
        for (int i = 0; i < in.length; i++) {
            int a = in[i] == '%' && i + 2 < in.length ? Character.digit(in[i + 1], 16) : -1;
            int b = a < 0 ? -1 : Character.digit(in[i + 2], 16);
            if (b < 0) {
                out[n++] = in[i];
            } else {
                out[n++] = (byte) (a << 4 | b);
                i += 2;
            }
        }
        return Names.decode(out, 0, n);
    }

    int connections() {
        return pool.open();
    }

    @Override
    public void close() {
        pool.close();
    }
}
