package dev.thorfiles.cloud;

import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.SourceException.Kind;
import dev.thorfiles.fs.Space;
import dev.thorfiles.fs.Stop;

import java.io.IOException;
import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Predicate;

/** OneDrive through Microsoft Graph: https://learn.microsoft.com/en-us/graph/api/resources/onedrive */
final class OneDrive extends Remote {
    static final Service SERVICE = new MicrosoftService();

    private static final String API = "https://graph.microsoft.com/v1.0/";
    private static final String SELECT = "$select=id,name,size,lastModifiedDateTime,fileSystemInfo,folder,file,package,parentReference,remoteItem";
    /** A multiple of 320 KB, which Graph wants, and at most the 10 MB that it recommends. */
    private static final int PIECE = 32 * 320 << 10;
    private static final String NOT_IN_NAMES = "\"*:<>?/\\|", NOTEBOOK = "notebook", VAULT = "vault";
    /** How the label of an account ends that isn't a personal one. */
    static final String WORK = " (work or school)";

    private Node root;
    /** Null: nobody has asked yet. */
    private Boolean personal;

    OneDrive(Api api) {
        super(api);
    }

    /** The name of the owner. For an address, the app would have to ask for one more permission. */
    @Override
    Who who(Stop stop) throws IOException {
        Json d = api.json(Request.get(API + "me/drive?$select=id,driveType,owner"), stop);
        String name = d.at("owner").at("user").text("displayName");
        return new Who(d.text("id"), d.text("driveType").equals("personal") ? name : name + WORK);
    }

    @Override
    synchronized Node root(Stop stop) throws IOException {
        if (root == null) root = node(api.json(Request.get(API + "me/drive/root?" + SELECT), stop));
        return root;
    }

    private static Node node(Json i) {
        Json far = i.at("remoteItem");
        if (far.isEmpty()) return node(i, i.text("name"));
        // A folder that somebody shares: what is in it has the IDs of the other drive, and its entry here has one of its own.
        Node n = node(far, i.text("name"));
        // The Personal Vault says what it is only while somebody has unlocked it.
        if (!n.folder && n.type.isEmpty() && !far.has("file")) n.type = VAULT;
        n.entry = new Node(i.text("id"), n.name, n.folder);
        n.entry.drive = i.at("parentReference").text("driveId");
        n.entry.parent = n.parent = i.at("parentReference").text("id");
        return n;
    }

    private static Node node(Json i, String name) {
        boolean notebook = i.has("package");
        Node n = new Node(i.text("id"), name, i.has("folder") && !notebook);
        n.drive = i.at("parentReference").text("driveId");
        n.parent = i.at("parentReference").text("id");
        if (n.folder) n.items = i.at("folder").number("childCount", -1);
        else n.size = i.number("size", -1);
        n.modified = Drive.time(i.at("fileSystemInfo").text("lastModifiedDateTime"));
        if (n.modified < 0) n.modified = Drive.time(i.text("lastModifiedDateTime"));
        n.sum = Sum.ofBase64(Sum.QUICK_XOR, i.at("file").at("hashes").text("quickXorHash"));
        if (notebook) n.type = NOTEBOOK;
        return n;
    }

    private static String at(Node n) {
        return API + "drives/" + Request.encode(n.drive) + "/items/" + Request.encode(n.id);
    }

    /** The address of a name in a folder, and of something about it. */
    private static String at(Node folder, String name, String what) {
        return at(folder) + ":/" + Request.encode(name) + (what.isEmpty() ? "" : ":/" + what);
    }

    @Override
    void list(Node folder, Consumer<Node> out, Stop stop) throws IOException {
        try {
            children(folder, "$top=500&" + SELECT, i -> {
                out.accept(node(i));
                return true;
            }, stop);
        } catch (ApiException e) {
            // That is what it says for the Personal Vault, which no app can look into, when it doesn't send an empty list.
            throw folder.entry != null && e.kind == Kind.UNSUPPORTED ? hidden(folder) : e;
        }
    }

    @Override
    boolean hides(Node folder, Stop stop) throws IOException {
        if (folder.items == 0) return false;
        for (int n = 0; ; n++) {
            if (node(api.json(Request.get(at(folder.own()) + "?" + SELECT).about(folder.name), stop)).items <= 0) return false;
            if (n == 3) return true;
            // The number can be some seconds behind what was just deleted.
            Api.sleep(Api.pause << n, stop);
            if (!empty(folder, stop)) return false;
        }
    }

    /** Goes through a folder until the taker has enough. Even an empty page can have another one after it. */
    private void children(Node folder, String query, Predicate<Json> taker, Stop stop) throws IOException {
        String next = at(folder) + "/children?" + query;
        while (!next.isEmpty()) {
            Json page = api.json(Request.get(next).about(folder.name), stop);
            for (Json i : page.at("value").list()) if (!taker.test(i)) return;
            next = page.text("@odata.nextLink");
            // The token goes along, so it has to be Microsoft who gets it.
            if (!next.isEmpty() && !next.startsWith(API)) throw no(Kind.UNSUPPORTED, folder.name);
        }
    }

    @Override
    List<Node> named(Node folder, String name, Stop stop) throws IOException {
        if (badName(name) != null) return Collections.emptyList();
        try {
            return Collections.singletonList(node(api.json(Request.get(at(folder, name, "") + "?" + SELECT).about(name), stop)));
        } catch (ApiException e) {
            if (e.kind == Kind.NOT_FOUND) return Collections.emptyList();
            throw e;
        }
    }

    @Override
    boolean empty(Node folder, Stop stop) throws IOException {
        boolean[] some = {false};
        children(folder, "$top=1&$select=id", i -> {
            some[0] = true;
            return false;
        }, stop);
        return !some[0];
    }

    @Override
    String badName(String name) {
        for (char c : NOT_IN_NAMES.toCharArray()) {
            if (name.indexOf(c) >= 0) return "OneDrive doesn't take these characters in a name: \" * : < > ? / \\ |";
        }
        return name.endsWith(".") || name.endsWith(" ") || name.startsWith(" ") ? "OneDrive doesn't take a name with a space at its start or end, or a dot at its end." : null;
    }

    /**
     * An address that Graph has made ready for one file needs no token, and refuses one. Those of companies and schools
     * are the exception from April 2027 on: they want a token for their own server.
     * https://devblogs.microsoft.com/microsoft365dev/pre-authenticated-tempauth-urls-are-retiring-move-to-microsoft-entra-id-tokens-before-april-1-2027/
     */
    Request ready(Request q) throws SourceException {
        String host = Request.host(q.url);
        if (host.isEmpty()) throw no(Kind.UNSUPPORTED, q.about);
        if (host.endsWith(".sharepoint.com") && !q.url.contains("tempauth=")) q.audience = "https://" + host;
        else q.open();
        return q;
    }

    @Override
    Reply read(Node file, long from, long to, Stop stop) throws IOException {
        if (file.type.equals(VAULT)) throw new SourceException(Kind.UNSUPPORTED, "Only OneDrive itself can open “" + file.name + "”.");
        if (!file.type.isEmpty()) throw new SourceException(Kind.UNSUPPORTED, "“" + file.name + "” is a notebook that only OneNote can open.");
        String range = "bytes=" + from + "-" + (to - 1), at = file.ready;
        if (at != null) {
            try {
                return content(Request.get(at), file, range, stop);
            } catch (ApiException e) {
                // It only works for a while. If something else is wrong, a new one shows that too.
                file.ready = null;
            }
        }
        Reply first = api.call(Request.get(at(file) + "/content").header("Range", range).header("Accept-Encoding", "identity")
                .about(file.name).insist(60_000), stop);
        if (first.status < 300) return first;
        at = first.header("Location");
        first.close();
        Reply second = content(Request.get(at), file, range, stop);
        file.ready = at;
        return second;
    }

    private Reply content(Request q, Node file, String range, Stop stop) throws IOException {
        return api.call(ready(q.about(file.name)).header("Range", range).header("Accept-Encoding", "identity").insist(60_000), stop);
    }

    @Override
    Node makeFolder(Node folder, String name, Stop stop) throws IOException {
        Request q = Request.post(at(folder) + "/children").about(name)
                .json(Json.of("name", name, "folder", Json.of(), "@microsoft.graph.conflictBehavior", "fail"));
        try {
            return node(api.json(q, stop));
        } catch (ApiException e) {
            List<Node> there = e.kind == Kind.EXISTS && q.unsure ? named(folder, name, stop) : Collections.emptyList();
            if (there.isEmpty() || !there.get(0).folder) throw e;
            return there.get(0);
        }
    }

    private Node change(Node item, Map<String, Object> to, Stop stop) throws IOException {
        return node(api.json(new Request("PATCH", at(item)).json(to).about(item.name), stop));
    }

    @Override
    Node move(Node item, Node folder, String name, Stop stop) throws IOException {
        Node own = item.own();
        if (!sameDrive(own, folder)) throw new SourceException(Kind.UNSUPPORTED, "“" + item.name + "” is in somebody else's OneDrive.");
        return change(own, Json.of("name", name.equals(own.name) ? null : name,
                "parentReference", own.parent.equals(folder.id) ? null : Json.of("id", folder.id)), stop);
    }

    /** Only files, because a copied folder would give all that is in it the time of the copy. */
    @Override
    Node copy(Node item, Node folder, String name, Stop stop) throws IOException {
        if (item.folder || !sameDrive(item, folder)) return null;
        String watch;
        try (Reply r = api.call(Request.post(at(item) + "/copy").about(item.name)
                .json(Json.of("parentReference", Json.of("driveId", folder.drive, "id", folder.id), "name", name)), stop)) {
            watch = r.header("Location");
        }
        for (int n = 0; ; n++) {
            Api.sleep(Math.min(Api.pause << Math.min(n, 3), 2_000), stop);
            try (Reply r = api.call(ready(Request.get(watch).about(item.name)), stop)) {
                if (r.status == 303) break;
                Json job = r.json();
                String status = job.text("status"), code = job.at("error").text("code");
                if (status.equals("completed")) break;
                if (status.endsWith("ailed")) throw no(code.equals("nameAlreadyExists") ? Kind.EXISTS : Kind.UNSUPPORTED, code.equals("nameAlreadyExists") ? name : item.name);
            }
        }
        List<Node> made = named(folder, name, stop);
        if (made.isEmpty()) throw no(Kind.NOT_FOUND, name);
        return item.modified < 0 ? made.get(0) : setTime(made.get(0), item.modified, stop);
    }

    @Override
    void trash(Node item, Stop stop) throws IOException {
        Request q = new Request("DELETE", at(item.own())).about(item.name);
        try {
            api.call(q, stop).close();
        } catch (ApiException e) {
            if (e.kind != Kind.NOT_FOUND || !q.unsure) throw e;
        }
    }

    @Override
    void restore(Node item, Stop stop) throws IOException {
        api.json(Request.post(API + "me/drive/items/" + Request.encode(item.own().id) + "/restore").json(Json.of()).about(item.name), stop);
    }

    /** Microsoft has no call for the accounts of companies and schools, nor for what was in somebody else's OneDrive. */
    @Override
    synchronized boolean restores(Node item, Stop stop) throws IOException {
        if (personal == null) personal = api.json(Request.get(API + "me/drive?$select=driveType"), stop).text("driveType").equals("personal");
        return personal && sameDrive(item, root(stop));
    }

    /** Graph isn't always of one mind about the case of these IDs. */
    private static boolean sameDrive(Node a, Node b) {
        return a.drive.equalsIgnoreCase(b.drive);
    }

    @Override
    boolean same(Node a, Node b) {
        return a.id.equals(b.id) && sameDrive(a, b);
    }

    @Override
    Node setTime(Node file, long modified, Stop stop) throws IOException {
        return change(file, Json.of("fileSystemInfo", Json.of("lastModifiedDateTime", Instant.ofEpochMilli(modified).toString())), stop);
    }

    @Override
    Space space(Stop stop) throws IOException {
        Json q = api.json(Request.get(API + "me/drive?$select=quota"), stop).at("quota");
        long total = q.number("total", -1), free = q.number("remaining", -1);
        return total <= 0 || free < 0 ? null : new Space(total, free);
    }

    @Override
    String page(Node item, Stop stop) throws IOException {
        return api.json(Request.get(at(item.own()) + "?$select=webUrl").about(item.name), stop).text("webUrl");
    }

    @Override
    boolean needsSize() {
        return true;
    }

    @Override
    boolean anyCase() {
        return true;
    }

    @Override
    String uploadSum() {
        return Sum.QUICK_XOR;
    }

    @Override
    Upload upload(Node folder, String name, Node replace, long size) throws IOException {
        if (replace != null && !replace.type.isEmpty()) throw no(Kind.UNSUPPORTED, name);
        return new Session(folder, name, replace, size);
    }

    /** https://learn.microsoft.com/en-us/graph/api/driveitem-createuploadsession */
    private final class Session extends Upload {
        private final Node folder, replace;
        private final long size;
        private String session;
        private Sum sum;

        Session(Node folder, String name, Node replace, long size) {
            super(PIECE, name);
            this.folder = folder;
            this.replace = replace;
            this.size = size;
        }

        private void start(Stop stop) throws IOException {
            Map<String, Object> item = Json.of("@microsoft.graph.conflictBehavior", replace == null ? "fail" : "replace", "name", name,
                    "fileSystemInfo", modified < 0 ? null : Json.of("lastModifiedDateTime", Instant.ofEpochMilli(modified).toString()));
            session = api.json(Request.post(replace == null ? at(folder, name, "createUploadSession") : at(replace) + "/createUploadSession")
                    .json(Json.of("item", item)).about(name), stop).text("uploadUrl");
        }

        @Override
        void next(byte[] b, Stop stop) throws IOException {
            if (session == null) start(stop);
            push(b, b.length, -1, stop);
        }

        @Override
        Node last(byte[] b, int length, Sum sum, Stop stop) throws IOException {
            if (session == null && length == 0) return empty(stop);
            this.sum = sum;
            if (session == null) start(stop);
            push(b, length, sent() + length, stop);
            session = null;
            return node(done);
        }

        /** A session wants at least one byte. */
        private Node empty(Stop stop) throws IOException {
            String at = replace == null ? at(folder, name, "content") + "?@microsoft.graph.conflictBehavior=fail" : at(replace) + "/content";
            Request q = new Request("PUT", at).header("Content-Type", "application/octet-stream").bytes(new byte[0], 0, 0).about(name);
            Node n;
            try {
                n = node(api.json(q, stop));
            } catch (ApiException e) {
                List<Node> there = e.kind == Kind.EXISTS && q.unsure ? named(folder, name, stop) : Collections.emptyList();
                if (there.isEmpty() || there.get(0).folder || there.get(0).size != 0) throw e;
                n = there.get(0);
            }
            return modified < 0 ? n : setTime(n, modified, stop);
        }

        @Override
        long send(byte[] b, int off, int len, long at, long whole, Stop stop) throws IOException {
            if (len == 0) return ask(at, whole, stop);
            Request q = new Request("PUT", session).about(name).patience(120_000).once()
                    .header("Content-Range", "bytes " + at + "-" + (at + len - 1) + "/" + size).header("Content-Type", "application/octet-stream").bytes(b, off, len);
            try {
                return position(api.json(ready(q), stop), at + len);
            } catch (ApiException e) {
                // The piece is there already, or a part of it.
                if (e.code.equals("invalidRange") || e.code.equals("fragmentOverlap")) return ask(at, whole, stop);
                throw e;
            }
        }

        @Override
        long ask(long at, long whole, Stop stop) throws IOException {
            try {
                return position(api.json(ready(Request.get(session).about(name).once()), stop), at);
            } catch (ApiException e) {
                if (e.kind != Kind.NOT_FOUND) throw e;
                // The session ends with the last piece, so maybe only the answer to that one got lost.
                List<Node> there = whole < 0 ? Collections.emptyList() : named(folder, name, stop);
                if (!there.isEmpty() && there.get(0).sum != null && there.get(0).sum.digits.equals(sum.digits)) {
                    done = api.json(Request.get(at(there.get(0)) + "?" + SELECT), stop);
                    return whole;
                }
                throw new SourceException(Kind.DAMAGED, "OneDrive gave up the upload of “" + name + "”. Try it again.", e);
            }
        }

        private long position(Json a, long end) {
            List<Json> open = a.at("nextExpectedRanges").list();
            if (open.isEmpty()) {
                if (a.has("id")) done = a;
                return end;
            }
            String first = open.get(0).text();
            int i = first.indexOf('-');
            return Json.toNumber(i < 0 ? first : first.substring(0, i), end);
        }

        @Override
        public void close() {
            if (session == null) return;
            try {
                api.call(ready(new Request("DELETE", session).once().patience(5_000)), Stop.NEVER).close();
            } catch (IOException e) {
                // It ends by itself after some days.
            }
            session = null;
        }
    }
}
