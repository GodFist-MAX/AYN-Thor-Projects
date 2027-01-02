package dev.thorfiles.net;

import dev.thorfiles.fs.Can;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.SourceException.Kind;
import dev.thorfiles.fs.Space;
import dev.thorfiles.fs.Stop;
import java.io.Closeable;
import java.io.IOException;
import java.util.Collections;
import java.util.EnumSet;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/** What all servers have in common. Making one of these opens no connection; the first call does. */
abstract class NetSource implements FileSource {
    enum Left { GONE, NOTHING_THERE, STILL_THERE }

    /** One try to remove what an upload left behind. */
    interface Removal {
        Left run() throws IOException;
    }

    final Server server;
    final Secrets secrets;
    private volatile boolean closed;

    NetSource(Server server, Secrets secrets) {
        this.server = server.copy();
        this.secrets = secrets;
    }

    @Override
    public String id() {
        return server.id;
    }

    @Override
    public String name() {
        return server.name.isEmpty() ? server.host : server.name;
    }

    @Override
    public Set<Can> can() {
        return Collections.unmodifiableSet(EnumSet.of(Can.WRITE, Can.MOVE, Can.SET_TIME, Can.FAR));
    }

    @Override
    public boolean copyInside(String from, String to, Stop stop) throws IOException {
        return false;
    }

    @Override
    public Space space(String path) throws IOException {
        return null;
    }

    @Override
    public Closeable watch(String folder, Runnable changed) throws IOException {
        return null;
    }

    /** Where the server puts this user, such as "/home/anna". */
    public String home(Stop stop) throws IOException {
        return "/";
    }

    /** The password, or the question for it. Only for servers with an account. */
    char[] password() throws IOException {
        char[] p = secrets.password(server);
        if (p == null) throw Question.password(server, false);
        return p;
    }

    /** Whether something else is at the place where {@code from} should go. */
    boolean taken(String from, String to) throws IOException {
        if (stat(to, Stop.NEVER) == null) return false;
        if (!from.equalsIgnoreCase(to)) return true;
        // Only the case differs. Where the server doesn't tell these names apart, the file found is the one to rename.
        boolean[] found = {false};
        String name = FilePath.name(to);
        list(FilePath.parent(to), item -> found[0] |= item.name.equals(name), Stop.NEVER);
        return found[0];
    }

    boolean empty(String folder) throws IOException {
        boolean[] some = {false};
        list(folder, item -> some[0] = true, Stop.NEVER);
        return !some[0];
    }

    /**
     * Removes what an upload left behind. A server can need a moment to notice that the rest doesn't come, and a break
     * that ended the upload can still be there. So this goes on in the background for more than a minute.
     *
     * @param now try at once as well, because the server could be reached until now
     */
    void sweep(Removal removal, boolean now) {
        Left left = Left.STILL_THERE;
        try {
            for (int i = 0; now && left == Left.STILL_THERE && i < 5; i++) {
                if (i > 0) Wire.pause(15L << i, Stop.NEVER);
                left = removal.run();
            }
        } catch (IOException e) {
            // Perhaps later.
        }
        if (left != Left.GONE) later(removal, 1);
    }

    private void later(Removal removal, int n) {
        Pool.CLOCK.schedule(() -> Wire.WORK.execute(() -> {
            if (closed) return;
            Left left = Left.STILL_THERE;
            try {
                left = removal.run();
            } catch (IOException e) {
                // Perhaps next time. Otherwise what is left there has a name that says what it is.
            }
            if (left == Left.STILL_THERE && n < 5 || left == Left.NOTHING_THERE && n < 2) later(removal, n + 1);
        }), 60L << 2 * n, TimeUnit.MILLISECONDS);
    }

    @Override
    public void close() {
        closed = true;
    }

    IOException explain(IOException e, Stop stop) {
        return Wire.explain(server, e, stop);
    }

    static String clean(String path) {
        String clean = FilePath.clean(path);
        if (clean == null) throw new IllegalArgumentException("not a path in this source: " + path);
        return clean;
    }

    /** What a link leads to, or null if it leads out of the server's top folder. */
    static String target(String link, String target) {
        StringBuilder path = new StringBuilder(target.startsWith("/") ? "" : FilePath.parent(link));
        for (String n : target.split("/")) {
            if (n.isEmpty() || n.equals(".")) continue;
            if (n.equals("..")) {
                int slash = path.lastIndexOf("/");
                if (slash < 0) return null;
                path.setLength(slash);
            } else {
                if (path.length() == 0 || path.charAt(path.length() - 1) != '/') path.append('/');
                path.append(n);
            }
        }
        return path.length() == 0 ? "/" : path.toString();
    }

    static String quoted(String path) {
        return "“" + FilePath.name(path) + "”";
    }

    static SourceException missing(String path) {
        return new SourceException(Kind.NOT_FOUND, quoted(path) + " isn't there any more.");
    }

    static SourceException exists(String path) {
        return new SourceException(Kind.EXISTS, quoted(path) + " is there already.");
    }

    static SourceException notEmpty(String path) {
        return new SourceException(Kind.EXISTS, "The folder " + quoted(path) + " isn't empty.");
    }

    static SourceException isFolder(String path) {
        return new SourceException(Kind.UNSUPPORTED, quoted(path) + " is a folder.");
    }

    static SourceException changed(String path) {
        return new SourceException(Kind.DAMAGED, quoted(path) + " was changed on the server meanwhile.");
    }

    static SourceException cut(String path) {
        return new SourceException(Kind.DAMAGED, quoted(path) + " didn't arrive completely on the server.");
    }

    static boolean same(FileItem a, FileItem b) {
        return a != null && b != null && a.size == b.size && a.modified == b.modified;
    }
}
