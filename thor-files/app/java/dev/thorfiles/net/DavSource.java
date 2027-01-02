package dev.thorfiles.net;

import dev.thorfiles.fs.Can;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.FileSink;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.SourceException.Kind;
import dev.thorfiles.fs.Space;
import dev.thorfiles.fs.Stop;
import java.io.IOException;
import java.nio.channels.SeekableByteChannel;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** A server with WebDAV, such as Nextcloud or a network drive. */
public final class DavSource extends NetSource {
    private static final String ASK = "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<propfind xmlns=\"DAV:\"><prop>"
        + "<resourcetype/><getcontentlength/><getlastmodified/><getetag/></prop></propfind>";
    private static final String ASK_SPACE = ASK.replace("<getetag/>", "<quota-available-bytes/><quota-used-bytes/>");
    private static final Pattern RANGE = Pattern.compile("bytes (\\d+)-(\\d+)/(\\d+|\\*)");
    private static final Pattern ADDRESS = Pattern.compile("(?i)(https?://[^/?#]*)?(/[^?#]*)?(?:[?#].*)?");
    /** After a jump, this much is asked for at first. Asking for everything would cost the connection at the next jump. */
    private static final long STEP = 1 << 20;
    private static final long MOST = 64 << 20;

    private final Http http;
    /** The folder on the server that is "/" here, without a slash at its end. Null until the server has confirmed it. */
    private volatile String base;
    private volatile boolean space;
    /** Whether the server takes the time of a file. Null: not tried yet. */
    private volatile Boolean times;

    public DavSource(Server server, Logins logins) {
        super(server, logins);
        http = new Http(this.server, logins);
    }

    @Override
    public Set<Can> can() {
        Set<Can> can = EnumSet.of(Can.WRITE, Can.MOVE, Can.COPY_INSIDE, Can.FAR);
        if (space) can.add(Can.SPACE);
        if (Boolean.TRUE.equals(times)) can.add(Can.SET_TIME);
        return Collections.unmodifiableSet(can);
    }

    // --- Addresses

    /** The part of an address after the host, with every sign written in the same way. */
    private static String normal(String path) {
        StringBuilder out = new StringBuilder();
        for (String part : path.split("/")) if (!part.isEmpty()) out.append('/').append(Names.escape(Names.unescape(part)));
        return out.toString();
    }

    private static boolean isIn(List<String> folder, List<String> names) {
        return names.size() > folder.size() && names.subList(0, folder.size()).equals(folder);
    }

    private static List<String> names(String path) {
        List<String> names = new ArrayList<>();
        for (String part : path.split("/")) if (!part.isEmpty()) names.add(Names.unescape(part));
        return names;
    }

    private String address(String path, boolean folder, Stop stop) throws IOException {
        String p = base(stop) + (path.equals("/") ? "" : Names.escape(path));
        return folder || p.isEmpty() ? p + "/" : p;
    }

    /** Finds out at the first contact whether WebDAV is there, and follows the server to the right folder. */
    private String base(Stop stop) throws IOException {
        String known = base;
        if (known != null) return known;
        String at = normal(server.base);
        for (int i = 0; i < 4; i++) {
            try (Http.Answer a = http.ask(propfind(at + "/", ASK_SPACE, 0), stop)) {
                if (a.status == 207) {
                    try (Wire.Hold hold = new Wire.Hold(stop, a::cut)) {
                        DavAnswer.read(a.body, e -> space |= e.free >= 0 && e.used >= 0);
                    } catch (IOException e) {
                        throw explain(e, stop);
                    }
                    base = at;
                    return at;
                }
                if (a.status / 100 != 3) throw refused(a, "/");
                at = elsewhere(a.header("Location"));
            }
        }
        throw new SourceException(Kind.UNSUPPORTED, "The server sends this app in circles.");
    }

    /** Only inside the same server: the password must not go anywhere else. */
    private String elsewhere(String location) throws IOException {
        Matcher m = ADDRESS.matcher(location == null ? "" : location.trim());
        if (!m.matches() || m.group(1) == null && m.group(2) == null) {
            throw new SourceException(Kind.UNSUPPORTED, "The server sends this app somewhere else but doesn't say where.");
        }
        String origin = m.group(1);
        if (origin != null && !origin.equalsIgnoreCase(http.origin()) && !origin.equalsIgnoreCase(http.origin() + port())) {
            throw new SourceException(Kind.UNSUPPORTED,
                "The server wants to be reached at another address: " + origin.toLowerCase(Locale.ROOT));
        }
        return normal(m.group(2) == null ? "" : m.group(2));
    }

    private String port() {
        return ":" + server.realPort();
    }

    // --- Requests

    private static Http.Request propfind(String address, String body, int depth) {
        Http.Request r = new Http.Request("PROPFIND", address).with("Depth", Integer.toString(depth))
            .body("application/xml; charset=utf-8", body);
        r.patience = Wire.SLOW;
        return r;
    }

    /** A request without a body whose answer is only its status. */
    private void order(Http.Request r, String path, Stop stop) throws IOException {
        r.patience = Wire.SLOW;
        try (Http.Answer a = http.ask(r, stop)) {
            // 207: a part of it failed, and the list in the answer says which one.
            if (a.status / 100 != 2 || a.status == 207) throw refused(a, path);
        }
    }

    private SourceException refused(Http.Answer a, String path) {
        String file = path.equals("/") ? "this folder" : quoted(path);
        switch (a.status) {
            case 401: return new SourceException(Kind.SIGN_IN, "This server lets nobody in without an account.");
            case 403: return new SourceException(Kind.DENIED, "The server doesn't allow this for " + file + ".");
            case 404: return base == null
                ? new SourceException(Kind.NOT_FOUND, "There is no WebDAV folder at this address.") : missing(path);
            case 405:
            case 501: return new SourceException(Kind.UNSUPPORTED, base == null
                ? "This address has no WebDAV folder." : "The server can't do this with " + file + ".");
            case 409: return missing(FilePath.parent(path) == null ? path : FilePath.parent(path));
            case 207: return new SourceException(Kind.DENIED,
                "The server couldn't do this with everything in " + file + ". Something may be in there that it doesn't show, such as a link.");
            case 412: return exists(path);
            case 413: return new SourceException(Kind.TOO_BIG, "The server takes no file as big as " + file + ".");
            case 400:
            case 414: return new SourceException(Kind.BAD_NAME, "The server doesn't take the name of " + file + ".");
            case 423: return new SourceException(Kind.DENIED, file + " is in use by somebody else.");
            case 507: return new SourceException(Kind.NO_SPACE, "The server has no space left.");
            case 429:
            case 502:
            case 503:
            case 504: return new SourceException(Kind.OFFLINE, name() + " is busy or off (" + a.status + ").");
            default: return base == null
                ? new SourceException(Kind.UNSUPPORTED, "This address has no WebDAV folder (" + a.status + ").")
                : new SourceException(Kind.DENIED, "The server can't do this with " + file + " (" + a.status + ").");
        }
    }

    private DavAnswer.Entry entry(String path, String body, Stop stop) throws IOException {
        DavAnswer.Entry[] found = {null};
        for (boolean folder = path.equals("/"); ; folder = true) {
            try (Http.Answer a = http.ask(propfind(address(path, folder, stop), body, 0), stop)) {
                if (a.status == 404) return null;
                // Some servers want a slash at the end of a folder's address, and send the app there.
                if (a.status / 100 == 3 && !folder) continue;
                if (a.status != 207) throw refused(a, path);
                try (Wire.Hold hold = new Wire.Hold(stop, a::cut)) {
                    DavAnswer.read(a.body, e -> {
                        if (found[0] == null) found[0] = e;
                    });
                }
                return found[0] == null || found[0].status == 404 ? null : found[0];
            } catch (IOException e) {
                throw explain(e, stop);
            }
        }
    }

    private static FileItem item(String path, DavAnswer.Entry e) {
        return e.folder ? FileItem.folder(path, e.modified) : FileItem.file(path, e.size, e.modified);
    }

    // --- The source

    @Override
    public FileItem stat(String path, Stop stop) throws IOException {
        String p = clean(path);
        DavAnswer.Entry e = entry(p, ASK, stop);
        return e == null ? null : item(p, e);
    }

    @Override
    public void list(String folder, Consumer<FileItem> out, Stop stop) throws IOException {
        list(folder, out, () -> { }, stop);
    }

    @Override
    void list(String folder, Consumer<FileItem> out, Runnable odd, Stop stop) throws IOException {
        String f = clean(folder);
        for (int i = 1;; i++) {
            try {
                listOnce(f, out, odd, stop);
                return;
            } catch (DavAnswer.BrokenOff e) {
                if (i == 6) throw e;
                Wire.pause(100L * i, stop);
            }
        }
    }

    private void listOnce(String f, Consumer<FileItem> out, Runnable odd, Stop stop) throws IOException {
        try (Http.Answer a = http.ask(propfind(address(f, true, stop), ASK, 1), stop)) {
            if (a.status != 207) throw refused(a, f);
            List<String> own = names(address(f, true, stop));
            try (Wire.Hold hold = new Wire.Hold(stop, a::cut)) {
                AtomicReference<List<String>> top = new AtomicReference<>();
                DavAnswer.read(a.body, e -> {
                    Matcher m = ADDRESS.matcher(e.href);
                    if (!m.matches()) {
                        odd.run();
                        return;
                    }
                    List<String> names = names(m.group(2) == null ? "" : m.group(2));
                    // The folder itself comes first. Behind another server it can have another address there.
                    if (top.get() == null) top.set(isIn(own, names) ? own : names);
                    if (names.equals(top.get())) {
                        if (!e.folder && e.status == 0) throw new SourceException(Kind.UNSUPPORTED, quoted(f) + " is no folder.");
                        return;
                    }
                    String name = isIn(top.get(), names) && names.size() == top.get().size() + 1 ? names.get(names.size() - 1) : "";
                    if (FilePath.isName(name)) out.accept(item(FilePath.join(f, name), e));
                    else odd.run();
                });
                // Every server names at least the folder itself. One that doesn't hasn't said that it is empty.
                if (top.get() == null) throw new SourceException(Kind.UNSUPPORTED, "The server's list of files isn't complete.");
            }
        } catch (IOException e) {
            throw explain(e, stop);
        }
    }

    @Override
    public SeekableByteChannel open(String path, Stop stop) throws IOException {
        String p = clean(path);
        DavAnswer.Entry e = entry(p, ASK, stop);
        if (e == null) throw missing(p);
        if (e.folder) throw isFolder(p);
        return new StreamChannel(new Reader(p, item(p, e), stop), http.pool, e.size, stop);
    }

    private final class Reader implements StreamChannel.Feed {
        private final String path;
        private final FileItem first;
        private final Stop stop;
        private String tag;
        private boolean begun;
        private long step = -1;

        Reader(String path, FileItem first, Stop stop) {
            this.path = path;
            this.first = first;
            this.stop = stop;
        }

        @Override
        public StreamChannel.Part from(long position, boolean jumped) throws IOException {
            if (begun) same();
            if (jumped && first.size > 0) step = STEP;
            else if (step > 0) step = Math.min(MOST, step * 2);
            long end = step > 0 ? Math.min(first.size, position + step) : first.size;
            Http.Request r = new Http.Request("GET", address(path, false, stop));
            if (position > 0 || step > 0) r.with("Range", "bytes=" + position + "-" + (step > 0 ? end - 1 : ""));
            Http.Answer a = http.ask(r, stop);
            boolean good = false;
            try {
                StreamChannel.Part part = part(a, position, end);
                begun = good = true;
                return part;
            } finally {
                if (!good) a.close();
            }
        }

        private StreamChannel.Part part(Http.Answer a, long position, long end) throws IOException {
            if (a.status == 404) throw missing(path);
            if (a.status == 416) throw changed(path);
            if (a.status != 200 && a.status != 206) throw refused(a, path);
            String now = a.header("ETag");
            // "W/" only says that the file is very new.
            if (now != null && now.startsWith("W/")) now = now.substring(2);
            if (tag != null && now != null && !tag.equals(now)) throw changed(path);
            if (now != null) tag = now;
            if (a.status == 200) {
                // The server sends the whole file, whatever was asked for.
                if (first.size >= 0 && a.length() >= 0 && a.length() != first.size) throw changed(path);
                return new Body(a, 0, first.size);
            }
            Matcher m = RANGE.matcher(a.headers.getOrDefault("Content-Range", ""));
            if (!m.matches() || FtpList.number(m.group(1)) != position) {
                throw new SourceException(Kind.UNSUPPORTED, "This server can't send a part of a file.");
            }
            if (first.size >= 0 && !m.group(3).equals("*") && FtpList.number(m.group(3)) != first.size) throw changed(path);
            long last = FtpList.number(m.group(2)) + 1;
            return new Body(a, position, end < 0 ? last : Math.min(end, last));
        }

        /** Only needed where the server gives no tag to compare. */
        @Override
        public void same() throws IOException {
            if (tag == null && !NetSource.same(first, stat(path, stop))) throw changed(path);
        }

        @Override
        public IOException explain(IOException e) {
            return DavSource.this.explain(e, stop);
        }
    }

    private static final class Body extends StreamChannel.Part {
        private final Http.Answer answer;

        Body(Http.Answer answer, long start, long end) {
            super(answer.body, start, end);
            this.answer = answer;
        }

        @Override
        void finish() {
            answer.close();
        }

        @Override
        void leave() {
            answer.close();
        }

        @Override
        void cut() {
            answer.cut();
        }
    }

    @Override
    public FileSink write(String path, long size, boolean replace, Stop stop) throws IOException {
        String p = clean(path);
        FileItem there = stat(p, stop);
        if (there != null && (!replace || there.folder)) throw exists(p);
        String part = FilePath.join(FilePath.parent(p), FileSink.partName());
        Http.Upload up = http.upload(new Http.Request("PUT", address(part, false, stop)), size, stop);
        Http.Answer no = up.refused();
        if (no == null) return new Sink(up, p, part, size, replace, stop);
        try (Http.Answer a = no) {
            throw why(a, p);
        } finally {
            up.close();
        }
    }

    /** The servers don't agree on how to say that the folder is missing. */
    private SourceException why(Http.Answer a, String path) throws IOException {
        if (a.status != 413 && a.status != 507 && stat(FilePath.parent(path), Stop.NEVER) == null) {
            return missing(FilePath.parent(path));
        }
        return a.status == 409
            ? new SourceException(Kind.DENIED, "The server doesn't take " + quoted(path) + ".") : refused(a, path);
    }

    private final class Sink extends FileSink {
        private final Http.Upload up;
        private final String path;
        private final String part;
        private final long size;
        private final boolean replace;
        private final Stop stop;
        private long time = -1;
        private boolean ended;
        private boolean lost;

        Sink(Http.Upload up, String path, String part, long size, boolean replace, Stop stop) {
            this.up = up;
            this.path = path;
            this.part = part;
            this.size = size;
            this.replace = replace;
            this.stop = stop;
        }

        @Override
        public void write(int b) throws IOException {
            write(new byte[] {(byte) b}, 0, 1);
        }

        @Override
        public void write(byte[] b, int from, int length) throws IOException {
            if (ended) throw new IOException("Closed");
            try {
                up.write(b, from, length);
            } catch (IOException e) {
                if (up.refused() != null) throw why(up.refused(), path);
                lost = true;
                throw e;
            }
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
                if (up.count() < size) throw cut(path);
                try (Http.Answer a = up.finish()) {
                    if (a.status / 100 != 2) throw why(a, path);
                }
                Boolean takes = times;
                if (time >= 0 && !Boolean.FALSE.equals(takes)) sendTime(part, time, stop);
                else if (takes == null) times = tryTime(part, stop);
                FileItem there = stat(part, stop);
                if (there == null || there.size >= 0 && there.size != up.count()) throw cut(path);
                if (time >= 0 && takes == null) times = Math.abs(there.modified - time) <= 2000;
                place(part, path, false, replace, stop);
                placed = true;
            } catch (IOException e) {
                lost = Wire.lost(e);
                throw e;
            } finally {
                up.close();
                if (!placed) discard(part, !lost);
            }
        }

        @Override
        public void close() {
            if (ended) return;
            ended = true;
            up.close();
            discard(part, !lost);
        }
    }

    private void discard(String part, boolean now) {
        sweep(() -> {
            try (Http.Answer a = http.ask(new Http.Request("DELETE", address(part, false, Stop.NEVER)), Stop.NEVER)) {
                return a.status / 100 == 2 ? Left.GONE : a.status == 404 ? Left.NOTHING_THERE : Left.STILL_THERE;
            }
        }, now);
    }

    private void place(String from, String to, boolean folder, boolean replace, Stop stop) throws IOException {
        order(new Http.Request("MOVE", address(from, folder, stop))
            .with("Destination", http.origin() + address(to, folder, stop)).with("Overwrite", replace ? "T" : "F"), to, stop);
    }

    @Override
    public void makeFolder(String path, Stop stop) throws IOException {
        String p = clean(path);
        // Some servers say yes to a folder that is there already.
        if (stat(p, stop) != null) throw exists(p);
        try (Http.Answer a = http.ask(new Http.Request("MKCOL", address(p, true, stop)), stop)) {
            if (a.status / 100 == 2) return;
            if (a.status == 405) throw exists(p);
            throw why(a, p);
        }
    }

    @Override
    public void move(String from, String to, Stop stop) throws IOException {
        String f = clean(from), t = clean(to);
        if (f.equals(t)) return;
        FileItem item = stat(f, stop);
        if (item == null) throw missing(f);
        if (taken(f, t, stop)) throw exists(t);
        if (stat(FilePath.parent(t), stop) == null) throw missing(FilePath.parent(t));
        try {
            place(f, t, item.folder, false, stop);
        } catch (SourceException e) {
            if (e.kind != Kind.EXISTS || !f.equalsIgnoreCase(t)) throw e;
            // Only the case differs, and this server finds the file itself at its new name. So it goes through a third,
            // and a stop can't leave it there.
            String between = t + " (new name)";
            place(f, between, item.folder, false, Stop.NEVER);
            try {
                place(between, t, item.folder, false, Stop.NEVER);
            } catch (IOException e2) {
                place(between, f, item.folder, false, Stop.NEVER);
                throw e2;
            }
        }
    }

    @Override
    public boolean copyInside(String from, String to, Stop stop) throws IOException {
        String f = clean(from), t = clean(to);
        FileItem item = stat(f, stop);
        if (item == null) throw missing(f);
        if (item.folder) return false;
        if (stat(t, stop) != null) throw exists(t);
        String part = FilePath.join(FilePath.parent(t), FileSink.partName());
        boolean placed = false;
        try {
            Http.Request r = new Http.Request("COPY", address(f, false, stop))
                .with("Destination", http.origin() + address(part, false, stop)).with("Overwrite", "F");
            // The answer comes when the server is done, and that takes its time for a big file.
            r.patience = Wire.LONG;
            try (Http.Answer a = http.ask(r, stop)) {
                if (a.status == 405 || a.status == 501 || a.status == 502) return false;
                if (a.status / 100 != 2 || a.status == 207) throw why(a, t);
            }
            FileItem there = stat(part, stop);
            if (there == null || there.size != item.size) throw cut(t);
            place(part, t, false, false, stop);
            placed = true;
            return true;
        } finally {
            if (!placed) discard(part, false);
        }
    }

    @Override
    public void delete(String path, Stop stop) throws IOException {
        String p = clean(path);
        FileItem item = stat(p, stop);
        if (item == null) throw missing(p);
        if (item.folder) deleteEmpty(p, this::removeFolder, stop);
        else order(new Http.Request("DELETE", address(p, false, stop)), p, stop);
    }

    /** With everything in it. */
    void removeFolder(String path, Stop stop) throws IOException {
        order(new Http.Request("DELETE", address(path, true, stop)), path, stop);
    }

    // --- Times and space

    /** Nextcloud, ownCloud and rclone take a file's time in this way. WebDAV itself has none. */
    private boolean sendTime(String path, long modified, Stop stop) throws IOException {
        Http.Request r = new Http.Request("PROPPATCH", address(path, false, stop)).body("application/xml; charset=utf-8",
            "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<propertyupdate xmlns=\"DAV:\"><set><prop><lastmodified>"
            + Math.floorDiv(modified, 1000L) + "</lastmodified></prop></set></propertyupdate>");
        try (Http.Answer a = http.ask(r, stop)) {
            if (a.status == 404) throw missing(path);
            return a.status / 100 == 2;
        }
    }

    /** Many servers only store the value, without any effect on the file. */
    private boolean timeIs(String path, long modified, Stop stop) throws IOException {
        FileItem now = stat(path, stop);
        return now != null && Math.abs(now.modified - modified) <= 2000;
    }

    private boolean tryTime(String path, Stop stop) throws IOException {
        long now = System.currentTimeMillis(), before = now - 7_777_000;
        if (!sendTime(path, before, stop) || !timeIs(path, before, stop)) return false;
        sendTime(path, now, stop);
        return true;
    }

    @Override
    public void setTime(String path, long modified, Stop stop) throws IOException {
        String p = clean(path);
        if (Boolean.FALSE.equals(times) || !sendTime(p, modified, stop) || times == null && !timeIs(p, modified, stop)) {
            throw new SourceException(Kind.UNSUPPORTED, "This server keeps its own times.");
        }
        times = true;
    }

    @Override
    public Space space(String path, Stop stop) throws IOException {
        DavAnswer.Entry e = entry(clean(path), ASK_SPACE, stop);
        return e == null || e.free < 0 || e.used < 0 || e.free + e.used == 0 ? null : new Space(e.free + e.used, e.free);
    }

    @Override
    int connections() {
        return http.connections();
    }

    @Override
    public void close() {
        super.close();
        http.close();
    }
}
