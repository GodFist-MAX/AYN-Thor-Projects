package dev.thorfiles.net;

import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/** A web server whose answers a test writes itself, for what real servers never do. */
final class Script implements Closeable {
    interface Play {
        /** The whole answer with its head, one char for each byte. An empty one ends the connection. */
        String answer(String head, String body) throws Exception;
    }

    private final ServerSocket door = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"));
    private final Play play;
    /** The head of every request, in the order in which they came. */
    final List<String> heads = new CopyOnWriteArrayList<>();
    volatile int connections;

    Script(Play play) throws IOException {
        this.play = play;
        start(this::listen);
    }

    int port() {
        return door.getLocalPort();
    }

    Server server(String base) {
        Server s = Server.create(Server.Kind.WEBDAV);
        s.name = "Script";
        s.host = "127.0.0.1";
        s.port = port();
        s.base = base;
        s.safety = Server.Safety.NONE;
        s.user = "tester";
        s.plainAccepted = true;
        return s;
    }

    static String ok(String body) {
        return status("200 OK", body);
    }

    static String list(String body) {
        return status("207 Multi-Status", "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n" + body);
    }

    static String status(String status, String body, String... headers) {
        StringBuilder s = new StringBuilder("HTTP/1.1 ").append(status).append("\r\n");
        for (String h : headers) s.append(h).append("\r\n");
        return s.append("Content-Length: ").append(body.length()).append("\r\n\r\n").append(body).toString();
    }

    private static void start(Runnable r) {
        Thread t = new Thread(r, "script");
        t.setDaemon(true);
        t.start();
    }

    private void listen() {
        while (true) {
            try {
                Socket s = door.accept();
                connections++;
                start(() -> talk(s));
            } catch (IOException e) {
                return;
            }
        }
    }

    private void talk(Socket s) {
        try (Socket socket = s) {
            InputStream in = socket.getInputStream();
            while (true) {
                ByteArrayOutputStream head = new ByteArrayOutputStream();
                while (!head.toString("ISO-8859-1").endsWith("\r\n\r\n")) {
                    int c = in.read();
                    if (c < 0) return;
                    head.write(c);
                }
                String h = head.toString("ISO-8859-1");
                int length = 0;
                for (String l : h.split("\r\n")) {
                    if (l.toLowerCase().startsWith("content-length:")) length = Integer.parseInt(l.substring(15).trim());
                }
                String body = new String(in.readNBytes(length), StandardCharsets.ISO_8859_1);
                heads.add(h);
                String answer = play.answer(h, body);
                if (answer.isEmpty()) return;
                socket.getOutputStream().write(answer.getBytes(StandardCharsets.ISO_8859_1));
                if (answer.contains("Connection: close") || !answer.contains("Content-Length") && !answer.contains("chunked")) return;
            }
        } catch (Exception e) {
            // The app ended the connection.
        }
    }

    @Override
    public void close() throws IOException {
        door.close();
    }
}
