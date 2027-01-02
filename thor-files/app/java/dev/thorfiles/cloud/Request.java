package dev.thorfiles.cloud;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/** One HTTP request, before it is sent. */
final class Request {
    final String method, url;
    final Map<String, String> headers = new LinkedHashMap<>();
    /** What is sent along: length bytes of it, from offset on. Null for nothing. */
    byte[] body;
    int offset, length;
    /** How many milliseconds the service may take for its answer, and for each piece of it. */
    int patience = 60_000;
    /** How many milliseconds a lost connection is tried again. */
    long insist = 3_000;
    /** Sent only once, because the caller looks what has arrived before it tries again. */
    boolean once;
    /** Without the account's token, because the address itself is the permission. */
    boolean open;
    /** Which server the token is for, if it isn't the service's usual one. */
    String audience;
    /** The file or folder that this is about, for messages. */
    String about = "";
    /** A try ended without an answer, so the service may have done it already. */
    boolean unsure;

    Request(String method, String url) {
        this.method = method;
        this.url = url;
    }

    static Request get(String url) {
        return new Request("GET", url);
    }

    static Request post(String url) {
        return new Request("POST", url).bytes(new byte[0], 0, 0);
    }

    Request header(String name, String value) {
        headers.put(name, value);
        return this;
    }

    Request json(Object value) {
        byte[] b = Json.write(value).getBytes(StandardCharsets.UTF_8);
        return header("Content-Type", "application/json; charset=utf-8").bytes(b, 0, b.length);
    }

    /** As a form on a web page sends it: name, value, name, value. */
    Request form(Object... pairs) {
        byte[] b = query(pairs).getBytes(StandardCharsets.UTF_8);
        return header("Content-Type", "application/x-www-form-urlencoded").bytes(b, 0, b.length);
    }

    Request bytes(byte[] b, int off, int len) {
        body = b;
        offset = off;
        length = len;
        return this;
    }

    Request once() {
        once = true;
        return this;
    }

    Request open() {
        open = true;
        return this;
    }

    Request about(String name) {
        about = name;
        return this;
    }

    Request patience(int ms) {
        patience = ms;
        return this;
    }

    Request insist(long ms) {
        insist = ms;
        return this;
    }

    /** The server of an https address, or "" for anything else. */
    static String host(String url) {
        if (!url.startsWith("https://")) return "";
        int end = 8;
        while (end < url.length() && "/?#:@".indexOf(url.charAt(end)) < 0) end++;
        return end < url.length() && url.charAt(end) == '@' ? "" : url.substring(8, end).toLowerCase(Locale.ROOT);
    }

    /** An address with a query: name, value, name, value. Values that are null are left out. */
    static String url(String address, Object... pairs) {
        String q = query(pairs);
        return q.isEmpty() ? address : address + (address.indexOf('?') < 0 ? "?" : "&") + q;
    }

    private static String query(Object... pairs) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < pairs.length; i += 2) {
            if (pairs[i + 1] == null) continue;
            if (b.length() > 0) b.append('&');
            b.append(encode((String) pairs[i])).append('=').append(encode(String.valueOf(pairs[i + 1])));
        }
        return b.toString();
    }

    /** Fit for a query and for one name in a path. */
    static String encode(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8).replace("+", "%20").replace("*", "%2A").replace("%7E", "~");
    }
}
