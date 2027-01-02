package dev.thorfiles.net;

import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Stands between the app and a server, and breaks or stalls their connections on demand. */
final class Proxy implements Closeable {
    private static final Pattern EPSV = Pattern.compile("^(229 .*\\(\\|\\|\\|)(\\d+)(\\|\\).*)$", Pattern.DOTALL);

    final ServerSocket server;
    final AtomicInteger connections = new AtomicInteger();
    /** Cut all connections after this many more bytes in this direction. */
    final AtomicLong cutDown = new AtomicLong(Long.MAX_VALUE);
    final AtomicLong cutUp = new AtomicLong(Long.MAX_VALUE);
    volatile boolean stall;
    volatile boolean refuse;
    private final String host;
    private final int port;
    private final boolean ftp;
    private final Set<Socket> open = ConcurrentHashMap.newKeySet();

    Proxy(String host, int port, boolean ftp) throws IOException {
        this.host = host;
        this.port = port;
        this.ftp = ftp;
        server = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"));
        run(() -> accept(server, port, ftp));
    }

    int port() {
        return server.getLocalPort();
    }

    void cutNow() {
        for (Socket s : open) Wire.quiet(s);
    }

    private static void run(Runnable r) {
        Thread t = new Thread(r, "proxy");
        t.setDaemon(true);
        t.start();
    }

    private void accept(ServerSocket from, int to, boolean control) {
        try {
            while (true) {
                Socket a = from.accept();
                connections.incrementAndGet();
                if (refuse) {
                    a.close();
                    continue;
                }
                Socket b;
                try {
                    b = new Socket(host, to);
                } catch (IOException e) {
                    a.close();
                    continue;
                }
                a.setTcpNoDelay(true);
                b.setTcpNoDelay(true);
                open.add(a);
                open.add(b);
                run(() -> pump(a, b, cutUp, false));
                run(() -> pump(b, a, cutDown, control));
                if (from != server) {
                    from.close();
                    return;
                }
            }
        } catch (IOException e) {
            // Closed.
        }
    }

    private void pump(Socket from, Socket to, AtomicLong left, boolean control) {
        byte[] b = new byte[32 * 1024];
        try {
            InputStream in = from.getInputStream();
            OutputStream out = to.getOutputStream();
            for (int n; (n = in.read(b)) >= 0;) {
                while (stall) Thread.sleep(20);
                byte[] send = b;
                if (control) {
                    String text = new String(b, 0, n, StandardCharsets.ISO_8859_1);
                    Matcher m = EPSV.matcher(text);
                    if (m.matches()) {
                        ServerSocket s = new ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"));
                        int target = Integer.parseInt(m.group(2));
                        run(() -> accept(s, target, false));
                        send = (m.group(1) + s.getLocalPort() + m.group(3)).getBytes(StandardCharsets.ISO_8859_1);
                        n = send.length;
                    }
                }
                if (left.addAndGet(-n) < 0) {
                    left.set(Long.MAX_VALUE);
                    cutNow();
                    return;
                }
                out.write(send, 0, n);
                out.flush();
            }
            to.shutdownOutput();
        } catch (IOException | InterruptedException e) {
            Wire.quiet(from);
            Wire.quiet(to);
        }
    }

    @Override
    public void close() {
        Wire.quiet(server);
        cutNow();
    }
}
