package dev.thorfiles.cloud;

import java.io.IOException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/** Dropbox, after its OpenAPI description, https://docs.dropboxapi.com/openapi/dropbox-api.json. */
final class DropboxStandIn extends StandIn {
    private static final Set<String> SCOPES = new TreeSet<>(Arrays.asList("account_info.read", "files.metadata.read", "files.content.read", "files.content.write"));

    private static final class Session {
        byte[] got = new byte[0];
        boolean closed;
    }

    private static final class No extends Exception {
        final String summary;
        final Object error;

        No(String summary, Object error) {
            super(summary);
            this.summary = summary;
            this.error = error;
        }
    }

    static final String ROOT = "id:root";
    private final Map<String, Session> sessions = new HashMap<>();
    private final Map<String, String[]> cursors = new HashMap<>();
    /** What is in the trash, by its last rev. */
    private final Map<String, Item> versions = new HashMap<>();
    /** The content that files had before, by its rev. */
    private final Map<String, byte[]> earlier = new HashMap<>();

    DropboxStandIn(Server server) throws IOException {
        super(server);
        clients.put("dropboxappkey01", "");
        item(ROOT, "", "", true);
    }

    @Override
    Service service() {
        return Dropbox.SERVICE;
    }

    private static String rev(Item i) {
        return String.format("%013x", i.id.hashCode() * 4096L + i.version & 0xfffffffffffffL);
    }

    Item file(String parent, String name, byte[] data) {
        Item i = item("id:" + random(22), parent, name, false);
        i.data = data;
        return i;
    }

    Item folder(String parent, String name) {
        return item("id:" + random(22), parent, name, true);
    }

    private String path(Item i) {
        return i.id.equals(ROOT) ? "" : path(items.get(i.parent)) + "/" + i.name;
    }

    private static No no(String summary, Object error) {
        return new No(summary, error);
    }

    private static Map<String, Object> tag(String... tags) {
        Map<String, Object> m = Json.of(".tag", tags[tags.length - 1]);
        for (int i = tags.length - 2; i >= 0; i--) m = Json.of(".tag", tags[i], tags[i], m);
        return m;
    }

    private Item find(String path) throws No {
        if (path.startsWith("id:")) return items.get(path);
        if (!path.isEmpty() && !path.startsWith("/") || path.endsWith("/")) throw no("path/malformed_path/..", tag("path", "malformed_path"));
        Item i = items.get(ROOT);
        for (String name : path.isEmpty() ? new String[0] : path.substring(1).split("/", -1)) i = i == null ? null : child(i.id, name, true);
        return i;
    }

    private Item there(String path, String what) throws No {
        Item i = find(path);
        if (i == null) throw no(what + "/not_found/..", tag(what, "not_found"));
        return i;
    }

    private Object show(Item i, boolean tagged) {
        if (i.folder) return Json.of(".tag", tagged ? "folder" : null, "name", i.name, "path_display", path(i));
        return Json.of(".tag", tagged ? "file" : null, "name", i.name, "path_display", path(i), "client_modified",
                Instant.ofEpochMilli(i.modified).truncatedTo(ChronoUnit.SECONDS).toString(), "rev", rev(i), "size", i.data.length,
                "is_downloadable", !i.more.containsKey("web"), "content_hash", sum(Sum.BLOCKS, i.data));
    }

    @Override
    public synchronized Server.Answer answer(Server.Call c) throws IOException {
        if (c.host.equals("www.dropbox.com")) return page(c);
        boolean content = c.host.equals("content.dropboxapi.com");
        if (!content && !c.host.equals("api.dropboxapi.com")) return null;
        if (c.path.equals("/oauth2/token")) return token(c);
        if (!in(c, "")) return Server.Answer.json(401, Json.of("error_summary", "expired_access_token/..", "error", tag("expired_access_token")));
        String type = c.header("Content-Type");
        Json a;
        if (content) {
            String arg = c.header("Dropbox-API-Arg");
            if (!arg.chars().allMatch(x -> x >= 32 && x < 127)) mistake("a header can only have ASCII: " + arg);
            if (!type.equals("application/octet-stream")) mistake(c + " has the type " + type);
            a = Json.parse(arg);
        } else {
            if (!type.equals("application/json") && !type.equals("application/json; charset=utf-8")) {
                return bad("Error in call to API function: Bad HTTP \"Content-Type\" header: \"" + type + "\".");
            }
            a = c.json();
        }
        check(c, Calls.names(a));
        try {
            return run(c, c.path.substring("/2/".length()), a);
        } catch (No e) {
            return Server.Answer.json(409, Json.of("error_summary", e.summary, "error", e.error));
        }
    }

    private static Server.Answer bad(String text) {
        Server.Answer a = new Server.Answer(400).header("Content-Type", "text/plain; charset=utf-8");
        a.body = text.getBytes();
        return a;
    }

    // Sign-in, https://docs.dropboxapi.com/dropbox-api/docs/get-started/authorization

    private Server.Answer page(Server.Call c) throws IOException {
        Map<String, String> q = c.fields();
        String to = q.get("redirect_uri");
        if (!clients.containsKey(q.get("client_id"))) return Server.Answer.page("Invalid client_id");
        if (to != null && !to.equals("http://localhost:28417/")) return Server.Answer.page("Invalid redirect_uri");
        if (!"code".equals(q.get("response_type")) || !"S256".equals(q.get("code_challenge_method")) || !"offline".equals(q.get("token_access_type"))
                || !new TreeSet<>(Arrays.asList(q.getOrDefault("scope", "").split(" "))).equals(SCOPES)) return new Server.Answer(400);
        return allow(c, "Dropbox");
    }

    private Server.Answer token(Server.Call c) throws IOException {
        Map<String, String> f = c.form();
        check(c, f.keySet());
        if (!clients.containsKey(f.get("client_id"))) return no("invalid_client", "Invalid client_id or client_secret");
        if ("refresh_token".equals(f.get("grant_type"))) {
            if (!lasting.contains(f.get("refresh_token"))) return StandIn.no("invalid_grant", "refresh token is invalid or revoked");
            return json(c, Json.of("access_token", newAccess(""), "expires_in", 14400, "token_type", "bearer"));
        }
        String wrong = wrongCode(f, true);
        if (wrong != null) return StandIn.no("invalid_grant", wrong);
        return json(c, Json.of("access_token", newAccess(""), "expires_in", 14400, "token_type", "bearer", "refresh_token", newLasting(),
                "scope", scope(f.get("code")), "uid", "12345", "account_id", "dbid:AAH4f99T0taONIb" + user.hashCode()));
    }

    // Files

    private Server.Answer run(Server.Call c, String what, Json a) throws IOException, No {
        switch (what) {
            case "auth/token/revoke":
                access.clear();
                lasting.clear();
                return new Server.Answer(200);
            case "users/get_current_account": return json(c, Json.of("account_id", "dbid:AAH4f99T0taONIb" + user.hashCode(), "email", user));
            case "users/get_space_usage": {
                long used = other;
                for (Item i : items.values()) if (!i.trashed) used += i.data.length;
                return json(c, Json.of("used", used, "allocation", Json.of(".tag", "individual", "allocated", 2_147_483_648L)));
            }
            case "files/list_folder": {
                Item f = there(a.text("path"), "path");
                if (a.text("path").equals("/")) return bad("Error in call to API function \"files/list_folder\": request body: path: Specify the root folder as an empty string rather than as \"/\".");
                if (!f.folder) throw no("path/not_folder/..", tag("path", "not_folder"));
                long limit = a.number("limit", 2000);
                if (limit < 1 || limit > 2000) return bad("limit: must be between 1 and 2000");
                return list(c, f.id, 0, (int) Math.min(limit, pageSize));
            }
            case "files/list_folder/continue": {
                String[] at = cursors.get(a.text("cursor"));
                if (at == null) throw no("reset/..", tag("reset"));
                return list(c, at[0], Integer.parseInt(at[1]), Integer.parseInt(at[2]));
            }
            case "files/get_metadata":
                if (a.text("path").isEmpty()) return bad("Error in call to API function \"files/get_metadata\": request body: path: The root folder is unsupported.");
                return json(c, show(there(a.text("path"), "path"), true));
            case "files/create_folder_v2": {
                Item i = place(a.text("path"), "path", null);
                i.folder = true;
                return json(c, Json.of("metadata", show(i, false)));
            }
            case "files/delete_v2": {
                Item i = there(a.text("path"), "path_lookup");
                Object m = show(i, true);
                i.trashed = true;
                versions.put(rev(i), i);
                @SuppressWarnings("unchecked") Map<String, Object> shown = (Map<String, Object>) m;
                shown.keySet().retainAll(Arrays.asList(".tag", "name", "path_display"));
                return json(c, Json.of("metadata", m));
            }
            case "files/restore": {
                Item i = versions.get(a.text("rev"));
                if (i == null) throw no("invalid_revision/..", tag("invalid_revision"));
                i.trashed = false;
                return json(c, show(i, false));
            }
            case "files/move_v2": case "files/copy_v2": return relocate(c, what.contains("move"), a);
            case "files/download": {
                String path = a.text("path");
                byte[] before = path.startsWith("rev:") ? earlier.get(path.substring(4)) : null;
                if (before != null) return Server.Answer.bytes(before, c);
                Item i = path.startsWith("rev:") ? null : there(path, "path");
                if (i == null) for (Item o : items.values()) if (!o.folder && !o.trashed && ("rev:" + rev(o)).equals(path)) i = o;
                if (i == null) throw no("path/not_found/..", tag("path", "not_found"));
                if (i.folder) throw no("path/not_file/..", tag("path", "not_file"));
                if (i.more.containsKey("web")) throw no("unsupported_file/..", tag("unsupported_file"));
                return Server.Answer.bytes(i.data, c).header("Dropbox-API-Result", Json.writeAscii(show(i, false)));
            }
            case "files/upload":
                if (c.body.length > 150 << 20) return bad("too big");
                byte[] data = arrived(c.body);
                if (a.has("content_hash") && !same(data, Sum.BLOCKS, a.text("content_hash"))) throw no("content_hash_mismatch/..", tag("content_hash_mismatch"));
                return json(c, show(commit(a, data, "path"), false));
            case "files/upload_session/start": {
                Session s = new Session();
                s.got = c.body;
                String id = "AAAAAAAA" + random(20);
                sessions.put(id, s);
                return json(c, Json.of("session_id", id));
            }
            case "files/upload_session/append_v2": {
                append(a.at("cursor"), c.body, false);
                return new Server.Answer(200);
            }
            case "files/upload_session/finish": {
                Session s = append(a.at("cursor"), c.body, true);
                Item i = commit(a.at("commit"), arrived(s.got), "path");
                s.closed = true;
                s.got = new byte[0];
                return json(c, show(i, false));
            }
            default: throw new IOException("what is " + what);
        }
    }

    private Server.Answer list(Server.Call c, String folder, int from, int size) throws IOException {
        List<Item> all = in(folder);
        List<Object> shown = new ArrayList<>();
        int to = emptyFirst && !c.path.endsWith("/continue") ? 0 : Math.min(all.size(), from + size);
        for (Item i : all.subList(Math.min(from, to), to)) shown.add(show(i, true));
        String cursor = "cursor-" + random(20);
        cursors.put(cursor, new String[] {folder, "" + to, "" + size});
        return json(c, Json.of("entries", shown, "cursor", cursor, "has_more", to < all.size() || to == 0 && emptyFirst && !c.path.endsWith("/continue")));
    }

    private Session append(Json cursor, byte[] data, boolean finish) throws No {
        Session s = sessions.get(cursor.text("session_id"));
        String in = finish ? "lookup_failed/" : "";
        if (s == null) throw no(in + "not_found/..", finish ? tag("lookup_failed", "not_found") : tag("not_found"));
        if (s.closed) throw no(in + "closed/..", finish ? tag("lookup_failed", "closed") : tag("closed"));
        if (cursor.number("offset", -1) != s.got.length) {
            Map<String, Object> at = Json.of(".tag", "incorrect_offset", "correct_offset", s.got.length);
            throw no(in + "incorrect_offset/..", finish ? Json.of(".tag", "lookup_failed", "lookup_failed", at) : at);
        }
        byte[] now = Arrays.copyOf(s.got, s.got.length + data.length);
        System.arraycopy(data, 0, now, s.got.length, data.length);
        s.got = now;
        return s;
    }

    private Item commit(Json to, byte[] data, String what) throws No {
        Item old = find(to.text("path"));
        String mode = to.at("mode").text().isEmpty() ? to.at("mode").text(".tag") : to.text("mode");
        if (old != null && old.folder) throw no(what + "/conflict/folder/..", Json.of(".tag", what, "reason", tag("conflict", "folder")));
        if (old != null && !Arrays.equals(old.data, data)) {
            boolean fits = mode.equals("overwrite") || mode.equals("update") && to.at("mode").text("update").equals(rev(old));
            if (!fits) throw no(what + "/conflict/file/..", Json.of(".tag", what, "reason", tag("conflict", "file")));
        }
        Item i = old == null ? place(to.text("path"), what, null) : old;
        if (old != null) earlier.put(rev(old), old.data);
        i.data = data;
        i.version++;
        i.modified = to.has("client_modified") ? Drive.time(to.text("client_modified")) : System.currentTimeMillis();
        return i;
    }

    /** Puts an item at a path. Folders on the way that aren't there are made, as Dropbox does it. */
    private Item place(String path, String what, Item moved) throws No {
        if (path.isEmpty() || !path.startsWith("/") || path.endsWith("/")) throw no(what + "/malformed_path/..", tag(what, "malformed_path"));
        Item in = items.get(ROOT);
        String[] names = path.substring(1).split("/", -1);
        for (int n = 0; n < names.length; n++) {
            if (names[n].isEmpty() || names[n].equals(".") || names[n].equals("..")) throw no(what + "/malformed_path/..", tag(what, "malformed_path"));
            if (names[n].length() > 255) throw no(what + "/disallowed_name/..", tag(what, "disallowed_name"));
            Item next = child(in.id, names[n], true);
            if (n == names.length - 1) {
                if (next != null) throw no(what + "/conflict/" + (next.folder ? "folder" : "file") + "/..", tag(what, "conflict", next.folder ? "folder" : "file"));
                if (moved == null) return file(in.id, names[n], new byte[0]);
                moved.parent = in.id;
                moved.name = names[n];
                return moved;
            }
            if (next != null && !next.folder) throw no(what + "/conflict/file_ancestor/..", tag(what, "conflict", "file_ancestor"));
            in = next == null ? folder(in.id, names[n]) : next;
        }
        throw new AssertionError();
    }

    private Server.Answer relocate(Server.Call c, boolean move, Json a) throws IOException, No {
        Item i = there(a.text("from_path"), "from_lookup");
        String to = a.text("to_path");
        if (path(i).equalsIgnoreCase(to)) throw no("duplicated_or_nested_paths/..", tag("duplicated_or_nested_paths"));
        if (i.folder && (to + "/").toLowerCase().startsWith(path(i).toLowerCase() + "/")) throw no("cant_move_folder_into_itself/..", tag("cant_move_folder_into_itself"));
        Item now = place(to, "to", move ? i : null);
        if (!move) copy(i, now);
        return json(c, Json.of("metadata", show(now, true)));
    }

    private void copy(Item from, Item to) {
        to.folder = from.folder;
        to.data = from.data;
        to.modified = from.modified;
        for (Item i : in(from.id)) copy(i, i.folder ? folder(to.id, i.name) : file(to.id, i.name, i.data));
    }
}
