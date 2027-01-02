package dev.thorfiles.cloud;

import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Google Drive, after https://developers.google.com/workspace/drive/api/guides and its description of 2026-12-15. */
final class GoogleStandIn extends StandIn {
    static final String FOLDER = "application/vnd.google-apps.folder", SCOPE = "https://www.googleapis.com/auth/drive";
    private static final int CHUNK = 256 << 10;

    private static final class Session {
        Item old;
        Json about;
        String fields;
        long length = -1;
        byte[] got = new byte[0];
        boolean done;
    }

    final String root = "0AFakeRootOfAnnasDrive";
    private final Map<String, Session> sessions = new HashMap<>();
    private final Set<String> ids = new HashSet<>();
    private final Map<String, String> pages = new HashMap<>();
    /** Lists show the state of this moment as long as it is set, as they do for some seconds after a change. */
    private Map<String, String[]> lagging;
    /** The scopes that the user ticks. */
    String granted = SCOPE;

    GoogleStandIn(Server server) throws IOException {
        super(server);
        clients.put("android-client.apps.googleusercontent.com", "");
        item(root, "", "My Drive", true);
    }

    @Override
    Service service() {
        return Drive.SERVICE;
    }

    String newId() {
        return "1" + random(32, "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_");
    }

    Item file(String parent, String name, byte[] data) {
        Item i = item(newId(), parent, name, false);
        i.data = data;
        i.more.put("mime", "application/octet-stream");
        return i;
    }

    Item folder(String parent, String name) {
        return item(newId(), parent, name, true);
    }

    /** A document that only exists on Google's pages. */
    Item document(String parent, String name, String kind) {
        Item i = file(parent, name, ("exported " + name).getBytes());
        i.more.put("mime", "application/vnd.google-apps." + kind);
        return i;
    }

    /** A PDF that a company has encrypted itself, see https://developers.google.com/workspace/cse/guides/handle-cse-files. */
    Item encrypted(String parent, String name, byte[] data) {
        Item i = file(parent, name, data);
        i.more.put("mime", "application/vnd.google-gsuite.encrypted; content=\"application/pdf\"");
        return i;
    }

    Item link(String parent, String name, Item target) {
        Item i = document(parent, name, "shortcut");
        i.more.put("target", target.id);
        return i;
    }

    synchronized void lag(boolean on) {
        lagging = null;
        if (!on) return;
        lagging = new HashMap<>();
        for (Item i : items.values()) lagging.put(i.id, new String[] {i.parent, i.name, "" + i.trashed});
    }

    private static Server.Answer error(int status, String reason, String message) {
        return Server.Answer.json(status, Json.of("error", Json.of("code", status, "message", message,
                "errors", Arrays.asList(Json.of("domain", "global", "reason", reason, "message", message)))));
    }

    @Override
    public synchronized Server.Answer answer(Server.Call c) throws IOException {
        switch (c.host) {
            case "accounts.google.com": return page(c);
            case "oauth2.googleapis.com": return c.path.equals("/token") ? token(c) : revoke(c);
            case "www.googleapis.com": break;
            default: return null;
        }
        if (!in(c, "")) return error(401, "authError", "Invalid Credentials");
        String path = c.path;
        if (path.startsWith("/upload/drive/v3/files")) return upload(c, path.substring(22));
        path = path.substring("/drive/v3/".length());
        boolean json = c.header("Content-Type").startsWith("application/json");
        Json body = json ? c.json() : Json.NONE;
        check(c, Calls.names(body));
        if (path.equals("about")) return about(c);
        if (path.equals("files/generateIds")) {
            List<String> all = new ArrayList<>();
            for (int n = Integer.parseInt(c.fields().getOrDefault("count", "10")); n > 0; n--) all.add(newId());
            ids.addAll(all);
            return json(c, Json.of("ids", all));
        }
        if (path.equals("files")) return c.method.equals("GET") ? list(c) : create(c, body, null, new byte[0]);
        String[] p = path.split("/");
        String id = Server.Call.decode(p[1]);
        Item i = items.get(id.equals("root") ? root : id);
        if (i == null) return error(404, "notFound", "File not found: " + id + ".");
        if (p.length == 3 && p[2].equals("export")) return export(c, i);
        if (p.length == 3 && p[2].equals("copy")) {
            if (i.folder) return error(403, "fileNotCopyable", "This file cannot be copied by the user.");
            return create(c, body, i.more.get("mime"), i.data);
        }
        if (c.method.equals("PATCH")) return change(c, i, body);
        if (!"media".equals(c.fields().get("alt"))) return json(c, show(i, c.fields().get("fields")));
        if (i.folder || mime(i).startsWith("application/vnd.google-apps.")) return error(403, "fileNotDownloadable", "Only files with binary content can be downloaded.");
        return Server.Answer.bytes(i.data, c);
    }

    // Sign-in, https://developers.google.com/identity/protocols/oauth2/native-app

    private Server.Answer page(Server.Call c) throws IOException {
        Map<String, String> q = c.fields();
        String secret = clients.get(q.get("client_id")), to = q.getOrDefault("redirect_uri", "");
        if (secret == null) return new Server.Answer(401);
        boolean fits = secret.isEmpty() ? to.equals("dev.thorfiles:/oauth2redirect") : to.matches("http://(127\\.0\\.0\\.1|localhost|\\[::1\\]):[0-9]+/?");
        if (!fits || !"code".equals(q.get("response_type")) || !"S256".equals(q.get("code_challenge_method")) || !SCOPE.equals(q.get("scope"))) {
            return new Server.Answer(400);
        }
        return allow(c, "Google");
    }

    private Server.Answer token(Server.Call c) throws IOException {
        Map<String, String> f = c.form();
        check(c, f.keySet());
        String secret = clients.get(f.get("client_id"));
        if (secret == null) return no("invalid_client", "The OAuth client was not found.");
        if (!secret.equals(f.getOrDefault("client_secret", ""))) return no("invalid_request", "client_secret is missing.");
        if ("refresh_token".equals(f.get("grant_type"))) {
            if (!lasting.contains(f.get("refresh_token"))) return no("invalid_grant", "Token has been expired or revoked.");
            return json(c, Json.of("access_token", newAccess(""), "expires_in", 3599, "scope", SCOPE, "token_type", "Bearer"));
        }
        String wrong = wrongCode(f, true);
        if (wrong != null) return no("invalid_grant", wrong);
        return json(c, Json.of("access_token", newAccess(""), "expires_in", 3599, "refresh_token", newLasting(), "scope", granted, "token_type", "Bearer"));
    }

    private Server.Answer revoke(Server.Call c) {
        check(c, c.form().keySet());
        return lasting.remove(c.form().get("token")) ? Server.Answer.json(200, Json.of()) : no("invalid_token", "Token expired or revoked");
    }

    // Files

    private static String mime(Item i) {
        return i.folder ? FOLDER : i.more.get("mime");
    }

    /** Only the fields that were asked for. Without any, Google leaves almost all of them out. */
    private Map<String, Object> show(Item i, String fields) throws IOException {
        Map<String, Object> all = new LinkedHashMap<>();
        all.put("id", i.id);
        all.put("name", i.name);
        all.put("mimeType", mime(i));
        all.put("trashed", i.trashed);
        if (!i.parent.isEmpty()) all.put("parents", Arrays.asList(i.parent));
        all.put("modifiedTime", Instant.ofEpochMilli(i.modified).toString());
        all.put("webViewLink", "https://drive.google.com/file/d/" + i.id + "/view");
        all.put("capabilities", Json.of("canListChildren", i.folder && !i.more.containsKey("limited"), "canDownload", !i.folder));
        if (i.more.containsKey("target")) all.put("shortcutDetails", Json.of("targetId", i.more.get("target"), "targetMimeType", mime(items.get(i.more.get("target")))));
        else if (!i.folder) all.put("size", "" + i.data.length);
        if (!i.folder && !mime(i).startsWith("application/vnd.google-apps.")) all.put("md5Checksum", sum(Sum.MD5, i.data));
        return pick(all, fields == null ? "kind,id,name,mimeType" : fields);
    }

    /** Applies a list such as "id,files(id,name)" to an object. */
    private static Map<String, Object> pick(Map<String, Object> from, String fields) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (int at = 0; at < fields.length(); at++) {
            int end = at, depth = 0;
            for (; end < fields.length() && (depth > 0 || fields.charAt(end) != ','); end++) depth += fields.charAt(end) == '(' ? 1 : fields.charAt(end) == ')' ? -1 : 0;
            String one = fields.substring(at, end);
            at = end;
            int open = one.indexOf('(');
            Object v = from.get(open < 0 ? one : one.substring(0, open));
            if (v instanceof Map && open > 0) {
                @SuppressWarnings("unchecked") Map<String, Object> inner = (Map<String, Object>) v;
                v = pick(inner, one.substring(open + 1, one.length() - 1));
            } else if (v instanceof List && open > 0) {
                List<Object> all = new ArrayList<>();
                for (Object o : (List<?>) v) {
                    @SuppressWarnings("unchecked") Map<String, Object> inner = (Map<String, Object>) o;
                    all.add(pick(inner, one.substring(open + 1, one.length() - 1)));
                }
                v = all;
            }
            if (v != null) out.put(open < 0 ? one : one.substring(0, open), v);
        }
        return out;
    }

    private Server.Answer about(Server.Call c) throws IOException {
        long used = other;
        for (Item i : items.values()) used += i.data.length;
        String fields = c.fields().get("fields");
        if (fields == null) return error(400, "required", "The 'fields' parameter is required for this method.");
        return json(c, pick(Json.of("user", Json.of("displayName", "Anna Example", "emailAddress", user, "permissionId", "0123" + user.hashCode()),
                "storageQuota", Json.of("limit", "16106127360", "usage", "" + used, "usageInDrive", "" + used)), fields));
    }

    private Server.Answer list(Server.Call c) throws IOException {
        Map<String, String> q = c.fields();
        int size = Math.min(pageSize, Integer.parseInt(q.getOrDefault("pageSize", "100"))), from = 0;
        if (size > 1000) return error(400, "invalid", "Invalid value for pageSize.");
        if (q.containsKey("pageToken")) {
            if (!q.get("q").equals(pages.get(q.get("pageToken")))) return error(400, "invalid", "Invalid Value");
            from = Integer.parseInt(q.get("pageToken").substring(6));
        }
        List<Item> all = new ArrayList<>();
        for (Item i : items.values()) {
            String[] old = lagging == null ? null : lagging.get(i.id);
            if (lagging != null && old == null) continue;
            Item seen = i;
            if (old != null) {
                seen = new Item();
                seen.id = i.id;
                seen.parent = old[0];
                seen.name = old[1];
                seen.trashed = Boolean.parseBoolean(old[2]);
                seen.folder = i.folder;
                seen.data = i.data;
                seen.more.putAll(i.more);
            }
            Query query = new Query(q.get("q"), seen);
            // Somebody keeps that folder to himself. There is no error, only an empty list.
            if (query.fits() && !(items.containsKey(seen.parent) && items.get(seen.parent).more.containsKey("limited"))) all.add(seen);
        }
        if ("name".equals(q.get("orderBy"))) all.sort(Comparator.comparing((Item i) -> i.name, String.CASE_INSENSITIVE_ORDER));
        else mistake("the app wants lists in the order of names");
        List<Object> files = new ArrayList<>();
        if (emptyFirst && !q.containsKey("pageToken")) size = 0;
        for (Item i : all.subList(Math.min(from, all.size()), Math.min(from + size, all.size()))) files.add(show(i, "id,name,mimeType,size,modifiedTime,md5Checksum,parents,trashed,shortcutDetails,webViewLink"));
        String next = null;
        if (from + size < all.size() || size == 0) {
            next = "token-" + (from + size);
            pages.put(next, q.get("q"));
        }
        return json(c, pick(Json.of("nextPageToken", next, "files", files), q.get("fields")));
    }

    /** https://developers.google.com/workspace/drive/api/guides/ref-search-terms, as far as the app uses it. */
    private static final class Query {
        private final String text;
        private final Item item;
        private int at;

        Query(String text, Item item) {
            this.text = text;
            this.item = item;
        }

        boolean fits() {
            boolean yes = or();
            if (at != text.length()) throw new IllegalArgumentException("bad query at " + at + ": " + text);
            return yes;
        }

        private boolean take(String word) {
            while (at < text.length() && text.charAt(at) == ' ') at++;
            if (!text.startsWith(word, at)) return false;
            at += word.length();
            return true;
        }

        private boolean or() {
            boolean yes = and();
            while (take("or ")) yes |= and();
            return yes;
        }

        private boolean and() {
            boolean yes = term();
            while (take("and ")) yes &= term();
            return yes;
        }

        private String text() {
            StringBuilder b = new StringBuilder();
            while (text.charAt(at) != '\'') {
                if (text.charAt(at) == '\\') at++;
                b.append(text.charAt(at++));
            }
            at++;
            return b.toString();
        }

        private boolean term() {
            if (take("(")) {
                boolean yes = or();
                if (!take(")")) throw new IllegalArgumentException("bad query at " + at + ": " + text);
                return yes;
            }
            if (take("trashed = false")) return !item.trashed;
            if (take("sharedWithMe = true")) return item.more.containsKey("shared");
            if (take("name = '")) return item.name.equals(text());
            if (take("'")) {
                String id = text();
                if (take("in parents")) return item.parent.equals(id);
            }
            throw new IllegalArgumentException("bad query at " + at + ": " + text);
        }
    }

    private Server.Answer create(Server.Call c, Json about, String mime, byte[] data) throws IOException {
        String id = about.text("id"), parent = about.at("parents").list().isEmpty() ? root : about.at("parents").list().get(0).text();
        if (parent.equals("root")) parent = root;
        if (!id.isEmpty() && items.containsKey(id)) return error(409, "fileIdInUse", "A file already exists with the provided ID.");
        if (!id.isEmpty() && !ids.contains(id)) return error(400, "invalid", "The provided file ID is not usable.");
        if (!items.containsKey(parent)) return error(404, "notFound", "File not found: " + parent + ".");
        Item i = item(id.isEmpty() ? newId() : id, parent, about.has("name") ? about.text("name") : "Untitled", FOLDER.equals(about.text("mimeType")));
        i.data = data;
        i.more.put("mime", mime != null ? mime : about.has("mimeType") ? about.text("mimeType") : "application/octet-stream");
        i.modified = about.has("modifiedTime") ? Drive.time(about.text("modifiedTime")) : System.currentTimeMillis();
        i.trashed = items.get(parent).trashed;
        return json(c, show(i, c.fields().get("fields")));
    }

    private Server.Answer change(Server.Call c, Item i, Json to) throws IOException {
        Map<String, String> q = c.fields();
        if (i.more.containsKey("owner")) return error(403, "insufficientFilePermissions", "The user does not have sufficient permissions for this file.");
        String add = q.get("addParents");
        if (add != null) {
            if (!items.containsKey(add)) return error(404, "notFound", "File not found: " + add + ".");
            if (!i.parent.equals(q.get("removeParents"))) return error(403, "cannotAddParent", "Increasing the number of parents is not allowed");
            if (isIn(items.get(add), i.id)) return error(403, "parentNotAFolder", "A folder can't go into itself");
            i.parent = add;
        }
        if (to.has("name")) i.name = to.text("name");
        if (to.has("modifiedTime")) i.modified = Drive.time(to.text("modifiedTime"));
        if (to.has("trashed")) i.trashed = to.yes("trashed");
        i.version++;
        return json(c, show(i, q.get("fields")));
    }

    private Server.Answer export(Server.Call c, Item i) {
        if (!mime(i).startsWith("application/vnd.google-apps.")) return error(403, "fileNotExportable", "Export only supports Docs Editors files.");
        if (i.more.containsKey("huge")) return error(403, "exportSizeLimitExceeded", "This file is too large to be exported.");
        Server.Answer a = new Server.Answer(200).header("Content-Type", c.fields().get("mimeType"));
        a.body = i.data;
        return a;
    }

    // https://developers.google.com/workspace/drive/api/guides/manage-uploads#resumable

    private Server.Answer upload(Server.Call c, String rest) throws IOException {
        Map<String, String> q = c.fields();
        if (q.containsKey("upload_id")) return piece(c, sessions.get(q.get("upload_id")));
        Item old = rest.isEmpty() ? null : items.get(Server.Call.decode(rest.substring(1)));
        if (!rest.isEmpty() && old == null) return error(404, "notFound", "File not found.");
        boolean media = "media".equals(q.get("uploadType"));
        Json about = media ? Json.NONE : c.json();
        check(c, Calls.names(about));
        if (media) {
            old.data = c.body;
            old.modified = System.currentTimeMillis();
            old.version++;
            return json(c, show(old, q.get("fields")));
        }
        if (!"resumable".equals(q.get("uploadType"))) return error(400, "invalid", "Unknown upload type");
        if (old == null && !items.containsKey(about.at("parents").list().get(0).text())) return error(404, "notFound", "File not found.");
        Session s = new Session();
        s.old = old;
        s.about = about;
        s.fields = q.get("fields");
        String length = c.header("X-Upload-Content-Length");
        if (!length.isEmpty()) s.length = Long.parseLong(length);
        String id = random(30);
        sessions.put(id, s);
        return new Server.Answer(200).header("Location", "https://www.googleapis.com/upload/drive/v3/files?uploadType=resumable&upload_id=" + id);
    }

    private Server.Answer piece(Server.Call c, Session s) throws IOException {
        if (s == null) return error(404, "notFound", "No such upload.");
        if (c.method.equals("DELETE")) {
            sessions.values().remove(s);
            return new Server.Answer(499);
        }
        String range = c.header("Content-Range");
        String total = range.substring(range.indexOf('/') + 1);
        if (!range.startsWith("bytes */")) {
            if (s.done) return error(400, "invalid", "The upload has ended.");
            int from = Integer.parseInt(range.substring(6, range.indexOf('-'))), to = Integer.parseInt(range.substring(range.indexOf('-') + 1, range.indexOf('/'))) + 1;
            if (to - from != c.body.length || from != s.got.length) return error(400, "invalid", "Failed to parse Content-Range header.");
            if (!total.equals("*") && s.length >= 0 && Long.parseLong(total) != s.length) return error(400, "invalid", "The size has changed.");
            // Google may keep less than it got, always a multiple of 256 KB.
            int most = Math.min(c.body.length, keeps), keep = !total.equals("*") && from + most == Long.parseLong(total) ? most : most / CHUNK * CHUNK;
            byte[] now = Arrays.copyOf(s.got, from + keep);
            System.arraycopy(c.body, 0, now, from, keep);
            s.got = now;
            if (keep == 0) mistake("a piece has less than 256 KB: " + range);
        }
        if (!s.done && (total.equals("*") || s.got.length < Long.parseLong(total))) {
            Server.Answer a = new Server.Answer(308);
            return s.got.length == 0 ? a : a.header("Range", "bytes=0-" + (s.got.length - 1));
        }
        Server.Call end = new Server.Call();
        end.method = s.old == null ? "POST" : "PATCH";
        end.host = c.host;
        end.path = "/drive/v3/files" + (s.old == null ? "" : "/" + s.old.id);
        end.query = Request.url("", "fields", s.fields).substring(1);
        if (s.done) return json(end, show(s.old, s.fields));
        s.done = true;
        byte[] data = arrived(s.got);
        s.got = new byte[0];
        if (s.old == null) {
            Server.Answer a = create(end, s.about, null, data);
            s.old = new ArrayList<>(items.values()).get(items.size() - 1);
            return a;
        }
        s.old.data = data;
        s.old.version++;
        s.old.modified = s.about.has("modifiedTime") ? Drive.time(s.about.text("modifiedTime")) : System.currentTimeMillis();
        return json(end, show(s.old, s.fields));
    }

    /** The IDs of what is in a folder, in no order. */
    Set<String> ids(String folder) {
        Set<String> all = new HashSet<>();
        for (Item i : in(folder)) all.add(i.id);
        return Collections.unmodifiableSet(all);
    }
}
