package dev.thorfiles.scan;

import dev.thorfiles.fs.FileSource;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.regex.Pattern;

/** Tells whether two names lead to the same file. Then deleting one of them would delete both. */
final class RealFile {
    private static final String VIEWS = "/mnt/(?:user|pass_through|androidwritable|installer)/\\d+|/mnt/runtime/\\w+";
    /** Whoever looks at Android as root sees the shared storage, the cards and the apps' own folders in several places. */
    private static final Pattern SHARED = Pattern.compile("^(?:/storage|" + VIEWS + ")/emulated(?=/\\d+(?:/|$))"),
            CARD = Pattern.compile("^(?:/mnt/media_rw|" + VIEWS + ")(?=/[^/]+)"), APPS = Pattern.compile("^/data/user/0(?=/|$)");

    /** To get a new one takes longer than to read a small file. */
    private static final ThreadLocal<MessageDigest> SHA = ThreadLocal.withInitial(() -> {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new AssertionError(e); // Every Java has it.
        }
    });

    private RealFile() {
    }

    /** A number that is the same for all names of a file, and for no other file. */
    static long number(FileSource s, String path) {
        File f = s.file(path);
        if (f != null) {
            try {
                Object key = Files.readAttributes(f.toPath(), BasicFileAttributes.class).fileKey();
                if (key != null) return number(key.toString());
            } catch (IOException | InvalidPathException e) {
                // Its path has to do.
            }
        }
        return number(s.id() + "\n" + plain(path));
    }

    static String plain(String path) {
        if (!path.startsWith("/mnt/") && !path.startsWith("/storage/") && !path.startsWith("/data/")) return path;
        path = SHARED.matcher(path).replaceFirst("/data/media");
        path = CARD.matcher(path).replaceFirst("/storage");
        return APPS.matcher(path).replaceFirst("/data/data");
    }

    private static long number(String s) {
        return ByteBuffer.wrap(sha().digest(s.getBytes(StandardCharsets.UTF_8))).getLong();
    }

    /** The one of this thread. Only one sum at a time can use it. */
    static MessageDigest sha() {
        MessageDigest sha = SHA.get();
        sha.reset();
        return sha;
    }
}
