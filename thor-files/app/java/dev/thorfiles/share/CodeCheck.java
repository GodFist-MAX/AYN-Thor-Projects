package dev.thorfiles.share;

import java.net.Inet6Address;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.function.LongSupplier;

/** Compares codes, and makes guessing hopeless: a few tries, then longer and longer waits, then the end. */
final class CodeCheck {
    static final int DIGITS = 6;
    /** After this many wrong codes from all devices together, the sharing ends. One of a million codes is right. */
    static final int MOST = 50;
    private static final int FREE = 3, FIRST = 5, LONGEST = 300;

    private static final class Tries {
        int wrong;
        long until;
    }

    private final byte[] code;
    private final LongSupplier nanos;
    private final Map<String, Tries> tries = new HashMap<>();
    private int wrong;

    CodeCheck(String code, LongSupplier nanos) {
        this.code = code.getBytes(StandardCharsets.UTF_8);
        this.nanos = nanos;
    }

    static String random() {
        return String.format(Locale.ROOT, "%0" + DIGITS + "d", new SecureRandom().nextInt(1_000_000));
    }

    static boolean isCode(String s) {
        return s != null && s.matches("[0-9]{" + DIGITS + "}");
    }

    /** Whether the code is right. Nobody gets an answer before {@link #wait} is over. */
    synchronized boolean right(InetAddress from, String given) {
        if (wait(from) > 0 || over()) return false;
        // People write "123 456".
        byte[] g = given.replaceAll("[\\s-]", "").getBytes(StandardCharsets.UTF_8);
        if (MessageDigest.isEqual(code, g)) {
            tries.remove(key(from));
            return true;
        }
        wrong++;
        Tries t = tries.computeIfAbsent(key(from), k -> new Tries());
        t.wrong++;
        if (t.wrong >= FREE) t.until = nanos.getAsLong() + Math.min(LONGEST, (long) FIRST << Math.min(10, t.wrong - FREE)) * 1_000_000_000;
        return false;
    }

    /** How many seconds this device has to wait before its next try. */
    synchronized int wait(InetAddress from) {
        Tries t = tries.get(key(from));
        if (t == null || t.wrong < FREE) return 0;
        long left = t.until - nanos.getAsLong();
        return left <= 0 ? 0 : (int) (left / 1_000_000_000) + 1;
    }

    synchronized boolean over() {
        return wrong >= MOST;
    }

    /** A device can have as many IPv6 addresses as it likes inside its network. */
    private static String key(InetAddress a) {
        byte[] b = a.getAddress();
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < (a instanceof Inet6Address ? 8 : b.length); i++) s.append(b[i]).append('.');
        return s.toString();
    }
}
