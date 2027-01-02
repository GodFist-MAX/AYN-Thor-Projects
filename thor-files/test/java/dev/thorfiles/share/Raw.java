package dev.thorfiles.share;

import dev.thorfiles.Check;
import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/** A connection to the web page that sends exactly what a test wants, also what no browser would send. */
final class Raw implements AutoCloseable {
    static final class Answer {
        int status;
        final Map<String, String> headers = new HashMap<>();
        byte[] body = {};

        String header(String name) {
            return headers.getOrDefault(name.toLowerCase(Locale.ROOT), "");
        }

        String text() {
            return new String(body, StandardCharsets.UTF_8);
        }

        @Override
        public String toString() {
            return status + " " + headers + " " + (body.length < 2000 ? text() : body.length + " bytes");
        }
    }

    private final int port;
    /** Null for a connection that somebody else made. */
    private final String from;
    private Socket socket;
    private InputStream in;
    private OutputStream out;
    /** The server ends the connection after this answer. */
    private boolean last;
    /** Added to every request, such as a cookie. */
    String more = "";
    String token = "";

    Raw(int port) throws IOException {
        this(port, "127.0.0.1");
    }

    /** From one of the device's own addresses, which stand for different devices. */
    Raw(int port, String from) throws IOException {
        this.port = port;
        this.from = from;
        use(plain(port, from));
    }

    Raw(Socket socket, int port) throws IOException {
        this.port = port;
        from = null;
        use(socket);
    }

    private void use(Socket s) throws IOException {
        socket = s;
        in = new BufferedInputStream(s.getInputStream());
        out = s.getOutputStream();
        last = false;
    }

    private static Socket plain(int port, String from) throws IOException {
        Socket s = new Socket();
        s.bind(new InetSocketAddress(InetAddress.getByName(from), 0));
        s.connect(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), port), 5000);
        s.setSoTimeout(20_000);
        return s;
    }

    /** Signed in with the right code. */
    static Raw guest(Served s) throws IOException {
        Raw r = new Raw(s.web);
        r.signIn();
        return r;
    }

    void signIn() throws IOException {
        Answer a = form("/in", "code=" + Served.CODE);
        Check.same(303, a.status, a.toString());
        more = "Cookie: " + a.header("set-cookie").replaceAll(";.*", "") + "\r\n";
        String page = get("/d/").text();
        token = page.replaceAll("(?s).*data-t=\"([0-9a-f]+)\".*", "$1");
    }

    void send(String s) throws IOException {
        send(s.getBytes(StandardCharsets.UTF_8));
    }

    void send(byte[] b) throws IOException {
        if (last && from != null) {
            close();
            use(plain(port, from));
        }
        out.write(b);
        out.flush();
    }

    Answer ask(String line, String headers, byte[] body) throws IOException {
        head(line, headers + (body == null ? "" : "Content-Length: " + body.length + "\r\n"));
        if (body != null) send(body);
        try {
            return answer(line.startsWith("HEAD"));
        } catch (IOException e) {
            throw new IOException(line + ": " + e.getMessage(), e);
        }
    }

    void head(String line, String headers) throws IOException {
        send(line + " HTTP/1.1\r\n" + (headers.contains("Host: ") ? "" : "Host: 127.0.0.1:" + port + "\r\n") + more + headers + "\r\n");
    }

    Answer get(String path) throws IOException {
        return ask("GET " + path, "", null);
    }

    Answer get(String path, String headers) throws IOException {
        return ask("GET " + path, headers, null);
    }

    Answer form(String path, String fields) throws IOException {
        return ask("POST " + path, "Content-Type: application/x-www-form-urlencoded\r\n", fields.getBytes(StandardCharsets.UTF_8));
    }

    /** A form of the page itself. */
    Answer act(String path, String fields) throws IOException {
        return form(path, "t=" + token + "&" + fields);
    }

    Answer put(String path, byte[] content) throws IOException {
        return ask("PUT " + path, "X-Token: " + token + "\r\n", content);
    }

    Answer answer(boolean head) throws IOException {
        Answer a = new Answer();
        String first = line();
        if (first == null) throw new IOException("The connection ended without an answer.");
        a.status = Integer.parseInt(first.split(" ")[1]);
        for (String l; !(l = line()).isEmpty();) a.headers.put(l.substring(0, l.indexOf(':')).toLowerCase(Locale.ROOT), l.substring(l.indexOf(':') + 1).trim());
        if (a.status == 100) return a;
        int n = Integer.parseInt(a.headers.getOrDefault("content-length", "0"));
        if (!head) a.body = bytes(n);
        last = a.header("connection").equals("close");
        return a;
    }

    byte[] bytes(int n) throws IOException {
        byte[] b = new byte[n];
        for (int at = 0, k; at < n; at += k) {
            k = in.read(b, at, n - at);
            if (k < 0) throw new IOException("The answer ended after " + at + " of " + n + " bytes.");
        }
        return b;
    }

    /** Null at the end. */
    String line() throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        for (int c; (c = in.read()) != '\n';) {
            if (c < 0) return null;
            if (c != '\r') b.write(c);
        }
        return new String(b.toByteArray(), StandardCharsets.UTF_8);
    }

    @Override
    public void close() throws IOException {
        socket.close();
    }
}
