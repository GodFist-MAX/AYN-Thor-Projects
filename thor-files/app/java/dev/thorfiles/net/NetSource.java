package dev.thorfiles.net;

import dev.thorfiles.fs.Can;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.FileSink;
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
import java.util.function.Consumer;

/** What all servers have in common. Making one of these opens no connection; the first call does. */
abstract class NetSource implements FileSource {
    enum Left { GONE, NOTHING_THERE, STILL_THERE }

    /** One try to remove what an upload left behind. */
    interface Removal {
        Left run() throws IOException;
    }

    final Server server;
    final Logins logins;
    private volatile boolean closed;
    /** Whether a folder that looks empty can be deleted without losing anything. Null: not tried yet. */
    private volatile Boolean safe;

    NetSource(Server server, Logins logins) {
        this.server = server.copy();
        this.logins = logins;
    }

    @Override
    public String id() {
        return server.id;
    }

    @Override
    public String name() {
        return server.label();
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
    public Space space(String path, Stop stop) throws IOException {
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

    /** How many connections are open now. */
    abstract int connections();

    /** The password, or the question for it. Only for servers with an account. */
    char[] password() throws IOException {
        return password(server, logins);
    }

    static char[] password(Server server, Logins logins) throws IOException {
        char[] p = logins.password(server);
        if (p == null) throw Question.password(server, false);
        return p;
    }

    /** Whether something else is at the place where {@code from} should go. */
    boolean taken(String from, String to, Stop stop) throws IOException {
        if (stat(to, stop) == null) return false;
        // Where only the case differs and the server doesn't tell these names apart, the file found is the one to rename.
        return !from.equalsIgnoreCase(to) || lists(to, stop);
    }

    /** Whether this path is in the list of its folder. */
    private boolean lists(String path, Stop stop) throws IOException {
        boolean[] found = {false};
        list(FilePath.parent(path), item -> found[0] |= item.path.equals(path), stop);
        return found[0];
    }

    // --- Deleting folders

    /** @param odd called for everything in the folder that has no name for this app, such as one with a slash in it */
    void list(String folder, Consumer<FileItem> out, Runnable odd, Stop stop) throws IOException {
        list(folder, out, stop);
    }

    void needEmpty(String folder, Stop stop) throws IOException {
        boolean[] some = {false, false};
        list(folder, item -> some[0] = true, () -> some[1] = true, stop);
        if (some[0]) throw notEmpty(folder);
        if (some[1]) {
            throw new SourceException(Kind.EXISTS, "Something in " + quoted(folder) + " has a name that can't be shown here, so the folder stays.");
        }
    }

    /** Deletes a folder, and everything in it if that is the server's way. */
    interface Remover {
        void remove(String folder, Stop stop) throws IOException;
    }

    /**
     * Deletes a folder only if nothing is in it, on a server that may delete everything in it as well. A list alone
     * doesn't tell that: nginx leaves out every name with a dot at its start, and would delete those files too.
     */
    void deleteEmpty(String folder, Remover remover, Stop stop) throws IOException {
        needEmpty(folder, stop);
        if (!Boolean.TRUE.equals(safe)) {
            if (safe == null) safe = tryOut(folder, remover, stop);
            if (!safe) {
                throw new SourceException(Kind.UNSUPPORTED,
                    "This server doesn't show hidden files. There may be some in " + quoted(folder) + ", so the folder stays.");
            }
            needEmpty(folder, stop);
        }
        remover.remove(folder, stop);
    }

    /**
     * Finds out with hidden folders of its own whether this server would delete things that nobody has seen: whether it
     * leaves them out of its lists, and then doesn't mind that a folder has some.
     */
    private boolean tryOut(String folder, Remover remover, Stop stop) throws IOException {
        String outer = FilePath.join(folder, FileSink.partName()), inner = FilePath.join(outer, FileSink.partName());
        boolean tidy = false;
        try {
            makeFolder(outer, stop);
            boolean good = lists(outer, stop);
            if (!good) {
                makeFolder(inner, stop);
                good = refuses(outer, remover, stop);
                if (good) remover.remove(inner, stop);
            }
            // If it can't go without the other one either, that wasn't the reason, and nobody knows more than before.
            if (good) remover.remove(outer, stop);
            tidy = true;
            return good;
        } catch (SourceException e) {
            if (e.kind == Kind.OFFLINE || e.kind == Kind.SIGN_IN || e.kind == Kind.NO_SPACE) throw e;
            throw new SourceException(e.kind, "There may be hidden files in " + quoted(folder) + ". The app couldn't find out, so the folder stays.", e);
        } finally {
            if (!tidy) {
                sweep(() -> {
                    refuses(inner, remover, Stop.NEVER);
                    refuses(outer, remover, Stop.NEVER);
                    return stat(outer, Stop.NEVER) == null ? Left.GONE : Left.STILL_THERE;
                }, true);
            }
        }
    }

    private static boolean refuses(String folder, Remover remover, Stop stop) throws IOException {
        try {
            remover.remove(folder, stop);
            return false;
        } catch (SourceException e) {
            if (e.kind == Kind.OFFLINE || e.kind == Kind.SIGN_IN) throw e;
            return true;
        }
    }

    /** What {@link #swap} needs from a server. */
    interface Mover {
        boolean there(String path) throws IOException;

        /** Fails if something is at the new place. */
        void move(String from, String to) throws IOException;

        void remove(String path) throws IOException;
    }

    /**
     * Gives a finished file its real name, on a server that doesn't rename over a file. An old file with that name steps
     * aside first, under a name that shows, and comes back if the new one can't take its place.
     */
    void swap(String part, String path, boolean replace, Mover m) throws IOException {
        if (!m.there(path)) {
            try {
                m.move(part, path);
            } catch (IOException e) {
                if (m.there(path)) throw exists(path);
                throw e;
            }
            return;
        }
        if (!replace) throw exists(path);
        String aside = path + " (old)";
        for (int i = 2; m.there(aside); i++) aside = path + " (old " + i + ")";
        String old = aside;
        m.move(path, old);
        boolean placed = false;
        try {
            m.move(part, path);
            placed = true;
        } finally {
            if (!placed) {
                sweep(() -> {
                    if (!m.there(old)) return Left.GONE;
                    if (m.there(path)) return Left.STILL_THERE;
                    m.move(old, path);
                    return Left.GONE;
                }, true);
            }
        }
        sweep(() -> {
            if (!m.there(old)) return Left.GONE;
            m.remove(old);
            return Left.GONE;
        }, true);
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
