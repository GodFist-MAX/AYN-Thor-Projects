package dev.thorfiles.cloud;

import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.SourceException.Kind;
import dev.thorfiles.fs.Space;
import dev.thorfiles.fs.Stop;

import java.io.IOException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.function.Consumer;

/** Dropbox: https://www.dropbox.com/developers/documentation/http/documentation. An item's ID here is its path. */
final class Dropbox extends Remote {
    static final Service SERVICE = new DropboxService();

    private static final String API = "https://api.dropboxapi.com/2/", CONTENT = "https://content.dropboxapi.com/2/";
    /** A multiple of the 4 MB blocks that Dropbox stores, which it takes fastest. */
    private static final int PIECE = 8 << 20;

    Dropbox(Api api) {
        super(api);
    }

    private Json call(String what, Object argument, String about, Stop stop) throws IOException {
        return api.json(Request.post(API + what).json(argument).about(about).patience(120_000), stop);
    }

    /** A call with a file in its body or its answer. What it is about stands in a header. */
    private static Request content(String what, Map<String, Object> argument, String about) {
        return Request.post(CONTENT + what).header("Content-Type", "application/octet-stream")
                .header("Dropbox-API-Arg", Json.writeAscii(argument)).about(about).patience(120_000);
    }

    @Override
    Who who(Stop stop) throws IOException {
        Json a = call("users/get_current_account", null, "", stop);
        return new Who(a.text("account_id"), a.text("email"));
    }

    /** This goes out with a token for calls, and the lasting one that belongs to it goes too. */
    @Override
    boolean revoke(String lasting, Stop stop) throws IOException {
        call("auth/token/revoke", null, "", stop);
        return true;
    }

    @Override
    Node root(Stop stop) {
        return new Node("", "", true);
    }

    private static Node node(Json m) {
        Node n = new Node(m.text("path_display"), m.text("name"), m.text(".tag").equals("folder"));
        n.parent = n.id.substring(0, Math.max(0, n.id.lastIndexOf('/')));
        n.size = m.number("size", -1);
        n.modified = Drive.time(m.text("client_modified"));
        n.version = m.text("rev");
        n.sum = Sum.of(Sum.BLOCKS, m.text("content_hash"));
        // Dropbox Paper and Google's documents in a Dropbox.
        if (m.has("is_downloadable") && !m.yes("is_downloadable")) {
            n.type = "web";
            n.size = -1;
        }
        return n;
    }

    /** The answer to a call that doesn't say whether it is about a file or a folder. */
    private static Node node(Json m, boolean folder) {
        Node n = node(m);
        if (n.folder == folder) return n;
        Node f = new Node(n.id, n.name, folder);
        f.parent = n.parent;
        return f;
    }

    @Override
    void list(Node folder, Consumer<Node> out, Stop stop) throws IOException {
        list(folder, 2000, out, stop);
    }

    private void list(Node folder, int most, Consumer<Node> out, Stop stop) throws IOException {
        for (int n = 1; ; n++) {
            try {
                listOnce(folder, most, out, stop);
                return;
            } catch (ApiException e) {
                // So much has changed meanwhile that the rest doesn't fit what came before.
                if (!e.code.startsWith("reset") || n == 5) throw e;
            }
        }
    }

    /** Most: so many items the service may send at once. With 1, the first one is enough. */
    private void listOnce(Node folder, int most, Consumer<Node> out, Stop stop) throws IOException {
        Json page = call("files/list_folder", Json.of("path", folder.id, "limit", most), folder.name, stop);
        while (true) {
            for (Json m : page.at("entries").list()) {
                // What Dropbox can't show in the account comes without a path.
                if (m.text(".tag").equals("deleted") || m.text("path_display").isEmpty()) continue;
                out.accept(node(m));
                if (most == 1) return;
            }
            // Even an empty page can have another one after it.
            if (!page.yes("has_more")) return;
            page = call("files/list_folder/continue", Json.of("cursor", page.text("cursor")), folder.name, stop);
        }
    }

    @Override
    List<Node> named(Node folder, String name, Stop stop) throws IOException {
        try {
            return Collections.singletonList(node(call("files/get_metadata", Json.of("path", folder.id + "/" + name), name, stop)));
        } catch (ApiException e) {
            if (e.kind == Kind.NOT_FOUND || e.kind == Kind.BAD_NAME) return Collections.emptyList();
            throw e;
        }
    }

    @Override
    Node way(Node folder, String name, Stop stop) {
        Node n = new Node(folder.id + "/" + name, name, true);
        n.sure = false;
        return n;
    }

    @Override
    boolean empty(Node folder, Stop stop) throws IOException {
        boolean[] some = {false};
        list(folder, 1, n -> some[0] = true, stop);
        return !some[0];
    }

    @Override
    Reply read(Node file, long from, long to, Stop stop) throws IOException {
        if (!file.type.isEmpty()) throw new SourceException(Kind.UNSUPPORTED, "“" + file.name + "” only exists on the web. Show it there.");
        return api.call(content("files/download", Json.of("path", file.version.isEmpty() ? file.id : "rev:" + file.version), file.name)
                .header("Range", "bytes=" + from + "-" + (to - 1)).header("Accept-Encoding", "identity").insist(60_000), stop);
    }

    @Override
    Node makeFolder(Node folder, String name, Stop stop) throws IOException {
        String path = folder.id + "/" + name;
        Request q = Request.post(API + "files/create_folder_v2").json(Json.of("path", path)).about(name);
        try {
            return node(api.json(q, stop).at("metadata"), true);
        } catch (ApiException e) {
            if (e.kind == Kind.EXISTS && q.unsure) return way(folder, name, stop);
            throw e;
        }
    }

    private Node relocate(String what, Node item, String to, Stop stop) throws IOException {
        Request q = Request.post(API + what).json(Json.of("from_path", item.id, "to_path", to)).about(item.name).patience(300_000);
        try {
            return node(api.json(q, stop).at("metadata"), item.folder);
        } catch (ApiException e) {
            // The first try went through, and only its answer got lost.
            if (q.unsure && (e.code.startsWith("from_lookup/not_found") || e.code.startsWith("to/conflict"))) {
                List<Node> there = named(new Node(to.substring(0, to.lastIndexOf('/')), "", true), to.substring(to.lastIndexOf('/') + 1), stop);
                if (!there.isEmpty() && there.get(0).folder == item.folder && there.get(0).size == item.size) return there.get(0);
            }
            throw e;
        }
    }

    @Override
    Node move(Node item, Node folder, String name, Stop stop) throws IOException {
        String to = folder.id + "/" + name;
        if (to.equals(item.id) || !to.equalsIgnoreCase(item.id)) return relocate("files/move_v2", item, to, stop);
        // For Dropbox, a name that only changes its case is the same name. So it gets another one first.
        Node between = relocate("files/move_v2", item, folder.id + "/" + FilePath.numbered(name, 1 + new Random().nextInt(1_000_000)), stop);
        try {
            return relocate("files/move_v2", between, to, stop);
        } catch (IOException e) {
            relocate("files/move_v2", between, item.id, Stop.NEVER);
            throw e;
        }
    }

    @Override
    Node copy(Node item, Node folder, String name, Stop stop) throws IOException {
        return relocate("files/copy_v2", item, folder.id + "/" + name, stop);
    }

    @Override
    void trash(Node item, Stop stop) throws IOException {
        Request q = Request.post(API + "files/delete_v2").json(Json.of("path", item.id)).about(item.name).patience(300_000);
        try {
            api.json(q, stop);
        } catch (ApiException e) {
            if (e.kind != Kind.NOT_FOUND || !q.unsure) throw e;
        }
    }

    @Override
    void restore(Node item, Stop stop) throws IOException {
        if (item.version.isEmpty()) {
            throw new SourceException(Kind.UNSUPPORTED, "Dropbox only brings back folders on its website, under “Deleted files”.");
        }
        call("files/restore", Json.of("path", item.id, "rev", item.version), item.name, stop);
    }

    @Override
    boolean canSetTime() {
        return false;
    }

    @Override
    Node setTime(Node file, long modified, Stop stop) throws IOException {
        throw new SourceException(Kind.UNSUPPORTED, "Dropbox doesn't let the time of a file be changed.");
    }

    @Override
    Space space(Stop stop) throws IOException {
        Json s = call("users/get_space_usage", null, "", stop), all = s.at("allocation");
        boolean team = all.text(".tag").equals("team");
        long total = all.number("allocated", -1), used = team ? all.number("used", -1) : s.number("used", -1);
        return total <= 0 || used < 0 ? null : new Space(total, Math.max(0, total - used));
    }

    @Override
    String page(Node item, Stop stop) {
        StringBuilder b = new StringBuilder("https://www.dropbox.com/home");
        for (String n : (item.folder ? item.id : item.parent).split("/")) if (!n.isEmpty()) b.append('/').append(Request.encode(n));
        return item.folder ? b.toString() : b + "?preview=" + Request.encode(item.name);
    }

    @Override
    boolean anyCase() {
        return true;
    }

    @Override
    boolean same(Node a, Node b) {
        return a.id.equalsIgnoreCase(b.id);
    }

    @Override
    String uploadSum() {
        return Sum.BLOCKS;
    }

    @Override
    Upload upload(Node folder, String name, Node replace, long size) {
        return new Session(folder.id + "/" + name, name, replace);
    }

    /** https://www.dropbox.com/developers/documentation/http/documentation#files-upload_session-start */
    private final class Session extends Upload {
        private final String path;
        private final Node replace;
        private String session;
        private Sum sum;

        Session(String path, String name, Node replace) {
            super(PIECE, name);
            this.path = path;
            this.replace = replace;
        }

        /** What becomes of the data. Only the version that was there is replaced, and not a newer one that nobody has seen. */
        private Map<String, Object> target() {
            return Json.of("path", path, "mode", replace == null ? "add" : Json.of(".tag", "update", "update", replace.version), "autorename", false,
                    "client_modified", modified < 0 ? null : Instant.ofEpochMilli(modified).truncatedTo(ChronoUnit.SECONDS).toString());
        }

        private Map<String, Object> cursor(long at) {
            return Json.of("session_id", session, "offset", at);
        }

        private void start(Stop stop) throws IOException {
            session = api.json(content("files/upload_session/start", Json.of("close", false), name), stop).text("session_id");
        }

        @Override
        void next(byte[] b, Stop stop) throws IOException {
            if (session == null) start(stop);
            push(b, b.length, -1, stop);
        }

        @Override
        Node last(byte[] b, int length, Sum sum, Stop stop) throws IOException {
            this.sum = sum;
            push(b, length, sent() + length, stop);
            session = null;
            return node(done, false);
        }

        @Override
        long send(byte[] b, int off, int len, long at, long whole, Stop stop) throws IOException {
            Request q;
            if (session == null) {
                Map<String, Object> to = target();
                to.put("content_hash", sum.digits);
                q = content("files/upload", to, name);
            } else {
                q = whole < 0 ? content("files/upload_session/append_v2", Json.of("cursor", cursor(at)), name)
                        : content("files/upload_session/finish", Json.of("cursor", cursor(at), "commit", target()), name);
            }
            return position(q.bytes(b, off, len), at + len, whole, stop);
        }

        /** Adds nothing at the position where the service should be. If it is somewhere else, it says so. */
        @Override
        long ask(long at, long whole, Stop stop) throws IOException {
            if (whole >= 0) {
                List<Node> there = named(new Node(path.substring(0, path.lastIndexOf('/')), "", true), name, stop);
                if (!there.isEmpty() && there.get(0).sum != null && there.get(0).sum.digits.equals(sum.digits)
                        && (replace == null || !there.get(0).version.equals(replace.version))) {
                    done = call("files/get_metadata", Json.of("path", path), name, stop);
                    return whole;
                }
                if (session == null) return at;
            }
            return position(content("files/upload_session/append_v2", Json.of("cursor", cursor(at)), name), at, -1, stop);
        }

        private long position(Request q, long end, long whole, Stop stop) throws IOException {
            try {
                Json a = api.json(q.once(), stop);
                if (whole >= 0) done = a;
                return end;
            } catch (ApiException e) {
                Json error = e.answer.at("error");
                long at = error.number("correct_offset", error.at("lookup_failed").number("correct_offset", -1));
                if (at >= 0) return at;
                if (e.kind == Kind.NOT_FOUND) throw new SourceException(Kind.DAMAGED, "Dropbox gave up the upload of “" + name + "”. Try it again.", e);
                throw e;
            }
        }
    }
}
