package dev.crossbeat.core;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.net.URLConnection;
import java.net.URLStreamHandler;
import java.net.UnknownHostException;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

/** The code that talks to the network, over connections that only pretend to. */
final class HttpTest extends Test {
    private static final String ADDRESS = "https://youtube.googleapis.com/youtube/v3/videos?id=1";

    /** The connection that the next request gets. */
    private static Connection connection;

    static {
        // For all of Java, and only once: no test can reach the real network this way.
        URL.setURLStreamHandlerFactory(protocol -> !protocol.equals("https") ? null : new URLStreamHandler() {
            @Override
            protected URLConnection openConnection(URL url) {
                connection.address = url.toString();
                return connection;
            }
        });
    }

    private static final class Connection extends HttpURLConnection {
        final Map<String, String> headers = new HashMap<>();
        final ByteArrayOutputStream sent = new ByteArrayOutputStream();
        final InputStream body;
        final IOException failure;
        String address, retryAfter;
        boolean ended;

        Connection(int status, InputStream body, IOException failure) {
            super(null);
            this.responseCode = status;
            this.body = body;
            this.failure = failure;
        }

        @Override
        public void setRequestProperty(String name, String value) {
            headers.put(name, value);
        }

        @Override
        public int getResponseCode() throws IOException {
            if (failure != null) throw failure;
            return responseCode;
        }

        @Override
        public InputStream getInputStream() throws IOException {
            if (responseCode >= 400) throw new IOException(address);
            return body;
        }

        @Override
        public InputStream getErrorStream() {
            return responseCode >= 400 ? body : null;
        }

        @Override
        public OutputStream getOutputStream() {
            return sent;
        }

        @Override
        public String getHeaderField(String name) {
            return name.equals("Retry-After") ? retryAfter : null;
        }

        @Override
        public void connect() {
        }

        @Override
        public void disconnect() {
            ended = true;
        }

        @Override
        public boolean usingProxy() {
            return false;
        }
    }

    private static Http.Reply get(int status, String body) throws MusicException {
        connection = new Connection(status, body == null ? null : new ByteArrayInputStream(utf8(body)), null);
        return new Http.Network("Google").send(ADDRESS, Collections.singletonMap("X-Goog-Api-Key", "made-up"), null);
    }

    void aRequestIsSentAndRead() throws Exception {
        Http.Reply r = get(200, "{\"title\":\"\u00e9\u6b4c\"}");
        eq(200, r.status);
        eq("{\"title\":\"\u00e9\u6b4c\"}", r.body);
        eq(ADDRESS, connection.address);
        eq("GET", connection.getRequestMethod());
        eq(Collections.singletonMap("X-Goog-Api-Key", "made-up"), connection.headers);
        yes(connection.getConnectTimeout() > 0 && connection.getReadTimeout() > 0);
        no(connection.getUseCaches());
        yes(connection.ended);
    }

    void aFormIsPosted() throws Exception {
        connection = new Connection(200, new ByteArrayInputStream(new byte[0]), null);
        eq("", new Http.Network("Google").send(GoogleAccount.REVOKE, Collections.emptyMap(), "token=made-up").body);
        eq("POST", connection.getRequestMethod());
        eq("token=made-up", connection.sent.toString("UTF-8"));
    }

    void errorsHaveABodyToo() throws Exception {
        Http.Reply r = get(403, "{\"error\":{}}");
        eq(403, r.status);
        eq("{\"error\":{}}", r.body);
        eq("", get(500, null).body);
    }

    void aBusyServerSaysWhenToComeBack() throws Exception {
        connection = new Connection(429, new ByteArrayInputStream(new byte[0]), null);
        connection.retryAfter = "30";
        eq("30", new Http.Network("LRCLIB").send("https://lrclib.net/api/search?q=1", Collections.emptyMap(), null).retryAfter);
        eq(null, get(200, "{}").retryAfter);
    }

    void aRedirectIsNotFollowed() throws Exception {
        eq(302, get(302, "").status);
        // It would take the key and the token along.
        no(connection.getInstanceFollowRedirects());
    }

    void withoutAReplyItSaysSo() throws Exception {
        failing(new UnknownHostException("youtube.googleapis.com"), MusicException.OFFLINE);
        failing(new IOException("made-up " + ADDRESS), MusicException.OFFLINE);
        failing(new SocketTimeoutException("made-up"), MusicException.TIMEOUT);
    }

    private static void failing(IOException why, String code) throws Exception {
        connection = new Connection(0, null, why);
        MusicException e = fails(code, () -> new Http.Network("Google").send(ADDRESS, Collections.emptyMap(), null));
        // The reason can have the address in it, and a crash report would show that.
        eq(null, e.getCause());
        no(e.getMessage().contains("made-up") || e.getMessage().contains("googleapis"));
        yes(connection.ended);
    }

    void anEndlessReplyIsCutOff() throws Exception {
        long[] read = new long[1];
        connection = new Connection(200, new InputStream() {
            @Override
            public int read() {
                return ' ';
            }

            @Override
            public int read(byte[] b, int from, int length) {
                read[0] += length;
                return length;
            }
        }, null);
        fails(MusicException.OFFLINE, () -> new Http.Network("Google").send(ADDRESS, Collections.emptyMap(), null));
        between(1 << 22, 5 << 20, read[0]);
    }

    void onlyHttpsLeavesTheApp() throws Exception {
        for (String address : new String[]{"http://youtube.googleapis.com/", "file:///etc/hosts", "ftp://example.com/"}) {
            try {
                new Http.Network("Google").send(address, Collections.emptyMap(), null);
            } catch (IllegalArgumentException e) {
                continue;
            }
            throw new AssertionError(address);
        }
    }
}
