package dev.thorfiles.cloud;

import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.SourceException.Kind;
import dev.thorfiles.fs.Space;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.fs.StoppedException;

import java.io.IOException;
import java.net.URLConnection;
import java.time.DateTimeException;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/** Google Drive: https://developers.google.com/workspace/drive/api/reference/rest/v3 */
final class Drive extends Remote {
    static final Service SERVICE = new GoogleService();

    private static final String API = "https://www.googleapis.com/drive/v3/", UPLOAD = "https://www.googleapis.com/upload/drive/v3/files";
    private static final String OWN = "application/vnd.google-apps.", FOLDER = OWN + "folder", LINK = OWN + "shortcut";
    /** Encrypted by a company before Google got it. Google only gives out what it has, and what belongs to the key stays there with the file. */
    private static final String SEALED = "application/vnd.google-gsuite.encrypted";
    private static final String FIELDS = "id,name,mimeType,size,modifiedTime,md5Checksum,parents,trashed,shortcutDetails(targetId)";
    private static final int PIECE = 8 << 20;
    private static final String SHARED = "shared";

    /** Google's own documents have no content to load, so they are read as Office files. */
    private static final String[][] EXPORTS = {
            {OWN + "document", ".docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document"},
            {OWN + "spreadsheet", ".xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"},
            {OWN + "presentation", ".pptx", "application/vnd.openxmlformats-officedocument.presentationml.presentation"},
            {OWN + "drawing", ".png", "image/png"}};

    private final Node shared = new Node(SHARED, "Shared with me", true);
    private final Recent recent = new Recent();
    private final ArrayDeque<String> ids = new ArrayDeque<>();
    private Node root;

    Drive(Api api) {
        super(api);
    }

    /**
     * What the app itself has changed in the last half minute. Google's lists can lag behind by some seconds, and a file
     * that was just moved would be there twice, or not at all.
     */
    private static final class Recent {
        private static final long KEPT = TimeUnit.SECONDS.toNanos(30);
        private static final int MOST = 2000;

        private static final class Change {
            Node now;
            boolean gone;
            long until;
        }

        private final Map<String, Change> all = new LinkedHashMap<>();

        synchronized Node changed(Node now, boolean gone) {
            Change c = new Change();
            c.now = now;
            c.gone = gone;
            c.until = System.nanoTime() + KEPT;
            all.remove(now.id);
            all.put(now.id, c);
            all.values().removeIf(o -> all.size() > MOST || o.until - System.nanoTime() < 0);
            return now;
        }

        synchronized Map<String, Change> now() {
            all.values().removeIf(o -> o.until - System.nanoTime() < 0);
            return new HashMap<>(all);
        }
    }

    @Override
    Who who(Stop stop) throws IOException {
        Json u = api.json(Request.get(API + "about?fields=user(permissionId,emailAddress,displayName)"), stop).at("user");
        String mail = u.text("emailAddress");
        return new Who(u.text("permissionId"), mail.isEmpty() ? u.text("displayName") : mail);
    }

    @Override
    boolean revoke(String lasting, Stop stop) throws IOException {
        api.json(Request.post("https://oauth2.googleapis.com/revoke").form("token", lasting).open(), stop);
        return true;
    }

    @Override
    synchronized Node root(Stop stop) throws IOException {
        if (root == null) root = node(api.json(Request.get(API + "files/root?fields=" + Request.encode(FIELDS)), stop));
        return root;
    }

    private static Node node(Json f) {
        String type = f.text("mimeType"), name = f.text("name");
        String[] export = export(type);
        Node n = new Node(f.text("id"), export == null ? name : name + export[1], type.equals(FOLDER));
        if (export != null) n.extra = export[1];
        List<Json> in = f.at("parents").list();
        if (!in.isEmpty()) n.parent = in.get(0).text();
        n.modified = time(f.text("modifiedTime"));
        n.sum = Sum.of(Sum.MD5, f.text("md5Checksum"));
        if (type.equals(LINK)) n.target = f.at("shortcutDetails").text("targetId");
        else if ((type.startsWith(OWN) || type.startsWith(SEALED)) && !n.folder) n.type = type;
        // For its own documents, Google names the room that they take and not the size of the file that they become.
        if (n.type.isEmpty()) n.size = f.number("size", -1);
        return n;
    }

    private static String[] export(String type) {
        for (String[] e : EXPORTS) if (e[0].equals(type)) return e;
        return null;
    }

    /** Milliseconds of a time such as 2027-01-02T03:04:05.678Z, or -1. */
    static long time(String text) {
        try {
            return text.isEmpty() ? -1 : Instant.parse(text).toEpochMilli();
        } catch (DateTimeException e) {
            return -1;
        }
    }

    /** What a search asks for to get what is in the folder. */
    private static String in(Node folder) {
        return (folder.id.equals(SHARED) ? "sharedWithMe = true" : quote(folder.id) + " in parents") + " and trashed = false";
    }

    /** In a shared folder, somebody can keep one to himself: https://developers.google.com/workspace/drive/api/guides/limited-expansive-access */
    @Override
    boolean hides(Node folder, Stop stop) throws IOException {
        if (folder == shared) return false;
        Json may = api.json(Request.get(API + "files/" + Request.encode(folder.id) + "?fields=capabilities(canListChildren)").about(folder.name), stop).at("capabilities");
        return may.has("canListChildren") && !may.yes("canListChildren");
    }

    private static String quote(String s) {
        return "'" + s.replace("\\", "\\\\").replace("'", "\\'") + "'";
    }

    /** Most: so many items the service may send at once. With 1, the first one is enough. */
    private void search(String query, String about, int most, Consumer<Node> out, Stop stop) throws IOException {
        String next = null;
        boolean enough = false;
        do {
            Json page = api.json(Request.get(Request.url(API + "files", "q", query, "orderBy", "name", "pageSize", most,
                    "fields", "nextPageToken,files(" + FIELDS + ")", "pageToken", next)).about(about), stop);
            for (Json f : page.at("files").list()) {
                out.accept(node(f));
                enough = most == 1;
            }
            // Even an empty page can have another one after it.
            next = page.text("nextPageToken");
        } while (!next.isEmpty() && !enough);
    }

    @Override
    void list(Node folder, Consumer<Node> out, Stop stop) throws IOException {
        Map<String, Recent.Change> changes = recent.now();
        search(in(folder), folder.name, 1000, n -> {
            Recent.Change c = changes.remove(n.id);
            if (c == null) out.accept(n);
            else if (!c.gone && c.now.parent.equals(folder.id)) out.accept(c.now.name.equals(n.name) ? n : c.now);
        }, stop);
        for (Recent.Change c : changes.values()) if (!c.gone && c.now.parent.equals(folder.id)) out.accept(c.now);
        if (folder == root(stop)) out.accept(shared);
    }

    @Override
    List<Node> named(Node folder, String name, Stop stop) throws IOException {
        List<Node> all = new ArrayList<>();
        StringBuilder names = new StringBuilder("name = ").append(quote(name));
        for (String[] e : EXPORTS) {
            if (name.endsWith(e[1])) names.append(" or name = ").append(quote(name.substring(0, name.length() - e[1].length())));
        }
        Map<String, Recent.Change> changes = recent.now();
        search(in(folder) + " and (" + names + ")", folder.name, 1000, n -> {
            Recent.Change c = changes.get(n.id);
            if (c == null || !c.gone && c.now.parent.equals(folder.id) && c.now.name.equals(n.name)) {
                changes.remove(n.id);
                if (n.name.equals(name)) all.add(n);
            }
        }, stop);
        // What the list and the app's own memory don't agree on is asked for by its ID, where Google is always up to date.
        for (Recent.Change c : changes.values()) {
            if (c.gone || !c.now.parent.equals(folder.id) || !c.now.name.equals(name)) continue;
            Node n = byId(c.now.id, stop);
            if (n != null && n.parent.equals(folder.id) && n.name.equals(name)) all.add(n);
        }
        if (name.equals(shared.name) && folder == root(stop)) all.add(shared);
        return all;
    }

    @Override
    boolean empty(Node folder, Stop stop) throws IOException {
        List<Node> one = new ArrayList<>();
        Map<String, Recent.Change> changes = recent.now();
        boolean changed = changes.values().stream().anyMatch(c -> c.gone || c.now.parent.equals(folder.id));
        // One is enough to know, unless it may be one that isn't there any more.
        if (changed) list(folder, one::add, stop);
        else search(in(folder), folder.name, 1, one::add, stop);
        return one.isEmpty();
    }

    @Override
    Node byId(String id, Stop stop) throws IOException {
        try {
            Json f = api.json(Request.get(API + "files/" + Request.encode(id) + "?fields=" + Request.encode(FIELDS)), stop);
            return f.yes("trashed") ? null : node(f);
        } catch (ApiException e) {
            if (e.kind == Kind.NOT_FOUND) return null;
            throw e;
        }
    }

    @Override
    Node shared() {
        return shared;
    }

    @Override
    Reply read(Node file, long from, long to, Stop stop) throws IOException {
        String at = API + "files/" + Request.encode(file.id);
        if (!file.type.isEmpty()) {
            String[] e = export(file.type);
            if (file.type.startsWith(SEALED)) throw new SourceException(Kind.UNSUPPORTED, "“" + file.name + "” is encrypted. Only Google Drive itself can open it.");
            if (e == null) throw new SourceException(Kind.UNSUPPORTED, "“" + file.name + "” only exists on Google's own pages. Show it on the web.");
            return api.call(Request.get(at + "/export?mimeType=" + Request.encode(e[2])).about(file.name).patience(120_000), stop);
        }
        return api.call(Request.get(at + "?alt=media").header("Range", "bytes=" + from + "-" + (to - 1))
                .header("Accept-Encoding", "identity").about(file.name).insist(60_000), stop);
    }

    /** An ID for something new. With it, a second try after a lost answer can't make a second file. */
    private String newId(Stop stop) throws IOException {
        synchronized (ids) {
            if (ids.isEmpty()) {
                for (Json id : api.json(Request.get(API + "files/generateIds?count=100&space=drive&type=files"), stop).at("ids").list()) ids.add(id.text());
            }
            return ids.pop();
        }
    }

    private void takes(Node folder) throws SourceException {
        if (folder.id.equals(SHARED)) throw new SourceException(Kind.DENIED, "“" + folder.name + "” only shows what others share. Choose another folder.");
    }

    private Node create(Request q, String id, String about, Stop stop) throws IOException {
        try {
            return recent.changed(node(api.json(q.about(about), stop)), false);
        } catch (ApiException e) {
            Node made = e.kind == Kind.EXISTS && q.unsure ? byId(id, stop) : null;
            if (made == null) throw e;
            return recent.changed(made, false);
        }
    }

    private static String files(String more) {
        return API + "files" + more + (more.indexOf('?') < 0 ? "?" : "&") + "fields=" + Request.encode(FIELDS);
    }

    @Override
    Node makeFolder(Node folder, String name, Stop stop) throws IOException {
        takes(folder);
        String id = newId(stop);
        return create(Request.post(files("")).json(Json.of("id", id, "name", name, "mimeType", FOLDER,
                "parents", Arrays.asList(folder.id))), id, name, stop);
    }

    @Override
    Node copy(Node item, Node folder, String name, Stop stop) throws IOException {
        takes(folder);
        if (item.folder) return null;
        String id = newId(stop);
        return create(Request.post(files("/" + Request.encode(item.id) + "/copy")).patience(120_000).json(Json.of("id", id, "name", plain(item, name),
                "parents", Arrays.asList(folder.id), "modifiedTime", item.modified < 0 ? null : Instant.ofEpochMilli(item.modified).toString())), id, name, stop);
    }

    /** The name without the ending that only shows here. */
    private static String plain(Node item, String name) {
        return !item.extra.isEmpty() && name.length() > item.extra.length() && name.endsWith(item.extra)
                ? name.substring(0, name.length() - item.extra.length()) : name;
    }

    private static Request change(Node item, String query, Map<String, Object> to) {
        return new Request("PATCH", files("/" + Request.encode(item.id) + query)).json(to).about(item.name);
    }

    private Node changed(Request q, Stop stop) throws IOException {
        return recent.changed(node(api.json(q, stop)), false);
    }

    @Override
    Node move(Node item, Node folder, String name, Stop stop) throws IOException {
        takes(folder);
        if (item == shared) throw no(Kind.DENIED, item.name);
        boolean far = !item.parent.equals(folder.id);
        String query = !far ? "" : "?addParents=" + Request.encode(folder.id)
                + (item.parent.isEmpty() ? "" : "&removeParents=" + Request.encode(item.parent));
        Request q = change(item, query, Json.of("name", name.equals(item.name) ? null : plain(item, name)));
        try {
            return changed(q, stop);
        } catch (ApiException e) {
            // The first try went through, and only its answer got lost.
            Node now = q.unsure ? byId(item.id, stop) : null;
            if (now == null || !now.parent.equals(folder.id) || !now.name.equals(plain(item, name) + item.extra)) throw e;
            return recent.changed(now, false);
        }
    }

    @Override
    void trash(Node item, Stop stop) throws IOException {
        if (item == shared) throw no(Kind.DENIED, item.name);
        try {
            api.json(new Request("PATCH", API + "files/" + Request.encode(item.id) + "?fields=id").json(Json.of("trashed", true)).about(item.name), stop);
        } catch (ApiException e) {
            if (e.code.equals("insufficientFilePermissions")) throw new SourceException(Kind.DENIED, "Only its owner can delete “" + item.name + "”.", e);
            throw e;
        }
        recent.changed(item, true);
    }

    @Override
    void restore(Node item, Stop stop) throws IOException {
        changed(change(item, "", Json.of("trashed", false)), stop);
    }

    @Override
    Node setTime(Node file, long modified, Stop stop) throws IOException {
        return changed(change(file, "", Json.of("modifiedTime", Instant.ofEpochMilli(modified).toString())), stop);
    }

    @Override
    Space space(Stop stop) throws IOException {
        Json q = api.json(Request.get(API + "about?fields=storageQuota(limit,usage)"), stop).at("storageQuota");
        long limit = q.number("limit", -1), used = q.number("usage", -1);
        // Some accounts of companies have no limit.
        return limit < 0 || used < 0 ? null : new Space(limit, Math.max(0, limit - used));
    }

    @Override
    String page(Node item, Stop stop) throws IOException {
        if (item == shared) return "https://drive.google.com/drive/shared-with-me";
        return api.json(Request.get(API + "files/" + Request.encode(item.id) + "?fields=webViewLink").about(item.name), stop).text("webViewLink");
    }

    @Override
    String uploadSum() {
        return Sum.MD5;
    }

    @Override
    boolean twins() {
        return true;
    }

    @Override
    Upload upload(Node folder, String name, Node replace, long size) throws IOException {
        takes(folder);
        if (replace != null && !replace.type.isEmpty()) {
            throw new SourceException(Kind.UNSUPPORTED, "“" + name + "” is " + (replace.type.startsWith(SEALED) ? "encrypted" : "a document on Google's own pages") + " and can't be replaced by a file.");
        }
        return new Resumable(folder, name, replace, size);
    }

    /** https://developers.google.com/workspace/drive/api/guides/manage-uploads#resumable */
    private final class Resumable extends Upload {
        private final Node folder, replace;
        private final long size;
        private String session;

        Resumable(Node folder, String name, Node replace, long size) {
            super(PIECE, name);
            this.folder = folder;
            this.replace = replace;
            this.size = size;
        }

        private Map<String, Object> about() {
            return Json.of("name", replace == null ? name : null, "parents", replace == null ? Arrays.asList(folder.id) : null,
                    "modifiedTime", modified < 0 ? null : Instant.ofEpochMilli(modified).toString());
        }

        private String type() {
            return URLConnection.guessContentTypeFromName("x." + FilePath.ending(name));
        }

        private void start(long length, Stop stop) throws IOException {
            String at = UPLOAD + (replace == null ? "" : "/" + Request.encode(replace.id)) + "?uploadType=resumable&fields=" + Request.encode(FIELDS);
            Request q = new Request(replace == null ? "POST" : "PATCH", at).json(about()).about(name);
            if (type() != null) q.header("X-Upload-Content-Type", type());
            if (length >= 0) q.header("X-Upload-Content-Length", Long.toString(length));
            String to;
            try (Reply r = api.call(q, stop)) {
                to = r.header("Location");
            }
            // The token goes along with each piece, so it has to be Google who gets it.
            if (!to.startsWith("https://www.googleapis.com/")) throw new SourceException(Kind.UNSUPPORTED, "Google Drive didn't start the upload of “" + name + "”.");
            session = to;
        }

        @Override
        void next(byte[] b, Stop stop) throws IOException {
            if (session == null) start(size, stop);
            push(b, b.length, -1, stop);
        }

        @Override
        Node last(byte[] b, int length, Sum sum, Stop stop) throws IOException {
            if (session == null && length == 0) return empty(stop);
            long whole = sent() + length;
            if (session == null) start(whole, stop);
            push(b, length, whole, stop);
            session = null;
            if (done.yes("trashed")) throw new SourceException(Kind.NOT_FOUND, "The folder for “" + name + "” isn't there any more.");
            return recent.changed(node(done), false);
        }

        /** A session wants at least one byte, so an empty file is only its name. */
        private Node empty(Stop stop) throws IOException {
            if (replace == null) {
                String id = newId(stop);
                Map<String, Object> m = about();
                m.put("id", id);
                m.put("mimeType", type() == null ? "application/octet-stream" : type());
                return create(Request.post(files("")).json(m), id, name, stop);
            }
            Request q = new Request("PATCH", UPLOAD + "/" + Request.encode(replace.id) + "?uploadType=media&fields=" + Request.encode(FIELDS));
            Node n = node(api.json(q.header("Content-Type", "application/octet-stream").bytes(new byte[0], 0, 0).about(name), stop));
            return modified < 0 ? recent.changed(n, false) : setTime(n, modified, stop);
        }

        private String total(long whole) {
            return whole >= 0 ? "" + whole : size >= 0 ? "" + size : "*";
        }

        @Override
        long send(byte[] b, int off, int len, long at, long whole, Stop stop) throws IOException {
            if (len == 0) return ask(at, whole, stop);
            return put(new Request("PUT", session).header("Content-Range", "bytes " + at + "-" + (at + len - 1) + "/" + total(whole)).bytes(b, off, len), at + len, stop);
        }

        @Override
        long ask(long at, long whole, Stop stop) throws IOException {
            return put(new Request("PUT", session).header("Content-Range", "bytes */" + total(whole)).bytes(new byte[0], 0, 0), whole, stop);
        }

        private long put(Request q, long end, Stop stop) throws IOException {
            try (Reply r = api.call(q.about(name).patience(120_000).once(), stop)) {
                if (r.status != 308) {
                    done = r.json();
                    return end;
                }
                // Such as "bytes=0-524287", and nothing at all if it has nothing yet.
                String range = r.header("Range");
                return range.isEmpty() ? 0 : Long.parseLong(range.substring(range.lastIndexOf('-') + 1).trim()) + 1;
            } catch (ApiException e) {
                if (e.kind == Kind.NOT_FOUND) throw new SourceException(Kind.DAMAGED, "Google Drive gave up the upload of “" + name + "”. Try it again.", e);
                throw e;
            } catch (SourceException | StoppedException e) {
                throw e;
            } catch (IOException | NumberFormatException e) {
                throw api.offline(e);
            }
        }

        @Override
        public void close() {
            if (session == null) return;
            try {
                api.call(new Request("DELETE", session).once().patience(5_000), Stop.NEVER).close();
            } catch (IOException e) {
                // Google answers this with 499, and forgets a session by itself after a week.
            }
            session = null;
        }
    }
}
