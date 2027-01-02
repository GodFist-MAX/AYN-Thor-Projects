package dev.thorfiles.cloud;

import java.io.BufferedInputStream;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

/**
 * The page on this device that a browser goes back to after a sign-in. It is there only as long as the sign-in takes,
 * and only for this device.
 */
final class Loopback implements Closeable {
    private static final int LONGEST = 16 << 10, TRIES = 20;
    /** "localhost" is one of these two, and the browser decides which. */
    private static final byte[] FOUR = {127, 0, 0, 1}, SIX = {0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1};

    private final List<ServerSocket> doors = new ArrayList<>();
    private final String page;

    /**
     * Port 0: any that is free. Page: what the browser shows when everything has worked. Throws if another app has the
     * port at one of the two addresses, because then that app could get the answer.
     */
    Loopback(int port, String page) throws IOException {
        this.page = page;
        for (int n = 1; ; n++) {
            doors.add(door(FOUR, port));
            try {
                doors.add(door(SIX, port()));
                return;
            } catch (IOException e) {
                // A device without IPv6 has only the first address.
                if (!has(SIX)) return;
                close();
                doors.clear();
                if (port != 0 || n == TRIES) throw e;
            }
        }
    }

    private static ServerSocket door(byte[] address, int port) throws IOException {
        return new ServerSocket(port, 8, InetAddress.getByAddress("localhost", address));
    }

    private static boolean has(byte[] address) {
        try (ServerSocket any = door(address, 0)) {
            return any.isBound();
        } catch (IOException e) {
            return false;
        }
    }

    int port() {
        return doors.get(0).getLocalPort();
    }

    /** Asks back for each address that is opened here. True: it was the right one. */
    void serve(Predicate<String> back) {
        for (ServerSocket door : doors) {
            Thread t = new Thread(() -> {
                while (!door.isClosed()) {
                    try {
                        Socket s = door.accept();
                        // Each on its own, because a browser may open a second connection that it doesn't use.
                        Thread one = new Thread(() -> answer(s, back), "sign-in page");
                        one.setDaemon(true);
                        one.start();
                    } catch (IOException e) {
                        // Closed, or a connection that broke before it began.
                    }
                }
            }, "sign-in door");
            t.setDaemon(true);
            t.start();
        }
    }

    private void answer(Socket s, Predicate<String> back) {
        try (Socket socket = s) {
            socket.setSoTimeout(10_000);
            String[] first = head(new BufferedInputStream(socket.getInputStream())).split("\r?\n", 2)[0].split(" ");
            boolean good = first.length == 3 && first[0].equals("GET") && first[1].startsWith("/?") && back.test(first[1]);
            byte[] body = (good ? page : "").getBytes(StandardCharsets.UTF_8);
            String head = "HTTP/1.1 " + (good ? "200 OK" : "404 Not Found") + "\r\nContent-Type: text/html; charset=utf-8\r\n"
                    + "Content-Length: " + body.length + "\r\nCache-Control: no-store\r\nReferrer-Policy: no-referrer\r\nConnection: close\r\n\r\n";
            socket.getOutputStream().write(head.getBytes(StandardCharsets.US_ASCII));
            socket.getOutputStream().write(body);
            socket.getOutputStream().flush();
        } catch (IOException e) {
            // The browser tries again, or the user does.
        }
    }

    private static String head(InputStream in) throws IOException {
        StringBuilder b = new StringBuilder();
        for (int c; (c = in.read()) >= 0 && b.length() < LONGEST; ) {
            b.append((char) c);
            if (c == '\n' && (b.length() >= 4 && b.substring(b.length() - 4).equals("\r\n\r\n") || b.toString().endsWith("\n\n"))) break;
        }
        return b.toString();
    }

    @Override
    public void close() {
        for (ServerSocket door : doors) {
            try {
                door.close();
            } catch (IOException ignored) {
                // Nobody can come in any more.
            }
        }
    }
}
