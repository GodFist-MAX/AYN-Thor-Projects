package dev.thorfiles.cloud;

import dev.thorfiles.fs.Stop;
import dev.thorfiles.fs.StoppedException;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.nio.charset.StandardCharsets;
import java.util.function.Consumer;

/** The answer to a {@link Request}. It is also its own body, as a stream. */
final class Reply extends InputStream {
    /** A rest that is shorter is read when the answer is closed, because the connection can then be used again. */
    private static final int SHORT = 256 << 10;

    final int status;
    private final HttpURLConnection c;
    private final Stop stop;
    private final Runnable closer;
    private final long length;
    private InputStream body;
    private long read;
    private boolean ended, closed;

    Reply(HttpURLConnection c, int status, Stop stop, Runnable closer) throws IOException {
        if (status < 0) throw new IOException("not an HTTP answer");
        this.c = c;
        this.status = status;
        this.stop = stop;
        this.closer = closer;
        length = c.getContentLengthLong();
        ended = status == 204 || status == 304 || length == 0;
    }

    /** "" if the answer doesn't have it. */
    String header(String name) {
        String v = c.getHeaderField(name);
        return v == null ? "" : v;
    }

    /** How long the whole body is, or -1. */
    long length() {
        return length;
    }

    @Override
    public int read() throws IOException {
        byte[] one = new byte[1];
        return read(one, 0, 1) < 0 ? -1 : one[0] & 255;
    }

    /** A connection that ends before the announced length throws, as if it was a whole body it would go unnoticed. */
    @Override
    public int read(byte[] b, int off, int len) throws IOException {
        if (ended || len == 0) return ended ? -1 : 0;
        try {
            if (body == null) body = status >= 400 ? c.getErrorStream() : c.getInputStream();
            int n = body == null ? -1 : body.read(b, off, len);
            if (n >= 0) {
                read += n;
                if (read == length) ended = true;
                return n;
            }
            if (body != null && read < length) throw new IOException("the connection ended early");
            ended = true;
            return -1;
        } catch (IOException | RuntimeException e) {
            if (stop.stopped()) throw new StoppedException();
            throw e instanceof IOException ? (IOException) e : new IOException(e);
        }
    }

    Json json() throws IOException {
        return json(null, null);
    }

    /** See {@link Json#parse(java.io.Reader, String, Consumer)}. An empty body is {@link Json#NONE}. */
    Json json(String array, Consumer<Json> each) throws IOException {
        return ended ? Json.NONE : Json.parse(new InputStreamReader(this, StandardCharsets.UTF_8), array, each);
    }

    @Override
    public void close() {
        if (closed) return;
        closed = true;
        try {
            if (!ended && length >= 0 && length - read <= SHORT) {
                byte[] rest = new byte[8192];
                while (read(rest, 0, rest.length) >= 0) Thread.yield();
            }
            if (ended && body != null) body.close();
        } catch (IOException e) {
            ended = false;
        }
        stop.forget(closer);
        if (!ended) c.disconnect();
    }
}
