package dev.thorfiles.net;

import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.FileSink;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.SourceException.Kind;
import dev.thorfiles.fs.Stop;
import java.io.BufferedInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.channels.SeekableByteChannel;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;
import javax.net.ssl.SSLException;

/** A server with FTP, or FTP over TLS. */
public final class FtpSource extends NetSource implements Pool.Maker<FtpLink> {
    private interface Job<T> {
        T on(FtpLink link) throws IOException;
    }

    private interface LineTaker {
        void line(String line) throws IOException;
    }

    private static final int QUARTER = 15 * 60_000;

    private final Pool<FtpLink> pool = new Pool<>(4, this);
    /**
     * TLS 1.2 comes first: there, all connections for files can share the session of the control connection, which many
     * servers insist on. With TLS 1.3 a session works only once, and after an upload there is no new one.
     */
    private volatile String version = "TLSv1.2";
    /** LIST gives times in the server's time zone. This is the difference to UTC, once it is known. */
    private volatile Long zone;
    /** Whether "LIST -a" works here, which shows hidden files. Null: not known yet. */
    private volatile Boolean all;
    /** Where the links lead that were in the last lists. Empty if the server didn't say. */
    private final Map<String, String> links = Collections.synchronizedMap(new LinkedHashMap<String, String>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, String> eldest) {
            return size() > 1000;
        }
    });

    public FtpSource(Server server, Logins logins) {
        super(server, logins);
    }

    String versions() {
        return version;
    }

    @Override
    public FtpLink make(Stop stop) throws IOException {
        if (server.safety == Server.Safety.NONE && server.hasAccount() && !server.plainAccepted) {
            throw Question.unprotected(server);
        }
        if (server.hasAccount()) password();
        if (server.safety == Server.Safety.NONE) return new FtpLink(this, false, stop);
        String first = version;
        try {
            return new FtpLink(this, true, stop);
        } catch (SSLException e) {
            if (!first.equals("TLSv1.2")) throw unsafe(e, stop);
        }
        version = "TLSv1.3";
        try {
            return new FtpLink(this, true, stop);
        } catch (SSLException e) {
            version = first;
            throw unsafe(e, stop);
        }
    }

    private static IOException unsafe(SSLException e, Stop stop) throws IOException {
        stop.check();
        return new SourceException(Kind.UNSUPPORTED,
            "The encrypted connection didn't work. The server may offer only old encryption.", e);
    }

    @Override
    public boolean alive(FtpLink link) {
        return link.alive();
    }

    /** Whether another connection is signed in, so that the password is right. */
    boolean signedIn() {
        return pool.some();
    }

    /** @param again the call changes nothing, so that it can run once more if the connection breaks */
    private <T> T with(Stop stop, boolean again, Job<T> job) throws IOException {
        for (int n = 0;; n++) {
            FtpLink link = pool.take(stop);
            try (Wire.Hold hold = new Wire.Hold(stop, link::cut)) {
                return job.on(link);
            } catch (IOException e) {
                IOException known = explain(e, stop);
                if (!again || n > 0 || link.ready() || !Wire.lost(known)) throw known;
            } finally {
                back(link);
            }
        }
    }

    private void back(FtpLink link) {
        if (link.ready() && !link.spent()) pool.give(link);
        else pool.drop(link);
    }

    @Override
    public FileItem stat(String path, Stop stop) throws IOException {
        String p = clean(path);
        return with(stop, true, link -> stat(link, p));
    }

    private FileItem stat(FtpLink link, String path) throws IOException {
        if (path.equals("/")) {
            link.ask("NOOP");
            return FileItem.folder("/", -1);
        }
        if (link.has("MLST")) {
            FtpLink.Reply r = link.ask("MLST", path);
            if (r.code == 250) {
                FtpList.Entry e = null;
                for (String line : r.text.split("\n")) {
                    if (e == null && line.startsWith(" ")) e = FtpList.facts(line.substring(1));
                }
                if (e == null) {
                    // Some servers call the folder itself "cdir" here.
                    e = new FtpList.Entry();
                    e.folder = true;
                }
                if (!e.link) e.link = e.folder ? leadsAway(link, path) : e.open && e.size < 4096 && e.size != size(link, path);
                if (e.link) e.folder = false;
                return item(path, e);
            }
            if (r.code == 550 || r.code == 553) return nothing(r, path);
        }
        FtpLink.Reply r = link.ask("SIZE", path);
        if (r.code == 213) {
            long size = FtpList.number(r.text);
            FtpLink.Reply time = link.ask("MDTM", path);
            return new FileItem(path, false, links.containsKey(path), size,
                time.code == 213 ? FtpList.stamp(time.text) : -1);
        }
        if (folder(link, path)) return new FileItem(path, !leadsAway(link, path), leadsAway(link, path), -1, -1);
        if (r.code == 550) return nothing(r, path);
        FileItem[] found = {null};
        list(link, FilePath.parent(path), item -> {
            if (item.path.equals(path)) found[0] = item;
        }, () -> { });
        return found[0];
    }

    private static FileItem nothing(FtpLink.Reply r, String path) throws SourceException {
        if (r.words().toLowerCase(Locale.ROOT).contains("denied")) throw FtpLink.refused(r, path);
        return null;
    }

    /**
     * Whether a folder's path is really a link to one. The server's answer about a single path often hides that, and
     * nothing would be worse than to delete what is on the other side.
     */
    private boolean leadsAway(FtpLink link, String path) throws IOException {
        if (links.containsKey(path)) return true;
        String real = real(link, path);
        if (real == null || real.equals(path)) return false;
        String parent = real(link, FilePath.parent(path));
        return parent != null && !real.equals(FilePath.join(parent, FilePath.name(path)));
    }

    /** The folder that the server is in after going to this one, or null. */
    private static String real(FtpLink link, String path) throws IOException {
        link.folder = null;
        if (!folder(link, path)) return null;
        return link.where();
    }

    private static boolean folder(FtpLink link, String path) throws IOException {
        if (path.equals(link.folder)) return true;
        if (!link.ask("CWD", path).good()) return false;
        link.folder = path;
        return true;
    }

    @Override
    public void list(String folder, Consumer<FileItem> out, Stop stop) throws IOException {
        list(folder, out, () -> { }, stop);
    }

    @Override
    void list(String folder, Consumer<FileItem> out, Runnable odd, Stop stop) throws IOException {
        String f = clean(folder);
        boolean[] some = {false};
        try {
            with(stop, false, link -> {
                list(link, f, item -> {
                    some[0] = true;
                    out.accept(item);
                }, odd);
                return null;
            });
        } catch (IOException e) {
            if (some[0] || !Wire.lost(e)) throw e;
            with(stop, false, link -> {
                list(link, f, out, odd);
                return null;
            });
        }
    }

    private void list(FtpLink link, String folder, Consumer<FileItem> out, Runnable odd) throws IOException {
        synchronized (links) {
            links.keySet().removeIf(path -> FilePath.parent(path).equals(folder));
        }
        if (!link.has("MLST")) {
            lines(link, folder, out, odd);
            return;
        }
        read(link, link.transfer(0, "MLSD", folder), folder, line -> {
            FtpList.Entry e = FtpList.facts(line);
            if (e != null && FilePath.isName(e.name)) out.accept(item(FilePath.join(folder, e.name), e));
            else if (!(e == null ? FtpList.idle(line) : isDots(e.name))) odd.run();
        });
    }

    /** The folder itself and the one above it. */
    private static boolean isDots(String name) {
        return name.equals(".") || name.equals("..");
    }

    /** LIST without a path, because some servers take a path with * or [ as a pattern. */
    private void lines(FtpLink link, String folder, Consumer<FileItem> out, Runnable odd) throws IOException {
        if (!folder(link, folder)) {
            if (stat(link, folder) == null) throw missing(folder);
            throw new SourceException(Kind.DENIED, "The folder " + quoted(folder) + " can't be opened.");
        }
        List<FtpList.Entry> held = new ArrayList<>();
        boolean hold = zone == null;
        long now = System.currentTimeMillis();
        int[] count = {0};
        boolean[] strange = {false};
        LineTaker take = line -> {
            FtpList.Entry e = FtpList.line(line, now);
            if (e == null) {
                strange[0] |= !FtpList.idle(line);
                return;
            }
            count[0]++;
            if (!FilePath.isName(e.name)) strange[0] |= !isDots(e.name);
            else if (hold) held.add(e);
            else out.accept(item(FilePath.join(folder, e.name), e));
        };
        boolean wide = !Boolean.FALSE.equals(all);
        try {
            read(link, link.transfer(0, wide ? "LIST -a" : "LIST", null), folder, take);
        } catch (SourceException e) {
            if (!wide || !link.ready()) throw e;
            count[0] = 0;
            strange[0] = false;
        }
        if (wide && count[0] > 0) all = true;
        if (wide && count[0] == 0 && all == null) {
            // Nothing came, not even "." and "..": the server may have looked for a file called "-a".
            strange[0] = false;
            read(link, link.transfer(0, "LIST", null), folder, take);
            if (count[0] > 0) all = false;
        }
        if (strange[0]) odd.run();
        if (hold) {
            calibrate(link, folder, held);
            for (FtpList.Entry e : held) out.accept(item(FilePath.join(folder, e.name), e));
        }
    }

    private void read(FtpLink link, Socket data, String folder, LineTaker take) throws IOException {
        InputStream in = new BufferedInputStream(data.getInputStream(), 64 * 1024);
        for (String line; (line = link.line(in)) != null;) take.line(line);
        FtpLink.Reply r = link.finish();
        if (!r.good()) throw FtpLink.refused(r, folder);
    }

    /** Compares the time in the list with the exact one of the same file. */
    private void calibrate(FtpLink link, String folder, List<FtpList.Entry> entries) throws IOException {
        if (!link.has("MDTM")) {
            zone = 0L;
            return;
        }
        for (FtpList.Entry e : entries) {
            if (e.folder || e.link || e.day || e.modified < 0) continue;
            FtpLink.Reply r = link.ask("MDTM", FilePath.join(folder, e.name));
            long exact = r.code == 213 ? FtpList.stamp(r.text) : -1;
            if (exact < 0) return;
            long difference = exact - e.modified;
            long quarters = Math.round(difference / (double) QUARTER);
            if (Math.abs(difference - quarters * QUARTER) <= 90_000 && Math.abs(quarters) <= 14 * 4) {
                zone = quarters * QUARTER;
            }
            return;
        }
    }

    private FileItem item(String path, FtpList.Entry e) {
        if (e.link) links.put(path, e.target == null ? "" : e.target);
        Long z = zone;
        long time = e.modified < 0 || !e.local || z == null ? e.modified : e.modified + z;
        return new FileItem(path, e.folder, e.link, e.size, time);
    }

    @Override
    public String follow(String link, Stop stop) throws IOException {
        String p = clean(link);
        if (p.equals("/")) return null;
        String target = target(p, stop);
        if (target != null) return target;
        // The server may show only a part of its folders, so that the link's own text leads nowhere here.
        return with(stop, true, l -> {
            String real = real(l, p);
            l.folder = null;
            return real == null || real.equals(p) ? null : real;
        });
    }

    private String target(String link, Stop stop) throws IOException {
        String to = links.get(link);
        // Only the old kind of list says where a link leads.
        if (to == null || to.isEmpty()) {
            with(stop, true, l -> {
                lines(l, FilePath.parent(link), item -> { }, () -> { });
                return null;
            });
            to = links.get(link);
        }
        String target = to == null || to.isEmpty() ? null : target(link, to);
        return target != null && stat(target, stop) != null ? target : null;
    }

    /** What a file is that gets read. For a link, this is the file behind it. */
    private FileItem content(FtpLink link, String path) throws IOException {
        FileItem i = stat(link, path);
        if (i == null) throw missing(path);
        if (i.folder) throw isFolder(path);
        long size = size(link, path);
        if (i.link && size < 0) throw missing(path);
        return FileItem.file(path, size < 0 ? i.size : size, i.modified);
    }

    @Override
    public SeekableByteChannel open(String path, Stop stop) throws IOException {
        String p = clean(path);
        FileItem first = with(stop, true, link -> content(link, p));
        return new StreamChannel(new StreamChannel.Feed() {
            private boolean begun;

            @Override
            public StreamChannel.Part from(long position, boolean jumped) throws IOException {
                FtpLink link = pool.take(stop);
                boolean done = false;
                try (Wire.Hold hold = new Wire.Hold(stop, link::cut)) {
                    if ((begun || jumped) && !NetSource.same(first, content(link, p))) throw changed(p);
                    Socket data = link.transfer(position, "RETR", p);
                    begun = done = true;
                    return new Download(link, data.getInputStream(), position, first.size);
                } finally {
                    if (!done) back(link);
                }
            }

            @Override
            public void same() throws IOException {
                if (!NetSource.same(first, with(stop, true, link -> content(link, p)))) throw changed(p);
            }

            @Override
            public IOException explain(IOException e) {
                return FtpSource.this.explain(e, stop);
            }
        }, pool, first.size, stop);
    }

    private final class Download extends StreamChannel.Part {
        private final FtpLink link;

        Download(FtpLink link, InputStream in, long start, long end) {
            super(in, start, end);
            this.link = link;
        }

        @Override
        void finish() throws IOException {
            try {
                if (!link.finish().good()) throw new EOFException();
            } finally {
                back(link);
            }
        }

        @Override
        void leave() {
            link.abort();
            back(link);
        }

        @Override
        void cut() {
            link.cut();
        }
    }

    @Override
    public FileSink write(String path, long size, boolean replace, Stop stop) throws IOException {
        String p = clean(path);
        FileItem there = stat(p, stop);
        if (there != null && (!replace || there.folder)) throw exists(p);
        FtpLink link = pool.takeToWrite(stop);
        boolean done = false;
        try (Wire.Hold hold = new Wire.Hold(stop, link::cut)) {
            String part = FilePath.join(FilePath.parent(p), FileSink.partName());
            Sink sink;
            try {
                sink = new Sink(link, link.transfer(0, "STOR", part).getOutputStream(), p, part, size, replace, stop);
            } catch (SourceException e) {
                if (link.ready() && stat(link, FilePath.parent(p)) == null) throw missing(FilePath.parent(p));
                throw e;
            }
            done = true;
            return sink;
        } catch (IOException e) {
            throw explain(e, stop);
        } finally {
            if (!done) back(link);
        }
    }

    private final class Sink extends FileSink {
        private final FtpLink link;
        private final OutputStream out;
        private final String path;
        private final String part;
        private final long size;
        private final boolean replace;
        private final Stop stop;
        private final Wire.Hold hold;
        private final Wire.Guard guard;
        private long count;
        private long time = -1;
        private boolean ended;

        Sink(FtpLink link, OutputStream out, String path, String part, long size, boolean replace, Stop stop) {
            this.link = link;
            this.out = out;
            this.path = path;
            this.part = part;
            this.size = size;
            this.replace = replace;
            this.stop = stop;
            hold = new Wire.Hold(stop, link::cut);
            guard = new Wire.Guard(link::cut);
        }

        @Override
        public void write(int b) throws IOException {
            write(new byte[] {(byte) b}, 0, 1);
        }

        @Override
        public void write(byte[] b, int from, int length) throws IOException {
            if (ended) throw new IOException("Closed");
            guard.begin();
            try {
                out.write(b, from, length);
                count += length;
                pool.moved();
            } catch (IOException e) {
                throw why(e);
            } finally {
                guard.end();
            }
        }

        /** The server often says on the control connection why it stopped to read, such as a full disk. */
        private IOException why(IOException e) {
            if (stop.stopped()) return explain(e, stop);
            try {
                FtpLink.Reply r = link.finish();
                if (!r.good()) return FtpLink.refused(r, path);
            } catch (IOException ignored) {
                // The connection is gone, so the first error is the right one.
            }
            return explain(e, stop);
        }

        @Override
        public void setTime(long modified) {
            time = modified;
        }

        @Override
        public String part() {
            return part;
        }

        @Override
        public void commit() throws IOException {
            if (ended) throw new IOException("Closed");
            ended = true;
            boolean placed = false;
            try {
                FtpLink.Reply r = link.finish();
                if (!r.good()) throw FtpLink.refused(r, path);
                long there = size(link, part);
                if (count < size || there >= 0 && there != count) throw cut(path);
                if (time >= 0) sendTime(link, part, time);
                // From here on, a stop could leave the old file without its name.
                hold.close();
                stop.check();
                place(link, part, path, replace);
                placed = true;
            } catch (IOException e) {
                throw explain(e, stop);
            } finally {
                if (!placed) discard();
                end();
            }
        }

        @Override
        public void close() {
            if (ended) return;
            ended = true;
            discard();
            end();
        }

        private void end() {
            guard.close();
            hold.close();
            back(link);
        }

        private void discard() {
            if (!link.ready()) link.abort();
            remove(link, part);
        }
    }

    private void remove(FtpLink link, String file) {
        if (link.ready()) {
            try {
                link.ask("DELE", file);
                return;
            } catch (IOException e) {
                // Then on another connection.
            }
        }
        sweep(() -> {
            FtpLink.Reply r = with(Stop.NEVER, true, other -> other.ask("DELE", file));
            return r.good() ? Left.GONE : r.code / 100 == 5 ? Left.NOTHING_THERE : Left.STILL_THERE;
        }, false);
    }

    private static long size(FtpLink link, String path) throws IOException {
        FtpLink.Reply r = link.ask("SIZE", path);
        return r.code == 213 ? FtpList.number(r.text) : -1;
    }

    /** Gives a finished file its real name. An old file with that name stays until the new one is there. */
    private void place(FtpLink link, String part, String path, boolean replace) throws IOException {
        FileItem old = stat(link, path);
        if (old != null && (!replace || old.folder)) throw exists(path);
        FtpLink.Reply r = rename(link, part, path);
        if (r.good()) return;
        if (old == null) throw FtpLink.refused(r, path);
        // This server doesn't rename over a file.
        swap(part, path, true, new Mover() {
            @Override
            public boolean there(String p) throws IOException {
                return on(link, l -> stat(l, p)) != null;
            }

            @Override
            public void move(String from, String to) throws IOException {
                FtpLink.Reply r = on(link, l -> rename(l, from, to));
                if (!r.good()) throw FtpLink.refused(r, to);
            }

            @Override
            public void remove(String p) throws IOException {
                on(link, l -> l.ask("DELE", p));
            }
        });
    }

    /** Uses this connection as long as it works, and another one after that. */
    private <T> T on(FtpLink link, Job<T> job) throws IOException {
        return link.ready() ? job.on(link) : with(Stop.NEVER, true, job);
    }

    private static FtpLink.Reply rename(FtpLink link, String from, String to) throws IOException {
        FtpLink.Reply r = link.ask("RNFR", from);
        return r.code == 350 ? link.ask("RNTO", to) : r;
    }

    @Override
    public void makeFolder(String path, Stop stop) throws IOException {
        String p = clean(path);
        with(stop, false, link -> {
            FtpLink.Reply r = link.ask("MKD", p);
            if (r.good()) return null;
            if (stat(link, p) != null) throw exists(p);
            if (stat(link, FilePath.parent(p)) == null) throw missing(FilePath.parent(p));
            throw FtpLink.refused(r, p);
        });
    }

    @Override
    public void move(String from, String to, Stop stop) throws IOException {
        String f = clean(from), t = clean(to);
        if (f.equals(t)) return;
        if (taken(f, t, stop)) throw exists(t);
        with(stop, false, link -> {
            link.folder = null;
            FtpLink.Reply r = rename(link, f, t);
            if (r.good()) return null;
            if (stat(link, f) == null) throw missing(f);
            if (stat(link, FilePath.parent(t)) == null) throw missing(FilePath.parent(t));
            throw FtpLink.refused(r, t);
        });
    }

    @Override
    public void delete(String path, Stop stop) throws IOException {
        String p = clean(path);
        boolean folder = with(stop, false, link -> {
            FtpLink.Reply r = link.ask("DELE", p);
            if (r.good()) return false;
            FileItem item = stat(link, p);
            if (item == null) throw missing(p);
            if (!item.folder) throw FtpLink.refused(r, p);
            return true;
        });
        // Some servers delete a folder with everything in it.
        if (folder) deleteEmpty(p, this::removeFolder, stop);
    }

    private void removeFolder(String path, Stop stop) throws IOException {
        with(stop, false, link -> {
            if (!folder(link, "/")) link.folder = null;
            FtpLink.Reply r = link.ask("RMD", path);
            if (!r.good()) throw FtpLink.refused(r, path);
            return null;
        });
    }

    @Override
    public void setTime(String path, long modified, Stop stop) throws IOException {
        String p = clean(path);
        with(stop, true, link -> {
            if (sendTime(link, p, modified)) return null;
            if (stat(link, p) == null) throw missing(p);
            throw new SourceException(Kind.UNSUPPORTED, "This server keeps its own times.");
        });
    }

    private static boolean sendTime(FtpLink link, String path, long modified) throws IOException {
        return link.ask(link.has("MFMT") ? "MFMT" : "MDTM", FtpList.stamp(modified) + " " + path).good();
    }

    @Override
    public String home(Stop stop) throws IOException {
        return with(stop, true, link -> link.home);
    }

    @Override
    int connections() {
        return pool.open();
    }

    @Override
    public void close() {
        super.close();
        pool.close();
    }
}
