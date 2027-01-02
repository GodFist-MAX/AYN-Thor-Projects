package dev.thorfiles.net;

import dev.thorfiles.app.Secrets;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Passwords and keys from the app's encrypted store. A password that isn't to be kept stays in memory until the app ends. */
final class StoredLogins implements Logins {
    private static final Map<String, char[]> FOR_NOW = new ConcurrentHashMap<>();

    @Override
    public char[] password(Server server) throws IOException {
        return chars(server.passwordName());
    }

    @Override
    public byte[] key(Server server) throws IOException {
        return Secrets.get(server.keyName());
    }

    @Override
    public char[] keyPassword(Server server) throws IOException {
        return chars(server.keyPasswordName());
    }

    private static char[] chars(String name) throws IOException {
        char[] now = FOR_NOW.get(name);
        if (now != null) return now.clone();
        byte[] b = Secrets.get(name);
        if (b == null) return null;
        CharBuffer c = StandardCharsets.UTF_8.decode(ByteBuffer.wrap(b));
        char[] out = Arrays.copyOfRange(c.array(), c.arrayOffset(), c.arrayOffset() + c.limit());
        Arrays.fill(c.array(), '\0');
        Arrays.fill(b, (byte) 0);
        return out;
    }

    /** Takes the password over and wipes it. Not on the main thread. */
    static void put(String name, char[] password, boolean keep) throws IOException {
        try {
            if (!keep) {
                Secrets.remove(name);
                FOR_NOW.put(name, password.clone());
                return;
            }
            ByteBuffer b = StandardCharsets.UTF_8.encode(CharBuffer.wrap(password));
            byte[] bytes = Arrays.copyOfRange(b.array(), b.arrayOffset(), b.arrayOffset() + b.limit());
            Arrays.fill(b.array(), (byte) 0);
            try {
                Secrets.put(name, bytes);
            } finally {
                Arrays.fill(bytes, (byte) 0);
            }
            FOR_NOW.remove(name);
        } finally {
            Arrays.fill(password, '\0');
        }
    }

    static void forget(String prefix) {
        FOR_NOW.keySet().removeIf(name -> name.startsWith(prefix));
    }

    /** Whether the user lets the app keep this one. Yes as long as there is none yet. */
    static boolean keeps(String name) {
        return Secrets.has(name) || !FOR_NOW.containsKey(name);
    }

    static boolean has(String name) {
        return Secrets.has(name) || FOR_NOW.containsKey(name);
    }
}
