package dev.thorfiles.cloud;

import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.fs.StoppedException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * Sends requests until there is a real answer: it adds the account's token, waits when the service is busy, and tries
 * again when the connection is lost. What is left over is a {@link SourceException} with a sentence for the user.
 */
final class Api {
    /** So many milliseconds a service may stay busy. */
    private static final long BUSY = 90_000;
    /** The first pause before another try. Each one after it is twice as long. Tests make it shorter. */
    static long pause = 500;

    final Service service;
    private final Http http;
    private final Token token;

    /** Without a token for the requests that ask for one. */
    Api(Service service, Http http, Token token) {
        this.service = service;
        this.http = http;
        this.token = token;
    }

    private interface Taker<T> {
        T take(Reply r) throws IOException;
    }

    Json json(Request q, Stop stop) throws IOException {
        return json(q, null, null, stop);
    }

    /** Hands over the elements of one array as they arrive, see {@link Json#parse}. After a lost connection some come twice. */
    Json json(Request q, String array, Consumer<Json> each, Stop stop) throws IOException {
        return run(q, stop, r -> {
            try (Reply reply = r) {
                Json a = reply.status < 300 ? reply.json(array, each) : error(reply);
                check(reply, a, q);
                return a;
            }
        });
    }

    /** An answer that isn't JSON, such as a file, or one where the status or a header matters. The caller closes it. */
    Reply call(Request q, Stop stop) throws IOException {
        return run(q, stop, r -> {
            if (r.status < 400) return r;
            try (Reply reply = r) {
                check(reply, error(reply), q);
                throw new IOException("status " + reply.status);
            }
        });
    }

    /** A request that is too big to be sent again. */
    Sending start(Request q, long length, Stop stop) throws IOException {
        q.header("Authorization", "Bearer " + token.get(q.audience, stop));
        try {
            return http.start(q, length, stop);
        } catch (StoppedException e) {
            throw e;
        } catch (IOException e) {
            throw offline(e);
        }
    }

    /** The answer to {@link #start}. */
    Json finish(Sending s, Request q) throws IOException {
        try (Reply r = s.answer()) {
            Json a = r.status < 300 ? r.json() : error(r);
            check(r, a, q);
            return a;
        } catch (SourceException e) {
            throw token.who(e);
        } catch (StoppedException e) {
            throw e;
        } catch (IOException e) {
            throw offline(e);
        }
    }

    SourceException offline(Exception why) {
        return new SourceException(SourceException.Kind.OFFLINE, service.name + " can't be reached.", why);
    }

    /**
     * What a service says about an error is normally JSON, but what stands in between may send a page instead. If only a
     * part of it arrives, that throws, because then nobody knows what the error was.
     */
    private static Json error(Reply r) throws IOException {
        byte[] b = new byte[64 << 10];
        int length = 0;
        for (int n; length < b.length && (n = r.read(b, length, b.length - length)) >= 0; ) length += n;
        try {
            return Json.parse(new String(b, 0, length, StandardCharsets.UTF_8));
        } catch (IOException e) {
            return Json.NONE;
        }
    }

    private void check(Reply r, Json answer, Request q) throws ApiException {
        ApiException e = service.trouble(r.status, answer, q.about);
        if (e == null) return;
        if (r.status >= 500) q.unsure = true;
        String after = r.header("Retry-After");
        if (after.matches("[0-9]{1,6}")) e.wait = Long.parseLong(after) * 1000;
        throw e;
    }

    private <T> T run(Request q, Stop stop, Taker<T> taker) throws IOException {
        long busy = 0, lost = 0;
        boolean renewed = false;
        for (int n = 0; ; n++) {
            String used = q.open || token == null ? null : token.get(q.audience, stop);
            if (used != null) q.header("Authorization", "Bearer " + used);
            long wait = (pause << Math.min(n, 6)) * ThreadLocalRandom.current().nextInt(75, 125) / 100;
            try {
                return taker.take(http.send(q, stop));
            } catch (StoppedException e) {
                throw e;
            } catch (ApiException e) {
                if (e.token && used != null && !renewed) {
                    renewed = true;
                    token.refused(used);
                    continue;
                }
                wait = Math.max(wait, e.wait);
                busy += wait;
                if (!e.busy || q.once || busy > BUSY) throw token == null ? e : token.who(e);
            } catch (SourceException e) {
                throw e;
            } catch (IOException e) {
                q.unsure = true;
                if (lost == 0) lost = System.nanoTime();
                if (q.once || TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - lost) + wait > q.insist) throw offline(e);
            }
            sleep(wait, stop);
        }
    }

    static void sleep(long ms, Stop stop) throws StoppedException {
        CountDownLatch early = new CountDownLatch(1);
        Runnable wake = early::countDown;
        stop.onStop(wake);
        try {
            early.await(ms, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new StoppedException();
        } finally {
            stop.forget(wake);
        }
        stop.check();
    }
}
