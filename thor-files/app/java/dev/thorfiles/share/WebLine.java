package dev.thorfiles.share;

import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Space;
import dev.thorfiles.fs.StoppedException;
import dev.thorfiles.net.Names;
import dev.thorfiles.net.Wire;
import dev.thorfiles.share.Request.Refusal;
import dev.thorfiles.ui.Texts;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The web page for one browser, one request after the other. */
final class WebLine implements Runnable {
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("EEE, dd MMM yyyy HH:mm:ss 'GMT'", Locale.US).withZone(ZoneOffset.UTC);
    private static final Pattern RANGE = Pattern.compile("bytes=(\\d{0,18})-(\\d{0,18})");
    private static final Pattern NUMBERS = Pattern.compile("(?:\\d{1,3}(?:\\.\\d{1,3}){3}|\\[[0-9a-fA-F:.]+]|localhost)(?::\\d{1,5})?");
    /** Nothing on the page comes from anywhere else, and no other page can hold it in a frame. */
    private static final String RULES = "default-src 'none'; style-src 'self'; script-src 'self'; img-src 'self'; connect-src 'self'; "
        + "form-action 'self'; frame-ancestors 'none'; base-uri 'none'";
    private static final int BLOCK = 256 * 1024, STEP = 90, LONG_FORM = 4 * 1024 * 1024;

    private final Sharing sharing;
    private final SharedFolder folder;
    private final Line line;
    private Request r;
    private Guest guest;
    /** Whether the guest showed the code with this request itself, so that no other page can have sent it. */
    private boolean code;
    private boolean keep, sent;

    WebLine(Sharing sharing, Line line) {
        this.sharing = sharing;
        this.folder = sharing.folder;
        this.line = line;
    }

    @Override
    public void run() {
        try {
            if (sharing.plan.certificate != null) {
                if (line.plain()) {
                    elsewhere();
                    return;
                }
                line.secure(sharing.plan.certificate);
            }
            do {
                line.allow(30);
            } while (one());
        } catch (IOException | RuntimeException e) {
            // The browser is gone, or the sharing has ended.
        }
    }

    /** Browsers start without TLS when somebody types the address without "https://". They get the right one. */
    private void elsewhere() throws IOException {
        keep = false;
        r = Request.read(line);
        // Not for good: next time, the sharing may be without TLS.
        if (r != null) head(303, null, 0, "Location", "https://" + line.at.host() + ":" + line.port() + "/");
        line.out.flush();
    }

    private boolean one() throws IOException {
        r = null;
        guest = null;
        sent = code = false;
        keep = true;
        try {
            r = Request.read(line);
            if (r == null) return false;
            keep = !r.old && !r.header("connection").toLowerCase(Locale.ROOT).contains("close");
            answer();
        } catch (StoppedException e) {
            throw e;
        } catch (IOException | RuntimeException e) {
            if (sent) throw e;
            fail(e);
        }
        line.out.flush();
        return !sent || r == null || !rest() ? false : keep;
    }

    private void fail(Exception e) throws IOException {
        int status = e instanceof Refusal ? ((Refusal) e).status : status(SourceException.kind(e));
        String say = e instanceof Refusal || e instanceof SourceException ? e.getMessage() : "The device couldn't do this.";
        // Without a request, or with one that only half arrived, nobody knows where the next one starts.
        if (r == null) keep = false;
        if (r != null && r.header("accept").contains("text/html")) page(status, Page.problem(sharing, guest, say));
        else text(status, say + "\n");
    }

    private static int status(SourceException.Kind k) {
        if (k == null) return 500;
        switch (k) {
            case NOT_FOUND:
                return 404;
            case DENIED:
            case LOCKED:
            case SIGN_IN:
                return 403;
            case EXISTS:
                return 409;
            case NO_SPACE:
                return 507;
            case TOO_BIG:
                return 413;
            case BAD_NAME:
                return 400;
            case OFFLINE:
                return 503;
            case UNSUPPORTED:
                return 501;
            default:
                return 500;
        }
    }

    /**
     * Takes what the browser still sends after the answer. Closing right away would throw the answer away on its side.
     * False if that is too much, and the connection has to end.
     */
    private boolean rest() throws IOException {
        if (r.body.ended()) return true;
        if (!r.header("expect").isEmpty()) return false;
        byte[] skip = new byte[64 * 1024];
        long until = System.nanoTime() + 5_000_000_000L;
        line.allow(10);
        while (System.nanoTime() < until) if (r.body.read(skip, 0, skip.length) < 0) return true;
        return false;
    }

    // --- Who it is and what it wants

    private void answer() throws IOException {
        boolean get = r.method.equals("GET") || r.method.equals("HEAD"), post = r.method.equals("POST"), put = r.method.equals("PUT");
        if (!get && !post && !put) throw new Refusal(405, "The page can't do that.");
        host();
        if (get && asset()) return;
        if (!get) origin();
        String path = r.path;
        if (post && path.equals("/in")) {
            signIn();
            return;
        }
        guest = who();
        if (guest == null) {
            enter(path.equals("/") ? 200 : 403, null, start(path));
            return;
        }
        line.guest = guest;
        if (get && path.equals("/left")) {
            // The page asks this by itself, so it doesn't count as use.
            send(200, "application/json", ("{\"left\":" + sharing.left() / 1000 + "}").getBytes(StandardCharsets.UTF_8));
            return;
        }
        sharing.used(guest);
        int i = path.indexOf('/', 1);
        String what = i < 0 ? path : path.substring(0, i), rest = i < 0 ? "/" : path.substring(i);
        if (get && path.equals("/")) to("/d/");
        else if (get && what.equals("/d")) list(rest);
        else if (get && what.equals("/f")) file(rest);
        else if (get && what.equals("/z")) zip(rest);
        else if (put && what.equals("/f")) put(rest);
        else if (post && what.equals("/d")) act(rest);
        else if (post && path.equals("/out")) signOut();
        else throw new Refusal(404, "There is nothing at this address.");
    }

    /** A page on the internet can give its own name this device's address. It would show its name here. */
    private void host() throws IOException {
        String h = r.header("host");
        if (h.isEmpty() && r.old || NUMBERS.matcher(h).matches()) return;
        List<String> all = sharing.webAddresses();
        throw new Refusal(421, "Open this address instead: " + (all.isEmpty() ? "the one on the device's screen" : all.get(0)));
    }

    /** Other pages can send forms to this one. The browser says where they come from. */
    private void origin() throws IOException {
        String o = r.header("origin"), site = r.header("sec-fetch-site");
        boolean own = o.isEmpty() || o.equals((sharing.plan.certificate == null ? "http://" : "https://") + r.header("host"));
        if (!own || !site.isEmpty() && !site.equals("same-origin") && !site.equals("none")) throw new Refusal(403, "This came from another page.");
    }

    private Guest who() throws IOException {
        Guest g = sharing.guest(r.cookie(cookie()), line.from);
        if (g != null) return g;
        // Programs such as curl send a name and a password by themselves. Any name will do.
        String given = r.header("authorization");
        if (!given.regionMatches(true, 0, "Basic ", 0, 6)) return null;
        String both;
        try {
            both = new String(Base64.getDecoder().decode(given.substring(6).trim()), StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            throw new Refusal(400, "The code can't be read.");
        }
        check(both.substring(both.indexOf(':') + 1));
        code = true;
        String program = Guest.program(r.header("user-agent"));
        for (Guest o : sharing.guests()) if (o.address.equals(line.from) && o.program().equals(program)) return o;
        return sharing.welcome(line.from, program);
    }

    private void check(String given) throws IOException {
        int wait = sharing.codes.wait(line.from);
        if (wait > 0) throw new Refusal(429, "Too many wrong codes. Wait " + Texts.count(wait, "second", "seconds") + ".");
        if (!sharing.codes.right(line.from, given)) throw new Refusal(403, "That isn't the code on the device's screen.");
    }

    /** Cookies are the same for all ports of a device. */
    private String cookie() {
        return "share" + line.port();
    }

    private void signIn() throws IOException {
        Map<String, List<String>> form = r.form(8192);
        String to = Request.first(form, "to");
        to = to.startsWith("/") && FilePath.clean(to) != null ? FilePath.clean(to) : "/";
        try {
            check(Request.first(form, "code"));
        } catch (Refusal e) {
            enter(e.status, e.getMessage(), to);
            return;
        }
        guest = sharing.welcome(line.from, Guest.program(r.header("user-agent")));
        head(303, null, 0, "Location", address("/d", to), "Set-Cookie", cookie() + "=" + guest.token + "; Path=/; HttpOnly; SameSite=Strict"
            + (sharing.plan.certificate == null ? "" : "; Secure"));
    }

    private void signOut() throws IOException {
        token(Request.first(r.form(8192), "t"));
        sharing.forget(guest);
        head(303, null, 0, "Location", "/", "Set-Cookie", cookie() + "=; Path=/; Max-Age=0; HttpOnly; SameSite=Strict");
    }

    /** The folder to open after the code, if somebody kept an address from before. */
    private static String start(String path) {
        if (path.startsWith("/d/")) return path.substring(2);
        return path.startsWith("/f/") ? FilePath.parent(path.substring(2)) : "/";
    }

    private void enter(int status, String problem, String to) throws IOException {
        if (r.header("accept").contains("text/html")) page(status, Page.enter(sharing, problem, to));
        else text(status, (problem == null ? "This needs the code on the device's screen. With curl: -u :CODE" : problem) + "\n");
    }

    /** Only the guest's own page knows this. */
    private void token(String given) throws IOException {
        if (!code && !guest.form.equals(given)) throw new Refusal(403, "This page is from before. Load it again.");
    }

    // --- Looking

    private boolean asset() throws IOException {
        String type = r.path.equals("/page.css") ? "text/css; charset=utf-8" : r.path.equals("/page.js") ? "text/javascript; charset=utf-8"
            : r.path.equals("/icon.svg") ? "image/svg+xml" : null;
        if (type == null) return false;
        send(200, type, sharing.plan.assets.read(r.path.substring(1)));
        return true;
    }

    private void list(String path) throws IOException {
        if (!r.slash) {
            to(address("/d", path));
            return;
        }
        FileItem f = folder.folder(path, line.from, line.stop);
        if (!r.query("by").isEmpty()) guest.order = Page.order(r.query("by"), r.query.containsKey("turned"));
        List<FileItem> all = folder.list(f, null, line.stop);
        page(200, Page.folder(sharing, guest, path, all, r.query("find"), r.query("page"), folder.rights.add() ? folder.space(line.stop) : null));
    }

    private void file(String path) throws IOException {
        FileItem f = folder.find(path, line.from, line.stop);
        if (f.folder) {
            to(address("/d", path));
            return;
        }
        String shown = r.query.containsKey("show") ? Types.shown(f) : null;
        String tag = "\"" + Long.toHexString(f.size) + "-" + Long.toHexString(f.modified) + "\"";
        long from = 0, to = f.size - 1;
        String given = r.header("range"), when = r.header("if-range");
        boolean part = false;
        if (!given.isEmpty() && (when.isEmpty() || when.equals(tag) || when.equals(DATE.format(Instant.ofEpochMilli(f.modified))))) {
            Matcher m = RANGE.matcher(given.replace(" ", ""));
            // Several pieces at once are allowed as a wish, and the whole file is an allowed answer.
            if (m.matches() && (!m.group(1).isEmpty() || !m.group(2).isEmpty())) {
                part = true;
                if (m.group(1).isEmpty()) {
                    from = Math.max(0, f.size - Long.parseLong(m.group(2)));
                } else {
                    from = Long.parseLong(m.group(1));
                    if (!m.group(2).isEmpty()) to = Math.min(to, Long.parseLong(m.group(2)));
                }
                if (from > to) {
                    head(416, null, 0, "Content-Range", "bytes */" + f.size);
                    return;
                }
            }
        }
        String range = part ? "bytes " + from + "-" + to + "/" + f.size : null;
        long length = to - from + 1;
        // Whatever is in the file, it can do nothing with the guest's rights. Browsers don't play films or show PDFs in a sandbox.
        String rules = shown == null || shown.equals(Types.PDF) ? null : "default-src 'none'; img-src 'self'; media-src 'self'; style-src 'unsafe-inline'"
            + (shown.startsWith("video/") || shown.startsWith("audio/") ? "" : "; sandbox");
        String[] more = {"Accept-Ranges", "bytes", "ETag", tag, "Last-Modified", DATE.format(Instant.ofEpochMilli(Math.max(0, f.modified))),
            "Content-Range", range, "Content-Disposition", disposition(shown == null, f.name), "Content-Security-Policy", rules};
        if (r.method.equals("HEAD")) {
            head(part ? 206 : 200, shown == null ? Types.saved(f) : shown, length, more);
            return;
        }
        try (SeekableByteChannel in = folder.open(f, line.stop)) {
            if (from > 0) in.position(from);
            head(part ? 206 : 200, shown == null ? Types.saved(f) : shown, length, more);
            Transfer t = sharing.begin(guest, f.path, f.name, false, f.size);
            boolean done = false;
            try {
                t.done = from;
                copy(in, length, (b, n) -> {
                    line.out.write(b, 0, n);
                    t.done += n;
                });
                line.out.flush();
                done = true;
            } finally {
                sharing.end(t, done);
            }
        }
    }

    private interface Out {
        void write(byte[] b, int n) throws IOException;
    }

    /** Exactly so many bytes. A file that got shorter in the meantime breaks the download off. */
    private void copy(SeekableByteChannel in, long length, Out out) throws IOException {
        ByteBuffer b = ByteBuffer.allocate((int) Math.max(1, Math.min(BLOCK, length)));
        while (length > 0) {
            line.stop.check();
            b.clear().limit((int) Math.min(b.capacity(), length));
            int n = in.read(b);
            if (n < 0) throw new IOException("The file has shrunk.");
            moved();
            out.write(b.array(), n);
            length -= n;
        }
    }

    private void moved() {
        line.allow(STEP);
        sharing.used(guest);
    }

    static String disposition(boolean save, String name) {
        StringBuilder plain = new StringBuilder();
        name.codePoints().forEach(c -> plain.append(c < ' ' || c > '~' || c == '"' || c == '\\' || c == '%' || c == '/' ? '_' : (char) c));
        return (save ? "attachment" : "inline") + "; filename=\"" + plain + "\"; filename*=UTF-8''" + Names.escape(name);
    }

    // --- Several files as a ZIP

    private void zip(String path) throws IOException {
        FileItem f = folder.folder(path, line.from, line.stop);
        zip(f, folder.list(f, null, line.stop), path.equals("/") ? folder.name() : f.name);
    }

    private void zip(FileItem from, List<FileItem> items, String name) throws IOException {
        List<FileItem> files = new ArrayList<>();
        List<ZipOut.Entry> entries = new ArrayList<>();
        for (FileItem i : items) gather(i, "", files, entries);
        long size = ZipOut.size(entries);
        head(200, "application/zip", size, "Content-Disposition", disposition(true, name + ".zip"));
        if (r.method.equals("HEAD")) return;
        Transfer t = sharing.begin(guest, from.path, name + ".zip", false, size);
        boolean done = false;
        try {
            t.done = 0;
            ZipOut z = new ZipOut(line.out);
            for (int i = 0; i < files.size(); i++) {
                z.begin(entries.get(i));
                if (!files.get(i).folder && files.get(i).size > 0) {
                    try (SeekableByteChannel in = folder.open(files.get(i), line.stop)) {
                        copy(in, files.get(i).size, (b, n) -> {
                            z.write(b, 0, n);
                            t.done += n;
                        });
                    }
                }
                z.end();
                moved();
            }
            z.finish();
            line.out.flush();
            t.done = size;
            done = true;
        } finally {
            sharing.end(t, done);
        }
    }

    private void gather(FileItem i, String above, List<FileItem> files, List<ZipOut.Entry> entries) throws IOException {
        line.stop.check();
        line.allow(STEP);
        // Windows could take a "\\" in a name for a step in a path, and out of the folder that the ZIP is opened in.
        String name = above + i.name.replace('\\', '_');
        files.add(i);
        entries.add(new ZipOut.Entry(name, i.folder, i.size, i.modified));
        if (i.folder) for (FileItem in : folder.list(i, null, line.stop)) gather(in, name + "/", files, entries);
    }

    // --- Changing

    /** One file from the page's script or from curl. Its name in the folder is the answer, because it can have got a number. */
    private void put(String path) throws IOException {
        token(r.header("x-token"));
        String above = FilePath.parent(path);
        if (above == null || r.slash) throw new Refusal(400, "The address needs the name that the file will get.");
        room(r.body.length);
        FileItem into = r.query.containsKey("make") ? folder.needFolder(above, line.stop) : folder.folder(above, line.from, line.stop);
        String time = r.header("x-modified");
        String name = save(into, FilePath.name(path), r.body, r.body.length, time.matches("\\d{1,15}") ? Long.parseLong(time) : -1);
        send(201, Types.TEXT, FilePath.name(name).getBytes(StandardCharsets.UTF_8), "Location", address("/f", name));
    }

    private void room(long size) throws IOException {
        Space s = size <= 0 ? null : folder.space(line.stop);
        if (s == null) return;
        if (s.biggestFile >= 0 && size > s.biggestFile) {
            throw new Refusal(413, "The storage of the device takes no file bigger than " + Texts.size(s.biggestFile) + ".");
        }
        if (size > s.free) throw new Refusal(507, "There isn't enough room. " + Texts.size(s.free) + " are free.");
    }

    /** Returns the guest's path of the new file. */
    private String save(FileItem into, String name, InputStream in, long size, long modified) throws IOException {
        SharedFolder.Upload u = folder.add(into, name, size, modified, line.from, line.stop);
        Transfer t = null;
        boolean done = false;
        try {
            t = sharing.begin(guest, u.full, FilePath.name(u.full), true, size);
            byte[] b = new byte[BLOCK];
            for (int n; (n = in.read(b, 0, b.length)) >= 0;) {
                moved();
                u.write(b, 0, n);
                t.done += n;
            }
            u.commit();
            done = true;
            return u.path;
        } finally {
            if (t != null) sharing.end(t, done);
            Wire.quiet(u);
        }
    }

    /** What the forms on a folder's page send. The answer is the folder's page again, with a line about what happened. */
    private void act(String path) throws IOException {
        if (r.header("content-type").toLowerCase(Locale.ROOT).startsWith("multipart/form-data")) {
            upload(path);
            return;
        }
        Map<String, List<String>> form = r.form(LONG_FORM);
        token(Request.first(form, "t"));
        FileItem f = folder.folder(path, line.from, line.stop);
        Set<String> names = new LinkedHashSet<>();
        for (String n : form.getOrDefault("n", Collections.emptyList())) names.add(Names.unescape(n));
        String what = Request.first(form, "do"), name = Request.first(form, "name").trim();
        try {
            if (what.equals("folder")) {
                folder.makeFolder(child(path, name), line.from, line.stop);
                guest.say("The folder “" + name + "” is ready.", false);
            } else if (names.isEmpty()) {
                guest.say("Choose something first, with the boxes on the left.", true);
            } else if (what.equals("zip")) {
                List<FileItem> chosen = new ArrayList<>();
                for (FileItem i : folder.list(f, null, line.stop)) if (names.contains(i.name)) chosen.add(i);
                if (chosen.size() == 1 && !chosen.get(0).folder) {
                    to(address("/f", folder.outside(chosen.get(0))));
                    return;
                }
                if (!chosen.isEmpty()) {
                    zip(f, chosen, chosen.size() == 1 ? chosen.get(0).name : path.equals("/") ? folder.name() : f.name);
                    return;
                }
                guest.say("That isn't there any more.", true);
            } else if (what.equals("rename")) {
                String old = names.iterator().next();
                if (!form.containsKey("name")) {
                    page(200, Page.rename(sharing, guest, path, old));
                    return;
                }
                folder.move(child(path, old), child(path, name), line.from, line.stop);
                guest.say("“" + old + "” is called “" + name + "” now.", false);
            } else if (what.equals("delete")) {
                if (!form.containsKey("sure")) {
                    page(200, Page.sure(sharing, guest, path, names));
                    return;
                }
                for (String n : names) folder.delete(child(path, n), line.from, line.stop);
                guest.say(names.size() == 1 ? "“" + names.iterator().next() + "” is deleted." : Texts.number(names.size()) + " things are deleted.", false);
            } else {
                throw new Refusal(400, "The page can't do that.");
            }
        } catch (SourceException e) {
            guest.say(e.getMessage(), true);
        }
        to(address("/d", path));
    }

    private static String child(String folder, String name) throws IOException {
        if (name.isEmpty()) throw new SourceException(SourceException.Kind.BAD_NAME, "It needs a name.");
        if (!FilePath.isName(name)) throw new SourceException(SourceException.Kind.BAD_NAME, "“" + name + "” can't be a name.");
        return FilePath.join(folder, name);
    }

    /** The upload form, for browsers without the page's script. */
    private void upload(String path) throws IOException {
        Multipart all = new Multipart(r.body, r.header("content-type"));
        boolean known = code;
        int count = 0;
        String last = null;
        try {
            for (Multipart.Part p; (p = all.next()) != null;) {
                if (p.name.equals("t")) {
                    token(p.text(100));
                    known = true;
                }
                if (p.file == null || p.file.isEmpty()) continue;
                if (!known) token("");
                room(r.body.length);
                String name = p.file.substring(Math.max(p.file.lastIndexOf('/'), p.file.lastIndexOf('\\')) + 1);
                last = FilePath.name(save(folder.folder(path, line.from, line.stop), name, p, -1, -1));
                count++;
            }
            if (count == 0) guest.say("Choose a file first.", true);
            else guest.say(count == 1 ? "“" + last + "” has arrived." : Texts.number(count) + " files have arrived.", false);
        } catch (SourceException | Refusal e) {
            if (!known) throw e;
            guest.say((count == 0 ? "" : Texts.count(count, "file has", "files have") + " arrived. Then: ") + e.getMessage(), true);
        }
        to(address("/d", path));
    }

    // --- Answers

    /** An address on this page, with a "/" at the end for a folder. */
    static String address(String what, String path) {
        return what + Names.escape(path) + (what.equals("/d") && !path.equals("/") ? "/" : "");
    }

    private void to(String address) throws IOException {
        head(303, null, 0, "Location", address);
    }

    private void page(int status, String html) throws IOException {
        send(status, "text/html; charset=utf-8", html.getBytes(StandardCharsets.UTF_8));
    }

    private void text(int status, String s) throws IOException {
        send(status, Types.TEXT, s.getBytes(StandardCharsets.UTF_8));
    }

    private void send(int status, String type, byte[] content, String... more) throws IOException {
        head(status, type, content.length, more);
        if (r == null || !r.method.equals("HEAD")) line.out.write(content);
    }

    private void head(int status, String type, long length, String... more) throws IOException {
        Map<String, String> all = new LinkedHashMap<>();
        all.put("Date", DATE.format(Instant.now()));
        if (type != null) all.put("Content-Type", type);
        all.put("Content-Length", Long.toString(length));
        all.put("Cache-Control", "no-store");
        all.put("Content-Security-Policy", RULES);
        all.put("X-Content-Type-Options", "nosniff");
        all.put("X-Frame-Options", "DENY");
        all.put("Referrer-Policy", "same-origin");
        all.put("Cross-Origin-Resource-Policy", "same-origin");
        if (!keep) all.put("Connection", "close");
        for (int i = 0; i < more.length; i += 2) if (more[i + 1] != null) all.put(more[i], more[i + 1]);
        StringBuilder b = new StringBuilder(600).append("HTTP/1.1 ").append(status).append(' ').append(words(status)).append("\r\n");
        for (Map.Entry<String, String> e : all.entrySet()) b.append(e.getKey()).append(": ").append(e.getValue()).append("\r\n");
        sent = true;
        line.allow(STEP);
        line.out.write(b.append("\r\n").toString().getBytes(StandardCharsets.ISO_8859_1));
    }

    private static String words(int status) {
        switch (status) {
            case 200:
                return "OK";
            case 201:
                return "Created";
            case 206:
                return "Partial Content";
            case 303:
                return "See Other";
            case 400:
                return "Bad Request";
            case 403:
                return "Forbidden";
            case 404:
                return "Not Found";
            case 405:
                return "Method Not Allowed";
            case 409:
                return "Conflict";
            case 413:
                return "Content Too Large";
            case 416:
                return "Range Not Satisfiable";
            case 421:
                return "Misdirected Request";
            case 429:
                return "Too Many Requests";
            case 431:
                return "Request Header Fields Too Large";
            case 507:
                return "Insufficient Storage";
            default:
                return "Error";
        }
    }
}
