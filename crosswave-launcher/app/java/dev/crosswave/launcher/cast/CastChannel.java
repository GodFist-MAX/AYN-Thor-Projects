package dev.crosswave.launcher.cast;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.security.cert.X509Certificate;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

/**
 * The Cast protocol's connection to one receiver: TLS to its port (8009), where every message is a 4-byte length
 * and a protobuf CastMessage carrying JSON. Receivers present self-signed certificates, so any is accepted: the
 * receiver is one the user picked on their own network.
 */
final class CastChannel {
    interface Listener {
        void message(String namespace, String source, JSONObject payload);

        /** The connection is gone; not called when close(null) was asked for. */
        void closed(String why);
    }

    static final String CONNECTION = "urn:x-cast:com.google.cast.tp.connection",
            HEARTBEAT = "urn:x-cast:com.google.cast.tp.heartbeat",
            RECEIVER = "urn:x-cast:com.google.cast.receiver",
            MEDIA = "urn:x-cast:com.google.cast.media";
    /** The receiver's own end, for connecting and starting apps. */
    static final String PLATFORM = "receiver-0";

    private static final int MAX_MESSAGE = 1 << 20;
    /** A ping every 5 s; a receiver that sends nothing for 20 s is gone. */
    private static final long PING_MS = 5000, DEAD_MS = 20000;

    final String sender;
    private final SSLSocket socket;
    private final OutputStream out;
    private final DataInputStream in;
    private final Listener listener;
    private final AtomicInteger ids = new AtomicInteger(1);
    private final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor();
    private volatile boolean open = true;
    private volatile long heard = System.currentTimeMillis();

    private CastChannel(SSLSocket socket, Listener listener) throws IOException {
        this.socket = socket;
        this.listener = listener;
        sender = "sender-" + Integer.toHexString(new SecureRandom().nextInt() & 0x7fffffff);
        out = new BufferedOutputStream(socket.getOutputStream());
        in = new DataInputStream(new BufferedInputStream(socket.getInputStream()));
        Thread reader = new Thread(this::read, "cast-read");
        reader.setDaemon(true);
        reader.start();
        timer.scheduleWithFixedDelay(this::beat, PING_MS, PING_MS, TimeUnit.MILLISECONDS);
    }

    /** Connects; blocks for up to about 10 s. */
    static CastChannel open(String host, int port, Listener l) throws IOException {
        SSLContext tls;
        try {
            tls = SSLContext.getInstance("TLS");
            tls.init(null, new TrustManager[] {new X509TrustManager() {
                @Override public void checkClientTrusted(X509Certificate[] chain, String type) {
                }

                @Override public void checkServerTrusted(X509Certificate[] chain, String type) {
                }

                @Override public X509Certificate[] getAcceptedIssuers() {
                    return new X509Certificate[0];
                }
            }}, new SecureRandom());
        } catch (GeneralSecurityException e) {
            throw new IOException("TLS isn't available", e);
        }
        Socket plain = new Socket();
        plain.connect(new InetSocketAddress(host, port), 8000);
        plain.setTcpNoDelay(true);
        SSLSocket s = (SSLSocket) tls.getSocketFactory().createSocket(plain, host, port, true);
        s.setSoTimeout(0);
        s.startHandshake();
        return new CastChannel(s, l);
    }

    int nextId() {
        return ids.getAndIncrement();
    }

    boolean isOpen() {
        return open;
    }

    /** Sends one message; false once the connection is gone. */
    boolean send(String namespace, String destination, JSONObject payload) {
        if (!open) return false;
        byte[] m = encode(sender, destination, namespace, payload.toString());
        try {
            synchronized (out) {
                out.write(new byte[] {(byte) (m.length >>> 24), (byte) (m.length >>> 16), (byte) (m.length >>> 8), (byte) m.length});
                out.write(m);
                out.flush();
            }
            return true;
        } catch (IOException e) {
            close("Lost the connection to the TV");
            return false;
        }
    }

    void close(String why) {
        if (!open) return;
        open = false;
        timer.shutdownNow();
        try {
            socket.close();
        } catch (IOException ignored) {
        }
        if (why != null) listener.closed(why);
    }

    private void read() {
        try {
            while (open) {
                int n = in.readInt();
                if (n <= 0 || n > MAX_MESSAGE) throw new IOException("message of " + n + " bytes");
                byte[] b = new byte[n];
                in.readFully(b);
                heard = System.currentTimeMillis();
                String[] m = decode(b);
                if (m[3] == null) continue;
                JSONObject p;
                try {
                    p = new JSONObject(m[3]);
                } catch (JSONException e) {
                    continue;
                }
                if (HEARTBEAT.equals(m[2])) {
                    if ("PING".equals(p.optString("type"))) send(HEARTBEAT, m[0], type("PONG"));
                    continue;
                }
                listener.message(m[2], m[0], p);
            }
        } catch (IOException e) {
            close("Lost the connection to the TV");
        }
    }

    private void beat() {
        if (System.currentTimeMillis() - heard > DEAD_MS) close("The TV stopped answering");
        else send(HEARTBEAT, PLATFORM, type("PING"));
    }

    static JSONObject type(String t) {
        JSONObject o = new JSONObject();
        try {
            o.put("type", t);
        } catch (JSONException ignored) {
        }
        return o;
    }

    // ---- CastMessage: 1 protocol_version, 2 source_id, 3 destination_id, 4 namespace, 5 payload_type, 6 payload_utf8 ----

    static byte[] encode(String source, String destination, String namespace, String json) {
        ByteArrayOutputStream b = new ByteArrayOutputStream(json.length() + 128);
        b.write(0x08);
        varint(b, 0); // CASTV2_1_0
        string(b, 0x12, source);
        string(b, 0x1a, destination);
        string(b, 0x22, namespace);
        b.write(0x28);
        varint(b, 0); // STRING
        string(b, 0x32, json);
        return b.toByteArray();
    }

    /** {source, destination, namespace, payload}; fields it doesn't know are skipped. */
    static String[] decode(byte[] b) throws IOException {
        String[] out = new String[4];
        int[] at = {0};
        while (at[0] < b.length) {
            long tag = varint(b, at);
            int field = (int) (tag >>> 3), wire = (int) (tag & 7);
            switch (wire) {
                case 0:
                    varint(b, at);
                    break;
                case 1:
                    at[0] += 8;
                    break;
                case 2: {
                    int n = (int) varint(b, at);
                    if (n < 0 || at[0] + n > b.length) throw new IOException("bad field length");
                    String s = field >= 2 && field <= 4 || field == 6 ? new String(b, at[0], n, StandardCharsets.UTF_8) : null;
                    if (field == 2) out[0] = s;
                    else if (field == 3) out[1] = s;
                    else if (field == 4) out[2] = s;
                    else if (field == 6) out[3] = s;
                    at[0] += n;
                    break;
                }
                case 5:
                    at[0] += 4;
                    break;
                default:
                    throw new IOException("unknown wire type " + wire);
            }
        }
        return out;
    }

    private static void string(ByteArrayOutputStream b, int tag, String s) {
        byte[] v = s.getBytes(StandardCharsets.UTF_8);
        b.write(tag);
        varint(b, v.length);
        b.write(v, 0, v.length);
    }

    private static void varint(ByteArrayOutputStream b, long v) {
        while ((v & ~0x7FL) != 0) {
            b.write((int) ((v & 0x7F) | 0x80));
            v >>>= 7;
        }
        b.write((int) v);
    }

    private static long varint(byte[] b, int[] at) throws IOException {
        long v = 0;
        for (int shift = 0; shift < 64; shift += 7) {
            if (at[0] >= b.length) throw new IOException("truncated varint");
            int x = b[at[0]++] & 0xFF;
            v |= (long) (x & 0x7F) << shift;
            if ((x & 0x80) == 0) return v;
        }
        throw new IOException("varint too long");
    }
}
