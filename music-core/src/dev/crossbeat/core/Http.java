package dev.crossbeat.core;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/** Sends one request to a server. An interface, so the tests can answer in its place. */
interface Http {
    /** A reply with any status. */
    final class Reply {
        final int status;
        final String body;
        /** What the server says about when to ask again, or null. */
        final String retryAfter;

        Reply(int status, String body) {
            this(status, body, null);
        }

        Reply(int status, String body, String retryAfter) {
            this.status = status;
            this.body = body;
            this.retryAfter = retryAfter;
        }
    }

    /**
     * @param form the body of a POST, or null for a GET
     * @throws MusicException {@link MusicException#OFFLINE} or {@link MusicException#TIMEOUT} when no reply came
     */
    Reply send(String url, Map<String, String> headers, String form) throws MusicException;

    /** The real one. */
    final class Network implements Http {
        private static final int CONNECT_MS = 10_000, READ_MS = 15_000, MAX_BYTES = 4 << 20;
        private static final long ALL_NS = 30_000_000_000L;

        private final String server;

        /** @param server what the messages call it */
        Network(String server) {
            this.server = server;
        }

        @Override
        public Reply send(String url, Map<String, String> headers, String form) throws MusicException {
            if (!url.startsWith("https://")) throw new IllegalArgumentException("not https");
            HttpURLConnection c = null;
            try {
                long start = System.nanoTime();
                c = (HttpURLConnection) new URL(url).openConnection();
                c.setConnectTimeout(CONNECT_MS);
                c.setReadTimeout(READ_MS);
                // A redirect would take the key and the token to another address.
                c.setInstanceFollowRedirects(false);
                c.setUseCaches(false);
                for (Map.Entry<String, String> h : headers.entrySet()) c.setRequestProperty(h.getKey(), h.getValue());
                if (form != null) {
                    c.setRequestMethod("POST");
                    c.setDoOutput(true);
                    try (OutputStream out = c.getOutputStream()) {
                        out.write(form.getBytes(StandardCharsets.UTF_8));
                    }
                }
                int status = c.getResponseCode();
                try (InputStream in = status >= 400 ? c.getErrorStream() : c.getInputStream()) {
                    return new Reply(status, in == null ? "" : text(in, start), c.getHeaderField("Retry-After"));
                }
            } catch (SocketTimeoutException e) {
                throw new MusicException(MusicException.TIMEOUT, server + " took too long to answer. Try again.");
            } catch (IOException e) {
                // Without the cause, whose text can have the address in it.
                throw new MusicException(MusicException.OFFLINE, server + " can't be reached. Check the internet connection.");
            } finally {
                if (c != null) c.disconnect();
            }
        }

        private static String text(InputStream in, long start) throws IOException {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            for (int n; (n = in.read(buf)) >= 0; ) {
                out.write(buf, 0, n);
                if (out.size() > MAX_BYTES) throw new IOException("too large");
                if (System.nanoTime() - start > ALL_NS) throw new SocketTimeoutException();
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }
}
