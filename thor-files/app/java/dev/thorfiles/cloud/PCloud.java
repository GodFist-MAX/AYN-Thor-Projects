package dev.thorfiles.cloud;

import dev.thorfiles.fs.FileSink;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.SourceException.Kind;
import dev.thorfiles.fs.Space;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.fs.StoppedException;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.function.Consumer;

/** pCloud: https://docs.pcloud.com/. Its IDs are "d" and a number for a folder, "f" and a number for a file. */
final class PCloud extends Remote {
    static final Service SERVICE = new PCloudService();

    /** A file up to this size stays in memory while it is sent, so that it can be sent again. */
    private static final int PIECE = 16 << 20;

    /** The servers in the United States and in Europe know nothing of each other's accounts. */
    private final String server;

    PCloud(Api api, String host) {
        super(api);
        server = "https://" + host + "/";
    }

    /** All calls take their fields as a form: name, value, name, value. */
    private Request call(String what, String about, Object... fields) {
        Object[] all = Arrays.copyOf(fields, fields.length + 2);
        all[fields.length] = "timeformat";
        all[fields.length + 1] = "timestamp";
        return Request.post(server + what).form(all).about(about).patience(120_000);
    }

    private static String number(Node n) {
        return n.id.substring(1);
    }

    private static String idField(Node n) {
        return n.folder ? "folderid" : "fileid";
    }

    private static Long seconds(long ms) {
        return ms < 0 ? null : ms / 1000;
    }

    @Override
    Who who(Stop stop) throws IOException {
        Json u = api.json(call("userinfo", ""), stop);
        return new Who(u.text("userid"), u.text("email"));
    }

    @Override
    boolean revoke(String lasting, Stop stop) throws IOException {
        return api.json(call("logout", ""), stop).yes("auth_deleted");
    }

    @Override
    Node root(Stop stop) {
        return new Node("d0", "", true);
    }

    private static Node node(Json m, Node folder) {
        Node n = new Node(m.text("id"), m.text("name"), m.yes("isfolder"));
        n.parent = folder.id;
        n.path = folder.path + "/" + n.name;
        // Only the folder itself is known to say it.
        n.sealed = folder.sealed || m.yes("encrypted");
        if (!n.folder) n.size = m.number("size", -1);
        long t = m.number("modified", -1);
        n.modified = t < 0 ? -1 : t * 1000;
        return n;
    }

    @Override
    void list(Node folder, Consumer<Node> out, Stop stop) throws IOException {
        // All of it comes in one answer, so the items are taken out while it arrives.
        api.json(call("listfolder", folder.name, "folderid", number(folder)), "contents", m -> out.accept(node(m, folder)), stop);
    }

    @Override
    List<Node> named(Node folder, String name, Stop stop) throws IOException {
        try {
            return Collections.singletonList(node(api.json(call("stat", name, "path", folder.path + "/" + name), stop).at("metadata"), folder));
        } catch (ApiException e) {
            if (e.kind != Kind.NOT_FOUND && e.kind != Kind.BAD_NAME) throw e;
        }
        Node n = way(folder, name, stop);
        return n == null ? Collections.emptyList() : Collections.singletonList(n);
    }

    @Override
    Node way(Node folder, String name, Stop stop) throws IOException {
        try {
            return node(api.json(call("listfolder", name, "path", folder.path + "/" + name, "nofiles", 1), stop).at("metadata"), folder);
        } catch (ApiException e) {
            if (e.kind == Kind.NOT_FOUND || e.kind == Kind.BAD_NAME) return null;
            throw e;
        }
    }

    @Override
    boolean empty(Node folder, Stop stop) throws IOException {
        boolean[] some = {false};
        api.json(call("listfolder", folder.name, "folderid", number(folder)), "contents", m -> some[0] = true, stop);
        return !some[0];
    }

    /** Folders with encrypted files can be anywhere, and with them in it, a folder would be gone for good. */
    @Override
    void checkTrash(Node item, Stop stop) throws IOException {
        if (!item.folder) return;
        List<String> found = new ArrayList<>();
        api.json(call("listfolder", item.name, "folderid", number(item), "recursive", 1, "nofiles", 1), "contents", m -> sealed(m, found), stop);
        if (!found.isEmpty()) throw new SourceException(Kind.DENIED, "“" + found.get(0) + "” in there is encrypted, and only pCloud's own app can delete it.");
    }

    private static void sealed(Json folder, List<String> found) {
        if (folder.yes("encrypted")) found.add(folder.text("name"));
        for (Json m : folder.at("contents").list()) sealed(m, found);
    }

    /** pCloud looks by itself whether the folder is empty. */
    @Override
    void trashEmpty(Node folder, Stop stop) throws IOException {
        gone(call("deletefolder", folder.name, "folderid", number(folder)), stop);
    }

    @Override
    void trash(Node item, Stop stop) throws IOException {
        gone(call(item.folder ? "deletefolderrecursive" : "deletefile", item.name, idField(item), number(item)), stop);
    }

    private void gone(Request q, Stop stop) throws IOException {
        try {
            api.json(q, stop);
        } catch (ApiException e) {
            if (e.kind != Kind.NOT_FOUND || !q.unsure) throw e;
        }
    }

    @Override
    void restore(Node item, Stop stop) throws IOException {
        api.json(call("trash_restore", item.name, idField(item), number(item)), stop);
    }

    /** The content comes from another server, whose address works for some hours and only for this file. */
    @Override
    Reply read(Node file, long from, long to, Stop stop) throws IOException {
        String range = "bytes=" + from + "-" + (to - 1), at = file.ready;
        if (at != null) {
            try {
                return content(at, file, range, stop);
            } catch (ApiException e) {
                file.ready = null;
            }
        }
        Json link = api.json(call("getfilelink", file.name, "fileid", number(file), "skipfilename", 1).insist(60_000), stop);
        List<Json> hosts = link.at("hosts").list();
        if (hosts.isEmpty()) throw no(Kind.UNSUPPORTED, file.name);
        at = "https://" + hosts.get(0).text() + link.text("path");
        Reply r = content(at, file, range, stop);
        file.ready = at;
        return r;
    }

    private Reply content(String at, Node file, String range, Stop stop) throws IOException {
        return api.call(Request.get(at).open().header("Range", range).header("Accept-Encoding", "identity").about(file.name).insist(60_000), stop);
    }

    @Override
    Sum sum(Node file, Stop stop) throws IOException {
        if (file.sum == null) file.sum = Sum.of(Sum.SHA1, api.json(call("checksumfile", file.name, "fileid", number(file)), stop).text("sha1"));
        return file.sum;
    }

    @Override
    Node makeFolder(Node folder, String name, Stop stop) throws IOException {
        Request q = call("createfolder", name, "folderid", number(folder), "name", name);
        try {
            return node(api.json(q, stop).at("metadata"), folder);
        } catch (ApiException e) {
            Node made = e.kind == Kind.EXISTS && q.unsure ? way(folder, name, stop) : null;
            if (made == null) throw e;
            return made;
        }
    }

    @Override
    Node move(Node item, Node folder, String name, Stop stop) throws IOException {
        return node(api.json(call(item.folder ? "renamefolder" : "renamefile", item.name, idField(item), number(item),
                "tofolderid", number(folder), "toname", name), stop).at("metadata"), folder);
    }

    /** Only files, because pCloud takes no time for what is in a copied folder. */
    @Override
    Node copy(Node item, Node folder, String name, Stop stop) throws IOException {
        if (item.folder) return null;
        Request q = call("copyfile", name, "fileid", number(item), "tofolderid", number(folder), "toname", name, "noover", 1, "mtime", seconds(item.modified));
        try {
            return node(api.json(q, stop).at("metadata"), folder);
        } catch (ApiException e) {
            List<Node> made = e.kind == Kind.EXISTS && q.unsure ? named(folder, name, stop) : Collections.emptyList();
            if (made.isEmpty() || made.get(0).size != item.size) throw e;
            return made.get(0);
        }
    }

    /** There is no call for it, but a copy onto itself gives a file a new time and keeps its ID. */
    @Override
    Node setTime(Node file, long modified, Stop stop) throws IOException {
        Node folder = new Node(file.parent, "", true);
        folder.path = file.path.substring(0, file.path.lastIndexOf('/'));
        return node(api.json(call("copyfile", file.name, "fileid", number(file), "tofolderid", number(folder), "toname", file.name,
                "mtime", seconds(modified)), stop).at("metadata"), folder);
    }

    @Override
    Space space(Stop stop) throws IOException {
        Json u = api.json(call("userinfo", ""), stop);
        long total = u.number("quota", -1), used = u.number("usedquota", -1);
        return total <= 0 || used < 0 ? null : new Space(total, Math.max(0, total - used));
    }

    @Override
    String page(Node item, Stop stop) {
        return "https://my.pcloud.com/#page=filemanager&folder=" + (item.folder ? item.id : item.parent).substring(1);
    }

    @Override
    boolean needsSize() {
        return true;
    }

    @Override
    String uploadSum() {
        return Sum.SHA1;
    }

    @Override
    String sumKind(Node file) {
        return Sum.SHA1;
    }

    @Override
    Upload upload(Node folder, String name, Node replace, long size) {
        return new Parted(folder, name, replace, size);
    }

    /**
     * pCloud takes a file in one go, and a lost connection can leave half of it behind. So it gets a name of its own
     * until all of it is there, and then the real one. A file that it replaces stays as an older version.
     */
    private final class Parted extends Upload {
        private final Node folder, replace;
        private final String part = FileSink.partName();
        private final long size;
        private Sending sending;
        private Request request;
        private boolean started;

        Parted(Node folder, String name, Node replace, long size) {
            super(PIECE, name);
            this.folder = folder;
            this.replace = replace;
            this.size = size;
        }

        @Override
        String part() {
            return part;
        }

        private Request put() {
            started = true;
            return new Request("PUT", Request.url(server + "uploadfile", "folderid", number(folder), "filename", part, "nopartial", 1,
                    "mtime", seconds(modified), "timeformat", "timestamp")).header("Content-Type", "application/octet-stream").about(name).patience(300_000).insist(60_000);
        }

        /** Too big to keep, so this goes out only once. */
        @Override
        void next(byte[] b, Stop stop) throws IOException {
            if (sending == null) {
                request = put();
                sending = api.start(request, size, stop);
            }
            write(b, b.length);
        }

        private void write(byte[] b, int length) throws IOException {
            try {
                sending.write(b, 0, length);
            } catch (SourceException | StoppedException e) {
                throw e;
            } catch (IOException e) {
                throw broken(e);
            }
        }

        private SourceException broken(IOException e) {
            return new SourceException(Kind.OFFLINE, "The connection broke while “" + name + "” was on its way to pCloud. Try it again.", e);
        }

        @Override
        Node last(byte[] b, int length, Sum sum, Stop stop) throws IOException {
            Json a;
            if (sending != null) {
                write(b, length);
                a = api.finish(sending, request);
            } else {
                a = api.json(length == 0 ? emptyFile() : put().bytes(b, 0, length), stop);
            }
            List<Json> made = a.at("metadata").list(), sums = a.at("checksums").list();
            if (made.isEmpty()) throw no(Kind.DAMAGED, name);
            Node there = node(made.get(0), folder);
            there.sum = sums.isEmpty() ? null : Sum.of(Sum.SHA1, sums.get(0).text("sha1"));
            Sum got = sum(there, stop);
            if (got == null || !got.digits.equals(sum.digits)) throw no(Kind.DAMAGED, name);
            // Renaming replaces what has the name, so a new file looks once more right before it.
            if (replace == null && !named(folder, name, stop).isEmpty()) throw no(Kind.EXISTS, name);
            Node done = move(there, folder, name, stop);
            done.sum = got;
            started = false;
            return done;
        }

        /** pCloud doesn't take an empty body, but an empty file in a form. */
        private Request emptyFile() {
            started = true;
            String line = "thor-files-" + Long.toHexString(System.nanoTime());
            ByteArrayOutputStream form = new ByteArrayOutputStream();
            Object[] fields = {"folderid", number(folder), "nopartial", 1, "mtime", seconds(modified), "timeformat", "timestamp"};
            for (int i = 0; i < fields.length; i += 2) {
                if (fields[i + 1] != null) text(form, "--" + line + "\r\nContent-Disposition: form-data; name=\"" + fields[i] + "\"\r\n\r\n" + fields[i + 1] + "\r\n");
            }
            text(form, "--" + line + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"" + part
                    + "\"\r\nContent-Type: application/octet-stream\r\n\r\n\r\n--" + line + "--\r\n");
            return Request.post(server + "uploadfile").header("Content-Type", "multipart/form-data; boundary=" + line)
                    .bytes(form.toByteArray(), 0, form.size()).about(name);
        }

        private void text(ByteArrayOutputStream out, String s) {
            byte[] b = s.getBytes(StandardCharsets.UTF_8);
            out.write(b, 0, b.length);
        }

        @Override
        public void close() {
            if (sending != null) sending.close();
            if (!started) return;
            started = false;
            try {
                api.json(call("deletefile", part, "path", folder.path + "/" + part).once().patience(5_000), Stop.NEVER);
            } catch (IOException e) {
                // There is nothing to delete if nothing had arrived.
            }
        }
    }
}
