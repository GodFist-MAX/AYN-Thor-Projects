package dev.thorfiles.cloud;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * A small HTTP server that plays all the servers of the cloud services. Addresses come in as
 * http://127.0.0.1:PORT/~www.googleapis.com/drive/v3/about, see {@link #detour}, or with their real name in "Host".
 */
final class Server implements Closeable {
    /** Plays some of the servers. */
    interface Player {
        /** Null if this isn't one of its servers. */
        Answer answer(Call c) throws IOException;
    }

    /** A request that has arrived. */
    static final class Call {
        String method, host, path, query = "";
        final Map<String, String> headers = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        /** Of a call that is over, only if it is short. */
        byte[] body = new byte[0];

        String header(String name) {
            return headers.getOrDefault(name, "");
        }

        String url() {
            return "https://" + host + path;
        }

        /** The fields of the address. */
        Map<String, String> fields() {
            return fields(query);
        }

        /** The fields of a form in the body. */
        Map<String, String> form() {
            return fields(text());
        }

        private static Map<String, String> fields(String s) {
            Map<String, String> all = new LinkedHashMap<>();
            for (String pair : s.split("&")) {
                int i = pair.indexOf('=');
                if (i > 0) all.put(decode(pair.substring(0, i)), decode(pair.substring(i + 1)));
            }
            return all;
        }

        String text() {
            return new String(body, StandardCharsets.UTF_8);
        }

        Json json() throws IOException {
            return Json.parse(text());
        }

        static String decode(String s) {
            return URLDecoder.decode(s, StandardCharsets.UTF_8);
        }

        @Override
        public String toString() {
            return method + " " + url() + (query.isEmpty() ? "" : "?" + query);
        }
    }

    static final class Answer {
        final int status;
        final Map<String, String> headers = new LinkedHashMap<>();
        byte[] body = new byte[0];

        Answer(int status) {
            this.status = status;
        }

        static Answer json(int status, Object value) {
            Answer a = new Answer(status).header("Content-Type", "application/json; charset=UTF-8");
            a.body = Json.write(value).getBytes(StandardCharsets.UTF_8);
            return a;
        }

        static Answer page(String html) {
            Answer a = new Answer(200).header("Content-Type", "text/html; charset=UTF-8");
            a.body = html.getBytes(StandardCharsets.UTF_8);
            return a;
        }

        /** The bytes that the request's Range asks for. */
        static Answer bytes(byte[] all, Call c) {
            String range = c.header("Range");
            Answer a;
            if (!range.matches("bytes=[0-9]+-[0-9]*")) {
                a = new Answer(200);
                a.body = all;
            } else {
                int from = Integer.parseInt(range.substring(6, range.indexOf('-')));
                String end = range.substring(range.indexOf('-') + 1);
                int to = end.isEmpty() ? all.length : (int) Math.min(all.length, Long.parseLong(end) + 1);
                if (from >= all.length) return new Answer(416).header("Content-Range", "bytes */" + all.length);
                a = new Answer(206).header("Content-Range", "bytes " + from + "-" + (to - 1) + "/" + all.length);
                a.body = new byte[to - from];
                System.arraycopy(all, from, a.body, 0, a.body.length);
            }
            return a.header("Content-Type", "application/octet-stream");
        }

        Answer header(String name, String value) {
            headers.put(name, value);
            return this;
        }
    }

    enum Trouble {
        /** The connection ends before the request has reached anyone. */
        REFUSED,
        /** The service does what it was asked for, and then its answer gets lost. */
        UNANSWERED,
        /** The service does what it was asked for, and then says that something is wrong with it. */
        BROKEN,
        /** Only the first half of the answer arrives. */
        HALF
    }

    private static final class Fault {
        Predicate<Call> fits;
        Trouble trouble;
        Answer instead;
        int times;
    }

    private final ServerSocket door;
    private final List<Player> players = new CopyOnWriteArrayList<>();
    private final List<Fault> faults = new ArrayList<>();
    private final Set<Socket> open = Collections.newSetFromMap(new ConcurrentHashMap<>());
    /** All requests in their order. */
    final List<Call> calls = Collections.synchronizedList(new ArrayList<>());
    /** What only a mistake in the app or in a stand-in can cause. Tests want none of it. */
    final List<String> mistakes = Collections.synchronizedList(new ArrayList<>());
    /** Shows each request together with its answer. */
    volatile Consumer<String> log = s -> { };

    Server() throws IOException {
        this(new ServerSocket(0, 64, InetAddress.getByAddress(new byte[] {127, 0, 0, 1})));
    }

    Server(ServerSocket door) {
        this.door = door;
        Thread t = new Thread(() -> {
            while (!door.isClosed()) {
                try {
                    Socket s = door.accept();
                    Thread one = new Thread(() -> serve(s), "stand-in");
                    one.setDaemon(true);
                    one.start();
                } catch (IOException e) {
                    // Closed, or a connection that broke before it began.
                }
            }
        }, "stand-in door");
        t.setDaemon(true);
        t.start();
    }

    Server with(Player p) {
        players.add(p);
        return this;
    }

    /** Where a request to a real address goes instead. */
    String detour(String url) {
        return "http://127.0.0.1:" + door.getLocalPort() + "/~" + url.substring(url.indexOf("//") + 2);
    }

    /** The next calls whose method and address have this in them go wrong. */
    void trouble(String part, Trouble t, int times) {
        fault(c -> c.toString().contains(part), t, null, times);
    }

    void answer(String part, Answer instead, int times) {
        fault(c -> c.toString().contains(part), null, instead, times);
    }

    /** One call goes wrong, and nothing else that was asked for before. */
    void only(Predicate<Call> fits, Trouble t) {
        synchronized (faults) {
            faults.clear();
        }
        fault(fits, t, null, 1);
    }

    /** The same for an answer that somebody else gives. Without one, the call goes on as usual. */
    void instead(Predicate<Call> fits, Answer a) {
        synchronized (faults) {
            faults.clear();
        }
        fault(fits, null, a, 1);
    }

    private void fault(Predicate<Call> fits, Trouble t, Answer instead, int times) {
        Fault f = new Fault();
        f.fits = fits;
        f.trouble = t;
        f.instead = instead;
        f.times = times;
        synchronized (faults) {
            faults.add(f);
        }
    }

    private Fault next(Call c) {
        synchronized (faults) {
            for (Fault f : faults) if (f.times > 0 && f.fits.test(c)) {
                f.times--;
                return f;
            }
        }
        return null;
    }

    /** How many calls had this in their method and address. */
    int count(String part) {
        synchronized (calls) {
            int n = 0;
            for (Call c : calls) if (c.toString().contains(part)) n++;
            return n;
        }
    }

    private void serve(Socket s) {
        open.add(s);
        try (Socket socket = s) {
            socket.setTcpNoDelay(true);
            InputStream in = new BufferedInputStream(socket.getInputStream());
            OutputStream out = new BufferedOutputStream(socket.getOutputStream());
            for (Call c; (c = read(in)) != null; ) {
                calls.add(c);
                Fault f = next(c);
                boolean lost = f != null && f.trouble == Trouble.REFUSED;
                Answer a = lost ? null : f != null && f.instead != null ? f.instead : answer(c);
                if (c.body.length > 64 << 10) c.body = new byte[0];
                if (lost) {
                    log.accept(c + "\n  lost");
                    return;
                }
                if (f != null && f.trouble == Trouble.BROKEN) a = new Answer(503);
                log.accept(c + "\n  " + a.status);
                if (f != null && f.trouble == Trouble.UNANSWERED) return;
                write(out, a, c, f != null && f.trouble == Trouble.HALF);
                if (f != null && f.trouble == Trouble.HALF) return;
            }
        } catch (IOException e) {
            // The app has closed the connection.
        } finally {
            open.remove(s);
        }
    }

    private Answer answer(Call c) {
        try {
            for (Player p : players) {
                Answer a = p.answer(c);
                if (a != null) return a;
            }
            mistakes.add("nobody plays " + c);
        } catch (IOException | RuntimeException e) {
            StringWriter w = new StringWriter();
            e.printStackTrace(new PrintWriter(w));
            mistakes.add(c + ": " + w);
        }
        return new Answer(500);
    }

    private static Call read(InputStream in) throws IOException {
        String first = line(in);
        while (first != null && first.isEmpty()) first = line(in);
        if (first == null) return null;
        Call c = new Call();
        String[] words = first.split(" ");
        c.method = words[0];
        String target = words[1];
        for (String h; (h = line(in)) != null && !h.isEmpty(); ) {
            int i = h.indexOf(':');
            c.headers.put(h.substring(0, i).trim(), h.substring(i + 1).trim());
        }
        // Java outside of Android can't send PATCH, see Http.
        if (!c.header("X-HTTP-Method-Override").isEmpty()) c.method = c.headers.remove("X-HTTP-Method-Override");
        c.host = c.header("Host").toLowerCase(Locale.ROOT).replaceAll(":[0-9]+$", "");
        if (target.startsWith("/~")) {
            int i = target.indexOf('/', 2), j = target.indexOf('?');
            int end = i < 0 ? j < 0 ? target.length() : j : i;
            c.host = target.substring(2, end);
            target = target.substring(end);
        }
        int q = target.indexOf('?');
        c.path = q < 0 ? target : target.substring(0, q);
        if (q >= 0) c.query = target.substring(q + 1);
        int length = Integer.parseInt(c.headers.getOrDefault("Content-Length", "0"));
        ByteArrayOutputStream b = new ByteArrayOutputStream(length);
        byte[] piece = new byte[64 << 10];
        while (b.size() < length) {
            int n = in.read(piece, 0, Math.min(piece.length, length - b.size()));
            if (n < 0) throw new EOFException();
            b.write(piece, 0, n);
        }
        c.body = b.toByteArray();
        return c;
    }

    private static String line(InputStream in) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        for (int c; (c = in.read()) != '\n'; ) {
            if (c < 0) return null;
            if (c != '\r') b.write(c);
        }
        return new String(b.toByteArray(), StandardCharsets.ISO_8859_1);
    }

    private static void write(OutputStream out, Answer a, Call c, boolean half) throws IOException {
        StringBuilder head = new StringBuilder("HTTP/1.1 ").append(a.status).append(" Status\r\n");
        for (Map.Entry<String, String> h : a.headers.entrySet()) head.append(h.getKey()).append(": ").append(h.getValue()).append("\r\n");
        boolean body = a.status != 204 && a.status != 304 && !c.method.equals("HEAD");
        if (body) head.append("Content-Length: ").append(a.body.length).append("\r\n");
        out.write(head.append("\r\n").toString().getBytes(StandardCharsets.ISO_8859_1));
        if (body) out.write(a.body, 0, half ? a.body.length / 2 : a.body.length);
        out.flush();
    }

    /** Ends all connections, as if the device had left the network. */
    void hangUp() {
        for (Socket s : open) {
            try {
                s.close();
            } catch (IOException e) {
                // It is closed already.
            }
        }
    }

    @Override
    public void close() throws IOException {
        door.close();
        hangUp();
    }
}
