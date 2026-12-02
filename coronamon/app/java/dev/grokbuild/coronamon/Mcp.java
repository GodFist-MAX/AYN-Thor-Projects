package dev.grokbuild.coronamon;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * His own tools for the Claude brain: a small MCP server (streamable HTTP, JSON replies only, no event stream) on a
 * local port behind a bearer token. Grok Build connects to it for each session and shows the tools to the model as
 * coronamon__name.
 */
final class Mcp implements Closeable {
    interface Tools {
        JSONArray list();

        JSONObject call(String name, JSONObject args) throws Exception;
    }

    static final String NAME = "coronamon";
    private static final int MAX_BODY = 4 << 20;

    private final ServerSocket server;
    private final String token = Acp.randomHex(24);
    private final String sessionId = Acp.randomHex(8);
    private final Tools tools;
    private final ExecutorService pool = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "mcp");
        t.setDaemon(true);
        return t;
    });
    private volatile boolean closed;

    Mcp(Tools tools) throws IOException {
        this.tools = tools;
        server = new ServerSocket(0, 8, InetAddress.getLoopbackAddress());
        Thread t = new Thread(this::acceptLoop, "mcp-accept");
        t.setDaemon(true);
        t.start();
    }

    int port() {
        return server.getLocalPort();
    }

    /** The mcpServers entry for ACP's session/new; port is where Grok Build reaches this server from where it runs. */
    JSONObject forSession(int port) {
        return Util.obj("type", "http", "name", NAME, "url", "http://127.0.0.1:" + port + "/mcp",
                "headers", new JSONArray().put(Util.obj("name", "Authorization", "value", "Bearer " + token)));
    }

    boolean isClosed() {
        return closed;
    }

    @Override
    public void close() {
        closed = true;
        try {
            server.close();
        } catch (IOException ignored) {
        }
        pool.shutdownNow();
    }

    private void acceptLoop() {
        while (!closed) {
            try {
                Socket s = server.accept();
                pool.execute(() -> serve(s));
            } catch (IOException e) {
                if (closed) return;
            } catch (RuntimeException e) {
                return;
            }
        }
    }

    private void serve(Socket s) {
        try (Socket sock = s) {
            sock.setSoTimeout(300_000);
            InputStream in = new BufferedInputStream(sock.getInputStream(), 16384);
            OutputStream out = new BufferedOutputStream(sock.getOutputStream(), 16384);
            while (!closed) {
                String head = readHead(in);
                if (head == null) return;
                String[] lines = head.split("\r\n");
                String[] req = lines[0].split(" ");
                if (req.length < 2) return;
                Map<String, String> h = new HashMap<>();
                for (int i = 1; i < lines.length; i++) {
                    int c = lines[i].indexOf(':');
                    if (c > 0) h.put(lines[i].substring(0, c).trim().toLowerCase(Locale.US), lines[i].substring(c + 1).trim());
                }
                byte[] body = readBody(in, h);
                boolean keep = !"close".equalsIgnoreCase(h.get("connection"));
                if (!authorized(h.get("authorization"))) {
                    respond(out, 401, null, keep);
                } else if (!req[1].startsWith("/mcp")) {
                    respond(out, 404, null, keep);
                } else if ("POST".equals(req[0])) {
                    post(out, new String(body, StandardCharsets.UTF_8), keep);
                } else if ("DELETE".equals(req[0])) {
                    respond(out, 200, null, keep);
                } else {
                    respond(out, 405, null, keep, "Allow", "POST, DELETE");
                }
                if (!keep) return;
            }
        } catch (IOException ignored) {
        }
    }

    private boolean authorized(String auth) {
        byte[] want = ("Bearer " + token).getBytes(StandardCharsets.US_ASCII);
        return auth != null && MessageDigest.isEqual(auth.getBytes(StandardCharsets.US_ASCII), want);
    }

    private void post(OutputStream out, String body, boolean keep) throws IOException {
        JSONObject m = Util.parse(body);
        if (!m.has("id")) {
            respond(out, 202, null, keep);
            return;
        }
        Object id = m.opt("id");
        JSONObject p = m.optJSONObject("params") != null ? m.optJSONObject("params") : new JSONObject();
        JSONObject result = null, error = null;
        boolean init = false;
        switch (m.optString("method")) {
            case "initialize":
                init = true;
                result = Util.obj("protocolVersion", p.optString("protocolVersion", "2025-06-18"),
                        "capabilities", Util.obj("tools", Util.obj("listChanged", false)),
                        "serverInfo", Util.obj("name", NAME, "title", "Coronamon", "version", "1"),
                        "instructions", "Coronamon's own tools on the user's AYN Thor: its state, the apps he looks after, bugs, "
                                + "diagnostics, updates, his moves, and buttons that ask the user before opening apps, installing or reporting.");
                break;
            case "ping":
                result = new JSONObject();
                break;
            case "tools/list":
                result = Util.obj("tools", tools.list());
                break;
            case "tools/call": {
                JSONObject args = p.optJSONObject("arguments");
                String text;
                boolean failed;
                try {
                    JSONObject r = tools.call(p.optString("name"), args != null ? args : new JSONObject());
                    text = r.toString();
                    failed = r.has("error");
                } catch (Exception e) {
                    text = Util.obj("error", String.valueOf(e.getMessage())).toString();
                    failed = true;
                }
                result = Util.obj("content", new JSONArray().put(Util.obj("type", "text", "text", text)), "isError", failed);
                break;
            }
            default:
                error = Util.obj("code", -32601, "message", "Method not found");
        }
        JSONObject reply = error != null ? Util.obj("jsonrpc", "2.0", "id", id, "error", error)
                : Util.obj("jsonrpc", "2.0", "id", id, "result", result);
        byte[] b = reply.toString().getBytes(StandardCharsets.UTF_8);
        if (init) respond(out, 200, b, keep, "Mcp-Session-Id", sessionId);
        else respond(out, 200, b, keep);
    }

    private static void respond(OutputStream out, int code, byte[] json, boolean keep, String... extra) throws IOException {
        StringBuilder b = new StringBuilder("HTTP/1.1 ").append(code).append(' ').append(reason(code)).append("\r\n");
        if (json != null) b.append("Content-Type: application/json\r\n");
        b.append("Content-Length: ").append(json == null ? 0 : json.length).append("\r\n");
        for (int i = 0; i + 1 < extra.length; i += 2) b.append(extra[i]).append(": ").append(extra[i + 1]).append("\r\n");
        b.append("Connection: ").append(keep ? "keep-alive" : "close").append("\r\n\r\n");
        out.write(b.toString().getBytes(StandardCharsets.ISO_8859_1));
        if (json != null) out.write(json);
        out.flush();
    }

    private static String reason(int code) {
        switch (code) {
            case 200:
                return "OK";
            case 202:
                return "Accepted";
            case 401:
                return "Unauthorized";
            case 404:
                return "Not Found";
            case 405:
                return "Method Not Allowed";
            default:
                return "Error";
        }
    }

    /** The request line and headers, or null when the client closed the connection between requests. */
    private static String readHead(InputStream in) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        int state = 0;
        while (state < 4) {
            int c = in.read();
            if (c < 0) {
                if (b.size() == 0) return null;
                throw new EOFException("request cut off");
            }
            b.write(c);
            if (b.size() > 32768) throw new IOException("request headers too long");
            state = (c == '\r' && (state == 0 || state == 2)) || (c == '\n' && (state == 1 || state == 3)) ? state + 1
                    : c == '\r' ? 1 : 0;
        }
        return new String(b.toByteArray(), StandardCharsets.ISO_8859_1);
    }

    private static byte[] readBody(InputStream in, Map<String, String> h) throws IOException {
        if ("chunked".equalsIgnoreCase(h.get("transfer-encoding"))) {
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            while (true) {
                String size = line(in);
                int semi = size.indexOf(';');
                int n = Integer.parseInt((semi >= 0 ? size.substring(0, semi) : size).trim(), 16);
                if (n == 0) {
                    while (!line(in).isEmpty()) {
                    }
                    return b.toByteArray();
                }
                if (b.size() + n > MAX_BODY) throw new IOException("request too big");
                b.write(exactly(in, n));
                line(in);
            }
        }
        String len = h.get("content-length");
        int n = len == null ? 0 : Integer.parseInt(len.trim());
        if (n < 0 || n > MAX_BODY) throw new IOException("request too big");
        return exactly(in, n);
    }

    private static String line(InputStream in) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        int c;
        while ((c = in.read()) >= 0 && c != '\n') {
            if (c != '\r') b.write(c);
            if (b.size() > 1024) throw new IOException("line too long");
        }
        if (c < 0) throw new EOFException("request cut off");
        return b.toString("ISO-8859-1");
    }

    private static byte[] exactly(InputStream in, int n) throws IOException {
        byte[] b = new byte[n];
        int got = 0;
        while (got < n) {
            int r = in.read(b, got, n - got);
            if (r < 0) throw new EOFException("request cut off");
            got += r;
        }
        return b;
    }
}
