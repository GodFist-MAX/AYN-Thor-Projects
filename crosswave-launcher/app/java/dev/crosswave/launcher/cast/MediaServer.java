package dev.crosswave.launcher.cast;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.wifi.WifiManager;
import android.os.PowerManager;
import android.util.Log;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * A small HTTP server on the Wi-Fi that a TV reads from while it casts: files with byte ranges (so it can seek), text
 * (subtitles), and whatever a Handler writes (a stream passed through from its server). Each item sits under a random
 * key, so other devices on the network can't guess its address, and every answer carries CORS headers, which the
 * TV's player needs for subtitles and streams.
 */
public final class MediaServer {
    /** A file: its size, its type and its bytes from an offset. */
    public interface Source {
        long length();

        String type();

        InputStream open(long offset) throws IOException;
    }

    public interface Handler {
        /** rest is the path after the item's key, e.g. "p12.ts". */
        void serve(Exchange x, String rest) throws IOException;
    }

    private static final String TAG = "Cast";
    private static MediaServer instance;

    private final Map<String, Handler> items = new ConcurrentHashMap<>();
    private final ExecutorService pool = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "cast-http");
        t.setDaemon(true);
        return t;
    });
    private final SecureRandom random = new SecureRandom();
    private ServerSocket server;
    private String host;
    private PowerManager.WakeLock cpu;
    private WifiManager.WifiLock wifi;

    private MediaServer() {
    }

    public static synchronized MediaServer get() {
        if (instance == null) instance = new MediaServer();
        return instance;
    }

    /** Starts listening if it isn't; false when the device isn't on a local network. */
    public synchronized boolean start(Context c) throws IOException {
        String ip = lanAddress(c);
        if (ip == null) return false;
        host = ip;
        hold(c.getApplicationContext());
        if (server != null && !server.isClosed()) return true;
        server = new ServerSocket(0, 16);
        ServerSocket s = server;
        Thread t = new Thread(() -> accept(s), "cast-http-accept");
        t.setDaemon(true);
        t.start();
        return true;
    }

    /** Serves h under a new key; returns its address, ending in name. */
    public synchronized String add(String name, Handler h) {
        byte[] k = new byte[12];
        random.nextBytes(k);
        StringBuilder key = new StringBuilder();
        for (byte b : k) key.append(String.format(Locale.ROOT, "%02x", b));
        items.put(key.toString(), h);
        return base(key.toString()) + name;
    }

    public String addFile(String name, Source src) {
        return add(name, (x, rest) -> x.file(src));
    }

    public String addText(String name, String type, String text) {
        return addBytes(name, type, text.getBytes(StandardCharsets.UTF_8));
    }

    public String addBytes(String name, String type, byte[] body) {
        return add(name, (x, rest) -> x.send(200, type, body.length, null, new ByteArrayInputStream(body)));
    }

    /** Forgets the item behind an address that add() returned. */
    public void remove(String url) {
        String key = keyOf(url);
        if (key != null) items.remove(key);
    }

    /** Forgets everything and stops listening. */
    public synchronized void clear() {
        items.clear();
        if (server != null) {
            try {
                server.close();
            } catch (IOException ignored) {
            }
            server = null;
        }
        try {
            if (cpu != null && cpu.isHeld()) cpu.release();
            if (wifi != null && wifi.isHeld()) wifi.release();
        } catch (RuntimeException e) {
            Log.w(TAG, "locks: " + e);
        }
    }

    /**
     * While a TV reads from here, the CPU and Wi-Fi stay awake with the screen off; otherwise the TV runs dry once
     * the device sleeps. The CPU lock lets go by itself after 4 hours, should clear() never come.
     */
    private void hold(Context app) {
        try {
            String tag = app.getPackageName() + ":cast";
            if (cpu == null) {
                cpu = app.getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, tag);
                cpu.setReferenceCounted(false);
            }
            if (!cpu.isHeld()) cpu.acquire(4 * 60 * 60 * 1000L);
            if (wifi == null) {
                wifi = app.getSystemService(WifiManager.class).createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, tag);
                wifi.setReferenceCounted(false);
            }
            if (!wifi.isHeld()) wifi.acquire();
        } catch (RuntimeException e) {
            Log.w(TAG, "locks: " + e);
        }
    }

    private String base(String key) {
        return "http://" + host + ":" + server.getLocalPort() + "/" + key + "/";
    }

    private static String keyOf(String url) {
        int i = url == null ? -1 : url.indexOf("://");
        if (i < 0) return null;
        int a = url.indexOf('/', i + 3), b = a < 0 ? -1 : url.indexOf('/', a + 1);
        return a < 0 || b < 0 ? null : url.substring(a + 1, b);
    }

    private void accept(ServerSocket s) {
        while (!s.isClosed()) {
            try {
                Socket c = s.accept();
                pool.execute(() -> connection(c));
            } catch (IOException e) {
                if (!s.isClosed()) Log.w(TAG, "accept: " + e);
            }
        }
    }

    private void connection(Socket c) {
        try (Socket sock = c) {
            sock.setSoTimeout(60000);
            sock.setTcpNoDelay(true);
            InputStream in = new BufferedInputStream(sock.getInputStream());
            OutputStream out = new BufferedOutputStream(sock.getOutputStream(), 64 * 1024);
            while (true) {
                Exchange x = Exchange.read(in, out);
                if (x == null) return;
                handle(x);
                out.flush();
                if (x.close) return;
            }
        } catch (SocketException ignored) {
            // the TV hung up, often in the middle of a range it no longer wants
        } catch (IOException e) {
            Log.d(TAG, "http: " + e);
        }
    }

    private void handle(Exchange x) throws IOException {
        if ("OPTIONS".equals(x.method)) {
            x.send(204, null, 0, null, null);
            return;
        }
        String p = x.path;
        int q = p.indexOf('?');
        if (q >= 0) p = p.substring(0, q);
        int a = p.indexOf('/', 1);
        String key = a < 0 ? p.substring(1) : p.substring(1, a), rest = a < 0 ? "" : p.substring(a + 1);
        Handler h = items.get(key);
        if (h == null) {
            x.send(404, "text/plain", -1, null, new ByteArrayInputStream("Not here".getBytes(StandardCharsets.UTF_8)));
            return;
        }
        try {
            h.serve(x, rest);
        } catch (IOException e) {
            if (!x.sent) x.send(502, "text/plain", -1, null, new ByteArrayInputStream(String.valueOf(e.getMessage()).getBytes(StandardCharsets.UTF_8)));
            else throw e;
        }
    }

    /** This device's IPv4 address on its current network (Wi-Fi or Ethernet), or null. */
    public static String lanAddress(Context c) {
        try {
            ConnectivityManager cm = c.getSystemService(ConnectivityManager.class);
            Network n = cm == null ? null : cm.getActiveNetwork();
            LinkProperties lp = n == null ? null : cm.getLinkProperties(n);
            if (lp != null) for (LinkAddress la : lp.getLinkAddresses()) {
                InetAddress ad = la.getAddress();
                if (ad instanceof Inet4Address && !ad.isLoopbackAddress()) return ad.getHostAddress();
            }
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp() || ni.isLoopback() || !(ni.getName().startsWith("wlan") || ni.getName().startsWith("eth"))) continue;
                for (InetAddress ad : Collections.list(ni.getInetAddresses())) if (ad instanceof Inet4Address) return ad.getHostAddress();
            }
        } catch (SocketException | RuntimeException e) {
            Log.w(TAG, "address: " + e);
        }
        return null;
    }

    /** One request and its answer. */
    public static final class Exchange {
        public final String method, path;
        private final Map<String, String> headers;
        private final OutputStream out;
        boolean sent, close;

        private Exchange(String method, String path, Map<String, String> headers, OutputStream out) {
            this.method = method;
            this.path = path;
            this.headers = headers;
            this.out = out;
            close = "close".equalsIgnoreCase(headers.get("connection"));
        }

        static Exchange read(InputStream in, OutputStream out) throws IOException {
            String line = line(in);
            while (line != null && line.isEmpty()) line = line(in);
            if (line == null) return null;
            String[] parts = line.split(" ");
            if (parts.length < 2) throw new IOException("bad request line");
            Map<String, String> h = new LinkedHashMap<>();
            for (String l = line(in); l != null && !l.isEmpty(); l = line(in)) {
                int i = l.indexOf(':');
                if (i > 0) h.put(l.substring(0, i).trim().toLowerCase(Locale.ROOT), l.substring(i + 1).trim());
            }
            return new Exchange(parts[0].toUpperCase(Locale.ROOT), parts[1], h, out);
        }

        public String header(String name) {
            return headers.get(name.toLowerCase(Locale.ROOT));
        }

        public boolean isHead() {
            return "HEAD".equals(method);
        }

        /** A whole file, or the byte range the request asks for. */
        public void file(Source src) throws IOException {
            long total = src.length();
            long start = 0, end = total - 1;
            boolean partial = false;
            String range = header("range");
            if (range != null && range.startsWith("bytes=") && total > 0) {
                String r = range.substring(6).split(",")[0].trim();
                int dash = r.indexOf('-');
                try {
                    if (dash == 0) {
                        start = Math.max(0, total - Long.parseLong(r.substring(1)));
                    } else if (dash > 0) {
                        start = Long.parseLong(r.substring(0, dash));
                        if (dash + 1 < r.length()) end = Math.min(total - 1, Long.parseLong(r.substring(dash + 1)));
                    }
                    partial = true;
                } catch (NumberFormatException ignored) {
                }
                if (start >= total || start > end) {
                    Map<String, String> h = new LinkedHashMap<>();
                    h.put("Content-Range", "bytes */" + total);
                    send(416, null, 0, h, null);
                    return;
                }
            }
            long len = total < 0 ? -1 : end - start + 1;
            Map<String, String> h = new LinkedHashMap<>();
            h.put("Accept-Ranges", "bytes");
            if (partial) h.put("Content-Range", "bytes " + start + "-" + end + "/" + total);
            if (isHead()) {
                send(partial ? 206 : 200, src.type(), len, h, null);
                return;
            }
            try (InputStream body = src.open(start)) {
                send(partial ? 206 : 200, src.type(), len, h, body);
            }
        }

        /**
         * Writes the answer. length -1 means unknown: the body runs to its end and the connection closes after it.
         * A HEAD request gets the headers only.
         */
        public void send(int code, String type, long length, Map<String, String> extra, InputStream body) throws IOException {
            if (length < 0) close = true;
            StringBuilder b = new StringBuilder("HTTP/1.1 ").append(code).append(' ').append(reason(code)).append("\r\n");
            if (type != null) b.append("Content-Type: ").append(type).append("\r\n");
            if (length >= 0) b.append("Content-Length: ").append(length).append("\r\n");
            if (extra != null) for (Map.Entry<String, String> e : extra.entrySet()) b.append(e.getKey()).append(": ").append(e.getValue()).append("\r\n");
            b.append("Access-Control-Allow-Origin: *\r\n")
                    .append("Access-Control-Allow-Methods: GET, HEAD, OPTIONS\r\n")
                    .append("Access-Control-Allow-Headers: Range, Content-Type, Origin, Accept\r\n")
                    .append("Access-Control-Expose-Headers: Content-Length, Content-Range, Accept-Ranges, Content-Type\r\n")
                    .append("Connection: ").append(close ? "close" : "keep-alive").append("\r\n\r\n");
            out.write(b.toString().getBytes(StandardCharsets.ISO_8859_1));
            sent = true;
            if (body == null || isHead()) {
                out.flush();
                return;
            }
            byte[] buf = new byte[64 * 1024];
            long left = length;
            while (left != 0) {
                int n = body.read(buf, 0, left < 0 ? buf.length : (int) Math.min(buf.length, left));
                if (n < 0) break;
                out.write(buf, 0, n);
                if (left > 0) left -= n;
            }
            out.flush();
        }

        private static String reason(int code) {
            switch (code) {
                case 200: return "OK";
                case 204: return "No Content";
                case 206: return "Partial Content";
                case 404: return "Not Found";
                case 416: return "Range Not Satisfiable";
                default: return code >= 500 ? "Bad Gateway" : "Error";
            }
        }

        private static String line(InputStream in) throws IOException {
            StringBuilder b = new StringBuilder();
            int c;
            while ((c = in.read()) >= 0) {
                if (c == '\n') return b.toString().replace("\r", "");
                if (b.length() > 16384) throw new IOException("header too long");
                b.append((char) c);
            }
            return b.length() > 0 ? b.toString() : null;
        }
    }
}
