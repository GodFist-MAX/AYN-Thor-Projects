package dev.thorfiles.net;

import dev.thorfiles.Check;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;

/** The real servers that test/servers/run.sh starts. Without them, the tests that need them say so and do nothing. */
final class Servers {
    static final String HOST = System.getProperty("servers", "localhost");
    static final String USER = "tester";
    static final String PASSWORD = "Blue kite 7ü#";
    /** Also write and read files over 4 GB. Takes a few minutes: JAVA_TOOL_OPTIONS=-Dbig=true ./test.sh net */
    static final boolean BIG = Boolean.getBoolean("big");

    static final Secrets SECRETS = secrets(PASSWORD, null, null);

    static {
        // vsftpd's TLS tickets are valid for 68 years. Desktop Java throws those away, Android takes them.
        System.setProperty("jdk.tls.client.enableSessionTicketExtension", "false");
    }

    private Servers() {
    }

    static boolean there(int port) {
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress(HOST, port), 2_000);
            return true;
        } catch (IOException e) {
            System.out.println("      skipped, no test server on port " + port + " (test/servers/run.sh starts them)");
            return false;
        }
    }

    static Secrets secrets(String password, byte[] key, String keyPassword) {
        return new Secrets() {
            @Override
            public char[] password(Server server) {
                return password == null ? null : password.toCharArray();
            }

            @Override
            public byte[] key(Server server) {
                return key;
            }

            @Override
            public char[] keyPassword(Server server) {
                return keyPassword == null ? null : keyPassword.toCharArray();
            }
        };
    }

    static Server server(Server.Kind kind, int port, Server.Safety safety) {
        Server s = Server.create(kind);
        s.host = HOST;
        s.port = port;
        s.user = USER;
        s.safety = safety;
        s.plainAccepted = safety == Server.Safety.NONE;
        return s;
    }

    /** The same server through the proxy. */
    static Server through(Server server, Proxy proxy) {
        if (proxy == null) return server;
        Server s = server.copy();
        s.host = "127.0.0.1";
        s.port = proxy.port();
        return s;
    }

    static Question asks(Question.Ask ask, Check.Body body) {
        Question q = Check.fails(Question.class, body);
        Check.same(ask, q.ask, "the question");
        return q;
    }
}
