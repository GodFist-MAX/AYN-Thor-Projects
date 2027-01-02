package dev.thorfiles.cloud;

import dev.thorfiles.fs.Stop;
import dev.thorfiles.fs.StoppedException;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.ProtocolException;
import java.net.URL;
import java.util.Map;
import java.util.function.UnaryOperator;

/** Sends requests, each of them once. {@link Api} knows when one is worth a second try. */
final class Http {
    private static final int CONNECT = 15_000;

    /** Where a request really goes. In the app that is the address itself, in tests a stand-in on this machine. */
    private final UnaryOperator<String> detour;

    Http() {
        this(UnaryOperator.identity());
    }

    Http(UnaryOperator<String> detour) {
        this.detour = detour;
    }

    /** The answer, whatever its status is. Throws if none came. Redirects are answers too, and nobody follows them unasked. */
    Reply send(Request q, Stop stop) throws IOException {
        Sending s = start(q, q.body == null ? -1 : q.length, stop);
        try {
            if (q.length > 0) s.write(q.body, q.offset, q.length);
            return s.answer();
        } catch (IOException | RuntimeException e) {
            s.close();
            throw e;
        }
    }

    /**
     * Starts a request whose body is written bit by bit, because it is too big to keep. It can't be sent a second time.
     * Length -1: no body at all.
     */
    Sending start(Request q, long length, Stop stop) throws IOException {
        stop.check();
        HttpURLConnection c = (HttpURLConnection) new URL(detour.apply(q.url)).openConnection();
        // Mostly a button stops it. Closing a secure connection sends a last word, and Android forbids that on the thread of the buttons.
        Runnable closer = () -> Sending.WATCHDOG.execute(c::disconnect);
        stop.onStop(closer);
        try {
            method(c, q.method);
            c.setConnectTimeout(CONNECT);
            c.setReadTimeout(q.patience);
            c.setInstanceFollowRedirects(false);
            c.setUseCaches(false);
            // Android's own text names the device and its version of Android.
            c.setRequestProperty("User-Agent", "thor-files");
            for (Map.Entry<String, String> h : q.headers.entrySet()) c.setRequestProperty(h.getKey(), h.getValue());
            if (length >= 0) {
                c.setDoOutput(true);
                c.setFixedLengthStreamingMode(length);
            }
            return new Sending(c, length >= 0 ? c.getOutputStream() : null, stop, closer);
        } catch (IOException | RuntimeException e) {
            stop.forget(closer);
            c.disconnect();
            if (stop.stopped()) throw new StoppedException();
            throw e;
        }
    }

    /** Java outside of Android refuses PATCH, so in tests it goes out under another name. */
    private static void method(HttpURLConnection c, String method) throws ProtocolException {
        try {
            c.setRequestMethod(method);
        } catch (ProtocolException e) {
            c.setRequestMethod("POST");
            c.setRequestProperty("X-HTTP-Method-Override", method);
        }
    }
}
