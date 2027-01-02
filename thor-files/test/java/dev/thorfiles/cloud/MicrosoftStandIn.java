package dev.thorfiles.cloud;

import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/** OneDrive in Microsoft Graph, after https://learn.microsoft.com/en-us/graph/api/resources/onedrive and its OpenAPI description. */
final class MicrosoftStandIn extends StandIn {
    private static final int STEP = 320 << 10;
    private static final String GRAPH = "https://graph.microsoft.com";

    private static final class Session {
        Item parent, old;
        String name, conflict;
        long modified = -1, total = -1;
        byte[] got = new byte[0];
    }

    static final String DRIVE = "b!annas-drive", OTHER = "b!bens-drive", ROOT = "01ROOTANNA", OTHER_ROOT = "01ROOTBEN";
    private final Map<String, Session> sessions = new HashMap<>();
    /** Addresses that give out a file without a token, and how often they still do. */
    private final Map<String, String> ready = new HashMap<>();
    private final Map<String, String[]> jobs = new HashMap<>();
    private final Map<String, String[]> pages = new HashMap<>();
    /** An account of a company after April 1, 2027: no address is ready any more, and its server wants a token of its own. */
    boolean work;

    MicrosoftStandIn(Server server) throws IOException {
        super(server);
        clients.put("11111111-2222-3333-4444-555555555555", "");
        item(ROOT, "", "root", true).more.put("drive", DRIVE);
        item(OTHER_ROOT, "", "root", true).more.put("drive", OTHER);
    }

    @Override
    Service service() {
        return OneDrive.SERVICE;
    }

    @Override
    synchronized Item item(String id, String parent, String name, boolean folder) {
        Item i = super.item(id, parent, name, folder);
        if (items.containsKey(parent)) i.more.put("drive", items.get(parent).more.get("drive"));
        return i;
    }

    Item file(String parent, String name, byte[] data) {
        Item i = item("01" + random(32, "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"), parent, name, false);
        i.data = data;
        return i;
    }

    Item folder(String parent, String name) {
        return item("01" + random(32, "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"), parent, name, true);
    }

    /**
     * The Personal Vault, an entry that leads to a folder in another place. No app gets what is in it: some have got an
     * empty list, others an error, and while it is locked, nothing says that it is a folder. State: "empty", "error" or "locked".
     * https://github.com/microsoftgraph/msgraph-sdk-dotnet/discussions/2965, https://github.com/rclone/rclone/issues/8736
     */
    Item vault(String name, String state) {
        Item real = folder(OTHER_ROOT, "Vault"), entry = file(ROOT, name, new byte[0]);
        entry.more.put("leads to", real.id);
        real.more.put("vault", state);
        file(real.id, "passport.jpg", new byte[] {1, 2, 3});
        return entry;
    }

    private static Server.Answer error(int status, String code, String message) {
        return Server.Answer.json(status, Json.of("error", Json.of("code", code, "message", message, "innerError", Json.of("request-id", "0"))));
    }

    private String files() {
        return work ? "https://contoso-my.sharepoint.com" : "https://my.microsoftpersonalcontent.com";
    }

    /** For a server that isn't Graph: a ready address must come without a token, and the others need one for just that server. */
    private Server.Answer door(Server.Call c, boolean temporary) {
        if (temporary) {
            if (!c.header("Authorization").isEmpty()) mistake("a token went along to a ready address: " + c);
            return null;
        }
        return in(c, "https://" + c.host) ? null : error(401, "unauthenticated", "This server wants a token of its own.");
    }

    @Override
    public synchronized Server.Answer answer(Server.Call c) throws IOException {
        if (c.host.equals("login.microsoftonline.com")) return c.path.endsWith("/authorize") ? page(c) : token(c);
        if (c.host.equals("my.microsoftpersonalcontent.com") || c.host.equals("contoso-my.sharepoint.com")) {
            Server.Answer no = door(c, c.query.contains("tempauth="));
            if (no != null) return no;
            String what = c.path.substring(c.path.lastIndexOf('/') + 1);
            if (c.path.startsWith("/upload/")) return piece(c, what, sessions.get(what));
            if (c.path.startsWith("/job/")) return job(what);
            Item i = items.get(ready.get(what));
            return i == null ? new Server.Answer(401) : Server.Answer.bytes(i.data, c);
        }
        if (!c.host.equals("graph.microsoft.com")) return null;
        if (!in(c, GRAPH)) return error(401, "InvalidAuthenticationToken", "Lifetime validation failed, the token is expired.");
        Json body = c.header("Content-Type").startsWith("application/json") ? c.json() : Json.NONE;
        check(c, Calls.names(body));
        String path = c.path.substring("/v1.0/".length());
        if (path.equals("me/drive")) {
            long used = other;
            for (Item i : items.values()) used += i.data.length;
            return json(c, select(c, Json.of("id", DRIVE + user.hashCode(), "driveType", work ? "business" : "personal", "owner", Json.of("user", Json.of("displayName", "Anna Example")),
                    "quota", Json.of("total", 5_368_709_120L, "remaining", 5_368_709_120L - used))));
        }
        if (path.equals("me/drive/root")) {
            Map<String, Object> top = show(items.get(ROOT), false);
            top.put("parentReference", Json.of("driveId", DRIVE.toUpperCase()));
            return json(c, select(c, top));
        }
        if (path.startsWith("me/drive/items/")) path = "drives/" + DRIVE.replace("!", "%21") + path.substring(8);
        String[] p = path.split("/", 5);
        String drive = Server.Call.decode(p[1]), id = Server.Call.decode(p[3].replaceAll(":$", "")), rest = p.length > 4 ? p[4] : "", name = null;
        if (p[3].endsWith(":")) {
            int i = rest.indexOf(":/");
            name = Server.Call.decode(i < 0 ? rest : rest.substring(0, i));
            rest = i < 0 ? "" : rest.substring(i + 2);
        }
        Item i = items.get(id);
        if (i == null || i.trashed && !rest.equals("restore") || !drive.equalsIgnoreCase(i.more.get("drive"))) return error(404, "itemNotFound", "Item does not exist");
        if (name != null && (name.isEmpty() || name.matches(".*[\"*:<>?/\\\\|].*") || name.endsWith(".") || name.endsWith(" "))) return error(400, "invalidRequest", "The provided name cannot be used.");
        Item child = name == null ? i : child(i.id, name, true);
        switch (rest) {
            case "": break;
            case "children": return c.method.equals("GET") ? list(c, i) : make(c, i, body);
            case "content":
                if (c.method.equals("PUT")) return put(c, name == null ? null : i, name, child);
                if (child == null || child.folder) return error(404, "itemNotFound", "Item does not exist");
                if (work) return Server.Answer.bytes(child.data, c);
                return new Server.Answer(302).header("Location", files() + "/file/" + door(child) + "?tempauth=v1.abc");
            case "createUploadSession": return start(c, name == null ? null : i, name, child, body.at("item"));
            case "copy": return copy(i, body);
            case "restore":
                if (work) return error(400, "notSupported", "Restore is only available for OneDrive Personal.");
                i.trashed = false;
                return json(c, show(i, false));
            default: throw new IOException("what is " + rest);
        }
        if (child == null) return error(404, "itemNotFound", "The resource could not be found.");
        switch (c.method) {
            case "GET": return json(c, select(c, show(child, true)));
            case "DELETE":
                child.trashed = true;
                return new Server.Answer(204);
            default: return change(c, child, body);
        }
    }

    private String door(Item i) {
        String key = random(20);
        ready.put(key, i.id);
        return key;
    }

    /** All addresses that were given out run out. */
    synchronized void closeDoors() {
        ready.clear();
    }

    // Sign-in, https://learn.microsoft.com/en-us/entra/identity-platform/v2-oauth2-auth-code-flow

    private Server.Answer page(Server.Call c) throws IOException {
        Map<String, String> q = c.fields();
        String to = q.getOrDefault("redirect_uri", "");
        if (!clients.containsKey(q.get("client_id"))) return Server.Answer.page("AADSTS700016: Application was not found in the directory.");
        // Registered is http://localhost, and the port doesn't count.
        if (!to.matches("http://localhost(:[0-9]+)?")) return Server.Answer.page("AADSTS50011: The redirect URI specified in the request does not match.");
        if (!"code".equals(q.get("response_type")) || !"S256".equals(q.get("code_challenge_method")) || !"Files.ReadWrite offline_access".equals(q.get("scope"))) {
            return new Server.Answer(400);
        }
        return allow(c, "Microsoft");
    }

    private Server.Answer token(Server.Call c) throws IOException {
        Map<String, String> f = c.form();
        check(c, f.keySet());
        if (!clients.containsKey(f.get("client_id"))) return no("unauthorized_client", "AADSTS700016: Application with identifier '…' was not found in the directory.\r\nTrace ID: 0\r\nCorrelation ID: 0");
        if (f.containsKey("client_secret")) return no("invalid_client", "AADSTS700025: Client is public so neither 'client_assertion' nor 'client_secret' should be presented.");
        String scope = f.getOrDefault("scope", ""), audience = scope.startsWith("https://") ? scope.substring(0, scope.indexOf("/.default")) : GRAPH;
        if (!scope.contains("offline_access")) mistake("without offline_access, there is no lasting token: " + scope);
        if ("refresh_token".equals(f.get("grant_type"))) {
            if (!lasting.contains(f.get("refresh_token"))) return no("invalid_grant", "AADSTS70008: The refresh token has expired due to inactivity.");
        } else {
            String wrong = wrongCode(f, true);
            if (wrong != null) return no("invalid_grant", "AADSTS70008: " + wrong);
        }
        return json(c, Json.of("token_type", "Bearer", "scope", scope, "expires_in", 3600, "access_token", newAccess(audience), "refresh_token", newLasting()));
    }

    // Files

    private Map<String, Object> show(Item i, boolean far) {
        if (i.more.containsKey("leads to")) {
            Map<String, Object> m = Json.of("id", i.id, "name", i.name, "size", 0, "lastModifiedDateTime", Instant.ofEpochMilli(i.modified).toString(),
                    "parentReference", Json.of("driveId", i.more.get("drive"), "id", i.parent));
            Map<String, Object> to = show(items.get(i.more.get("leads to")), false);
            to.keySet().retainAll(Arrays.asList("id", "fileSystemInfo", "folder", "parentReference"));
            m.put("remoteItem", to);
            return m;
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", i.id);
        m.put("name", i.name);
        m.put("size", i.data.length);
        m.put("lastModifiedDateTime", Instant.ofEpochMilli(i.modified).toString());
        m.put("fileSystemInfo", Json.of("lastModifiedDateTime", Instant.ofEpochMilli(i.modified).toString()));
        if ("locked".equals(i.more.get("vault"))) return m;
        if (i.folder) m.put("folder", Json.of("childCount", in(i.id).size()));
        else if (i.more.containsKey("notebook")) m.put("package", Json.of("type", "oneNote"));
        else m.put("file", Json.of("hashes", Json.of("quickXorHash", Base64.getEncoder().encodeToString(Sum.digest(Sum.QUICK_XOR).digest(i.data)))));
        m.put("parentReference", Json.of("driveId", i.more.get("drive"), "id", i.parent.isEmpty() ? null : i.parent));
        if (far) m.put("webUrl", "https://onedrive.live.com/?id=" + i.id);
        return m;
    }

    private static Map<String, Object> select(Server.Call c, Map<String, Object> m) {
        String s = c.fields().get("$select");
        if (s != null) m.keySet().retainAll(new TreeSet<>(Arrays.asList(s.split(","))));
        else m.remove("webUrl");
        return m;
    }

    private Server.Answer list(Server.Call c, Item folder) throws IOException {
        if (!folder.folder) return error(400, "invalidRequest", "Not a folder");
        if (folder.more.containsKey("vault")) return folder.more.get("vault").equals("empty") ? json(c, Json.of("value", Arrays.asList())) : error(400, "invalidRequest", "ObjectHandle is Invalid");
        Map<String, String> q = c.fields();
        int top = Math.min(pageSize, Integer.parseInt(q.getOrDefault("$top", "200"))), from = Integer.parseInt(q.getOrDefault("$skiptoken", "0"));
        List<Item> all = in(folder.id);
        List<Object> value = new ArrayList<>();
        if (emptyFirst && !q.containsKey("$skiptoken")) top = 0;
        int to = Math.min(all.size(), from + top);
        for (Item i : all.subList(Math.min(from, to), to)) value.add(select(c, show(i, false)));
        return json(c, Json.of("value", value, "@odata.nextLink", to == all.size() && top > 0 ? null
                : GRAPH + c.path + "?" + c.query.replaceAll("&\\$skiptoken=[0-9]+", "") + "&$skiptoken=" + to));
    }

    private static Server.Answer exists() {
        return error(409, "nameAlreadyExists", "An item with the same name already exists under the parent");
    }

    private Server.Answer make(Server.Call c, Item in, Json body) throws IOException {
        if (child(in.id, body.text("name"), true) != null) return exists();
        return Server.Answer.json(201, Json.parse(new String(json(c, show(folder(in.id, body.text("name")), false)).body, "UTF-8")));
    }

    private Server.Answer change(Server.Call c, Item i, Json to) throws IOException {
        String parent = to.at("parentReference").text("id"), name = to.has("name") ? to.text("name") : i.name;
        if (!parent.isEmpty() && !items.containsKey(parent)) return error(404, "itemNotFound", "The parent doesn't exist");
        if (parent.isEmpty()) parent = i.parent;
        if (isIn(items.get(parent), i.id)) return error(400, "invalidRequest", "A folder can't go into itself");
        Item there = child(parent, name, true);
        if (there != null && there != i) return exists();
        i.parent = parent;
        i.name = name;
        if (to.has("fileSystemInfo")) i.modified = Drive.time(to.at("fileSystemInfo").text("lastModifiedDateTime"));
        return json(c, show(i, false));
    }

    private Server.Answer copy(Item i, Json body) {
        Item in = items.get(body.at("parentReference").text("id"));
        if (in == null) return error(404, "itemNotFound", "The parent doesn't exist");
        String job = random(12);
        jobs.put(job, new String[] {i.id, in.id, body.text("name"), "2"});
        return new Server.Answer(202).header("Location", files() + "/job/" + job + (work ? "" : "?tempauth=v1.job"));
    }

    private Server.Answer job(String id) {
        String[] j = jobs.get(id);
        int left = Integer.parseInt(j[3]);
        j[3] = "" + (left - 1);
        if (left > 0) return Server.Answer.json(202, Json.of("operation", "ItemCopy", "percentageComplete", 50.5, "status", "inProgress"));
        if (child(j[1], j[2], true) != null) return Server.Answer.json(200, Json.of("status", "failed", "error", Json.of("code", "nameAlreadyExists", "message", "Name already exists")));
        // What a copy gets is its own time.
        Item made = file(j[1], j[2], items.get(j[0]).data);
        made.modified = System.currentTimeMillis();
        return Server.Answer.json(200, Json.of("percentageComplete", 100, "resourceId", made.id, "status", "completed"));
    }

    private Server.Answer put(Server.Call c, Item in, String name, Item old) throws IOException {
        if (old != null && in != null && "fail".equals(c.fields().get("@microsoft.graph.conflictBehavior"))) return exists();
        Item i = old == null ? file(in.id, name, c.body) : old;
        i.data = arrived(c.body);
        i.modified = System.currentTimeMillis();
        return json(c, show(i, false));
    }

    // https://learn.microsoft.com/en-us/graph/api/driveitem-createuploadsession

    private Server.Answer start(Server.Call c, Item in, String name, Item old, Json item) throws IOException {
        Session s = new Session();
        s.parent = in;
        s.name = name;
        s.conflict = item.text("@microsoft.graph.conflictBehavior");
        s.old = old;
        if (old != null && in != null && s.conflict.equals("fail")) return exists();
        if (item.has("fileSystemInfo")) s.modified = Drive.time(item.at("fileSystemInfo").text("lastModifiedDateTime"));
        String id = random(24);
        sessions.put(id, s);
        return json(c, Json.of("uploadUrl", files() + "/upload/" + id + (work ? "" : "?tempauth=v1.up"), "expirationDateTime", "2027-01-09T09:21:55.523Z"));
    }

    private Server.Answer piece(Server.Call c, String id, Session s) {
        if (s == null) return error(404, "itemNotFound", "The upload session was not found");
        if (c.method.equals("DELETE")) {
            sessions.remove(id);
            return new Server.Answer(204);
        }
        if (c.method.equals("PUT")) {
            String range = c.header("Content-Range");
            int from = Integer.parseInt(range.substring(6, range.indexOf('-')));
            long end = Long.parseLong(range.substring(range.indexOf('-') + 1, range.indexOf('/'))) + 1, total = Long.parseLong(range.substring(range.indexOf('/') + 1));
            if (s.total >= 0 && total != s.total) return error(400, "invalidRequest", "The total size has changed");
            s.total = total;
            if (from != s.got.length) return error(416, "invalidRange", "Optional. Range not satisfiable: expected " + s.got.length);
            if (end - from != c.body.length || end - from > 60 << 20 || end < total && (end - from) % STEP != 0) {
                mistake("a piece has to be a multiple of 320 KB: " + range);
                return error(400, "invalidRequest", "Declared size does not match");
            }
            int keep = Math.min(c.body.length, keeps);
            byte[] now = Arrays.copyOf(s.got, from + keep);
            System.arraycopy(c.body, 0, now, from, keep);
            s.got = now;
            if (from + keep == total) {
                sessions.remove(id);
                if (s.old == null && child(s.parent.id, s.name, true) != null) return exists();
                Item i = s.old == null ? file(s.parent.id, s.name, s.got) : s.old;
                i.data = arrived(s.got);
                i.modified = s.modified < 0 ? System.currentTimeMillis() : s.modified;
                return Server.Answer.json(s.old == null ? 201 : 200, show(i, false));
            }
        }
        return Server.Answer.json(c.method.equals("PUT") ? 202 : 200, Json.of("expirationDateTime", "2027-01-09T09:21:55.523Z", "nextExpectedRanges", Arrays.asList(s.got.length + "-")));
    }

    Set<String> names(String folder) {
        Set<String> all = new TreeSet<>();
        for (Item i : in(folder)) all.add(i.name);
        return all;
    }
}
