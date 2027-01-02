package dev.thorfiles.net;

import dev.thorfiles.fs.Can;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.FileSink;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.Space;
import dev.thorfiles.fs.Stop;
import java.io.Closeable;
import java.io.IOException;
import java.nio.channels.SeekableByteChannel;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

/**
 * A server as the rest of the app knows it, for as long as it is in the list. The source behind it speaks the server's
 * language. After a change in its settings the next call gets a new one, and what still runs comes to its end.
 */
final class ServerSource implements FileSource {
    private final Logins logins;
    private final List<NetSource> before = new ArrayList<>();
    private volatile NetSource now;

    ServerSource(Server server, Logins logins) {
        this.logins = logins;
        now = make(server);
    }

    private NetSource make(Server s) {
        switch (s.kind) {
            case SMB: return new SmbSource(s, logins);
            case FTP: return new FtpSource(s, logins);
            case SFTP: return new SftpSource(s, logins);
            case WEBDAV: return new DavSource(s, logins);
            default: throw new AssertionError(s.kind);
        }
    }

    /** The settings are different, or there is a new password. */
    synchronized void use(Server s) {
        before.removeIf(old -> old.connections() == 0);
        before.add(now);
        now = make(s);
    }

    /** Ends all connections. The next call opens one again. */
    void disconnect() {
        List<NetSource> old;
        synchronized (this) {
            use(now.server);
            old = new ArrayList<>(before);
            before.clear();
        }
        for (NetSource s : old) s.close();
    }

    synchronized boolean connected() {
        int n = now.connections();
        for (NetSource s : before) n += s.connections();
        return n > 0;
    }

    /** Where the server puts this user. Needs a connection. */
    String home(Stop stop) throws IOException {
        String home = FilePath.clean(now.home(stop));
        return home == null ? "/" : home;
    }

    @Override
    public synchronized void close() {
        for (NetSource s : before) s.close();
        before.clear();
        now.close();
    }

    // Everything else is for the source behind it.

    @Override
    public String id() {
        return now.id();
    }

    @Override
    public String name() {
        return now.name();
    }

    @Override
    public Set<Can> can() {
        return now.can();
    }

    @Override
    public FileItem stat(String path, Stop stop) throws IOException {
        return now.stat(path, stop);
    }

    @Override
    public void list(String folder, Consumer<FileItem> out, Stop stop) throws IOException {
        now.list(folder, out, stop);
    }

    @Override
    public SeekableByteChannel open(String path, Stop stop) throws IOException {
        return now.open(path, stop);
    }

    @Override
    public FileSink write(String path, long size, boolean replace, Stop stop) throws IOException {
        return now.write(path, size, replace, stop);
    }

    @Override
    public void makeFolder(String path, Stop stop) throws IOException {
        now.makeFolder(path, stop);
    }

    @Override
    public void move(String from, String to, Stop stop) throws IOException {
        now.move(from, to, stop);
    }

    @Override
    public boolean copyInside(String from, String to, Stop stop) throws IOException {
        return now.copyInside(from, to, stop);
    }

    @Override
    public void delete(String path, Stop stop) throws IOException {
        now.delete(path, stop);
    }

    @Override
    public void setTime(String path, long modified, Stop stop) throws IOException {
        now.setTime(path, modified, stop);
    }

    @Override
    public Space space(String path, Stop stop) throws IOException {
        return now.space(path, stop);
    }

    @Override
    public Closeable watch(String folder, Runnable changed) throws IOException {
        return now.watch(folder, changed);
    }

    @Override
    public String volume(String path) {
        return now.volume(path);
    }

    @Override
    public String follow(String link, Stop stop) throws IOException {
        return now.follow(link, stop);
    }
}
