package dev.thorfiles.cloud;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/** pCloud, after the pages of https://docs.pcloud.com/methods/. All answers have the status 200, and errors are numbers. */
final class PCloudStandIn extends StandIn {
    static final String ROOT = "d0";
    private final Map<String, String> doors = new HashMap<>();
    private final Map<String, Long> numbers = new HashMap<>();
    /** Where the account is: in the United States, or in Europe. */
    String home = "api.pcloud.com";

    PCloudStandIn(Server server) throws IOException {
        super(server);
        clients.put("PcloudClient1", "pcloud-secret-1");
        item(ROOT, "", "/", true);
    }

    @Override
    Service service() {
        return PCloud.SERVICE;
    }

    @Override
    String host() {
        return home;
    }

    /** Its tokens don't run out. */
    @Override
    synchronized String newLasting() {
        String t = super.newLasting();
        access.put(t, home);
        return t;
    }

    /** Only those end that were taken back. */
    @Override
    synchronized void expire() {
        access.keySet().retainAll(lasting);
    }

    private String number() {
        long n = numbers.merge("", 1L, Long::sum);
        return "" + (1_729_212 + n);
    }

    Item file(String parent, String name, byte[] data) {
        Item i = item("f" + number(), parent, name, false);
        i.data = data;
        return i;
    }

    Item folder(String parent, String name) {
        return item("d" + number(), parent, name, true);
    }

    private static Server.Answer no(int result, String error) {
        return Server.Answer.json(200, Json.of("result", result, "error", error));
    }

    /** The folder for encrypted files. What is in it doesn't say that it is encrypted, and nothing that is deleted there comes back. */
    Item encrypted(String parent, String name) {
        Item i = folder(parent, name);
        i.more.put("encrypted", "1");
        return i;
    }

    private static Map<String, Object> show(Item i) {
        return Json.of("id", i.id, "name", i.name, "isfolder", i.folder, "modified", i.modified / 1000, "size", i.folder ? null : i.data.length,
                "encrypted", i.more.containsKey("encrypted") ? true : null);
    }

    private Map<String, Object> show(Item folder, boolean files, boolean all) {
        Map<String, Object> m = show(folder);
        List<Object> in = new ArrayList<>();
        for (Item i : in(folder.id)) if (files || i.folder) in.add(all && i.folder ? show(i, files, true) : show(i));
        m.put("contents", in);
        return m;
    }

    private boolean isEncrypted(Item i) {
        for (; i != null; i = items.get(i.parent)) if (i.more.containsKey("encrypted")) return true;
        return false;
    }

    /** Into the trash, apart from what is encrypted. */
    private void delete(Item i) {
        i.trashed = true;
        List<String> gone = new ArrayList<>();
        for (Item o : items.values()) if (isIn(o, i.id) && isEncrypted(o)) gone.add(o.id);
        items.keySet().removeAll(gone);
    }

    private Item find(Map<String, String> f, String idField) {
        String id = f.get(idField);
        if (id != null) {
            Item i = items.get((idField.equals("fileid") ? "f" : "d") + id);
            return i == null || i.trashed ? null : i;
        }
        Item i = items.get(ROOT);
        for (String name : f.getOrDefault("path", "").substring(1).split("/")) if (i != null) i = child(i.id, name, false);
        return i == null || i.folder == idField.equals("fileid") ? null : i;
    }

    @Override
    public synchronized Server.Answer answer(Server.Call c) throws IOException {
        if (c.host.equals("my.pcloud.com")) return page(c);
        if (c.host.equals("c63.pcloud.com")) {
            if (!c.header("Authorization").isEmpty()) mistake("a token went along to a server for content: " + c);
            Item i = items.get(doors.get(c.path));
            return i == null ? new Server.Answer(410) : Server.Answer.bytes(i.data, c);
        }
        if (!c.host.equals("api.pcloud.com") && !c.host.equals("eapi.pcloud.com")) return null;
        String what = c.path.substring(1);
        boolean put = c.method.equals("PUT"), multi = c.header("Content-Type").startsWith("multipart/form-data");
        byte[] data = c.body;
        Map<String, String> f = put ? c.fields() : new LinkedHashMap<>();
        if (multi) data = parts(c, f);
        else if (!put) f = c.form();
        String file = put ? f.get("filename") : f.remove("the file's name");
        check(c, put ? new TreeSet<>() : f.keySet());
        if (what.equals("oauth2_token")) return token(c, f);
        // The servers of one part of the world don't know the accounts of the other one.
        if (!c.host.equals(home) || !in(c, home)) return no(2094, "Invalid 'access_token' provided.");
        if (!"timestamp".equals(f.get("timeformat"))) mistake(c + " gets its times as text");
        return run(c, what, f, file, data);
    }

    /** A form with a file in it. Its fields have to come before the file. */
    private static byte[] parts(Server.Call c, Map<String, String> f) {
        String line = "--" + c.header("Content-Type").split("boundary=")[1], all = new String(c.body, StandardCharsets.ISO_8859_1);
        byte[] data = null;
        for (String part : all.split(line)) {
            int i = part.indexOf("\r\n\r\n");
            if (i < 0) continue;
            String head = new String(part.substring(0, i).getBytes(StandardCharsets.ISO_8859_1), StandardCharsets.UTF_8), body = part.substring(i + 4, part.length() - 2);
            String name = head.replaceAll("(?s).*; name=\"([^\"]*)\".*", "$1");
            if (head.contains("filename=\"")) {
                f.put("the file's name", head.replaceAll("(?s).*filename=\"([^\"]*)\".*", "$1"));
                data = body.getBytes(StandardCharsets.ISO_8859_1);
            } else {
                f.put(name, body);
            }
        }
        return data;
    }

    // Sign-in, https://docs.pcloud.com/methods/oauth_2.0/authorize.html

    private Server.Answer page(Server.Call c) throws IOException {
        Map<String, String> q = c.fields();
        String to = q.get("redirect_uri");
        if (!clients.containsKey(q.get("client_id"))) return Server.Answer.page("Invalid 'client_id'");
        if (to != null && !to.equals("http://localhost:28417/") || !"code".equals(q.get("response_type"))) return Server.Answer.page("Invalid 'redirect_uri'");
        return allow(c, "pCloud");
    }

    @Override
    List<Object> extra() {
        return Arrays.asList("locationid", home.startsWith("e") ? 2 : 1, "hostname", home);
    }

    private Server.Answer token(Server.Call c, Map<String, String> f) throws IOException {
        String secret = clients.get(f.get("client_id"));
        if (secret == null || !secret.equals(f.get("client_secret"))) return no(2014, "Invalid 'client_id' or 'client_secret' provided.");
        if (!c.host.equals(home)) return no(2012, "Invalid 'code' provided.");
        if (wrongCode(f, false) != null) return no(2012, "Invalid 'code' provided.");
        return json(c, Json.of("result", 0, "access_token", newLasting(), "token_type", "bearer", "uid", 1234));
    }

    // Files

    private Server.Answer run(Server.Call c, String what, Map<String, String> f, String file, byte[] data) throws IOException {
        switch (what) {
            case "userinfo": {
                long used = other;
                for (Item i : items.values()) used += i.data.length;
                return json(c, Json.of("result", 0, "email", user, "userid", user.hashCode() & 0x7fffffff, "quota", 10_737_418_240L, "usedquota", used));
            }
            case "logout": {
                String t = c.header("Authorization").substring(7);
                access.remove(t);
                return json(c, Json.of("result", 0, "auth_deleted", lasting.remove(t)));
            }
            case "listfolder": {
                Item i = find(f, "folderid");
                if (i == null) return no(2005, "Directory does not exist.");
                return json(c, Json.of("result", 0, "metadata", show(i, !f.containsKey("nofiles"), f.containsKey("recursive"))));
            }
            case "stat": {
                Item i = find(f, "fileid");
                return i == null ? no(2009, "File not found.") : done(c, i);
            }
            case "createfolder": {
                Item in = find(f, "folderid");
                if (in == null) return no(2002, "A component of parent directory does not exist.");
                if (badName(f.get("name"))) return no(2001, "Invalid file/folder name.");
                if (child(in.id, f.get("name"), false) != null) return no(2004, "File or folder alredy exists.");
                return done(c, folder(in.id, f.get("name")));
            }
            case "deletefolder": case "deletefolderrecursive": {
                Item i = find(f, "folderid");
                if (i == null) return no(2005, "Directory does not exist.");
                boolean all = what.endsWith("recursive");
                if (!all && !in(i.id).isEmpty()) return no(2006, "Folder is not empty.");
                delete(i);
                return json(c, all ? Json.of("result", 0, "deletedfiles", 1, "deletedfolders", 1) : Json.of("result", 0));
            }
            case "deletefile": {
                Item i = find(f, "fileid");
                if (i == null) return no(2009, "File not found.");
                delete(i);
                return json(c, Json.of("result", 0));
            }
            case "trash_restore": {
                Item i = items.get(f.containsKey("fileid") ? "f" + f.get("fileid") : "d" + f.get("folderid"));
                if (i == null || !i.trashed) return no(2009, "File not found.");
                i.trashed = false;
                return json(c, Json.of("result", 0));
            }
            case "getfilelink": {
                Item i = find(f, "fileid");
                if (i == null) return no(2009, "File not found.");
                String door = "/" + random(30) + "/" + random(8);
                doors.put(door, i.id);
                return json(c, Json.of("result", 0, "path", door, "expires", 1_800_000_000, "hosts", Arrays.asList("c63.pcloud.com", "c1.pcloud.com")));
            }
            case "checksumfile": {
                Item i = find(f, "fileid");
                return i == null ? no(2009, "File not found.") : json(c, Json.of("result", 0, "sha1", sum(Sum.SHA1, i.data)));
            }
            case "renamefile": case "renamefolder": case "copyfile": return relocate(c, what, f);
            case "uploadfile": {
                Item in = find(f, "folderid");
                if (in == null) return no(2005, "Directory does not exist.");
                // An empty body brings nothing.
                if (c.method.equals("PUT") && data.length == 0) return json(c, Json.of("result", 0, "metadata", Arrays.asList(), "fileids", Arrays.asList()));
                Item i = child(in.id, file, false);
                if (i == null) i = file(in.id, file, data);
                i.data = arrived(data);
                i.version++;
                i.modified = f.containsKey("mtime") ? Long.parseLong(f.get("mtime")) * 1000 : System.currentTimeMillis() / 1000 * 1000;
                return json(c, Json.of("result", 0, "fileids", Arrays.asList(Long.parseLong(i.id.substring(1))), "metadata", Arrays.asList(show(i))));
            }
            default: throw new IOException("what is " + what);
        }
    }

    private static boolean badName(String name) {
        return name.isEmpty() || name.indexOf('/') >= 0 || name.equals(".") || name.equals("..") || name.length() > 255;
    }

    private Server.Answer done(Server.Call c, Item i) throws IOException {
        return json(c, Json.of("result", 0, "metadata", show(i)));
    }

    private Server.Answer relocate(Server.Call c, String what, Map<String, String> f) throws IOException {
        Item i = find(f, what.equals("renamefolder") ? "folderid" : "fileid"), in = items.get("d" + f.get("tofolderid"));
        if (i == null) return what.equals("renamefolder") ? no(2005, "Directory does not exist.") : no(2009, "File not found.");
        if (in == null || in.trashed) return no(2005, "Directory does not exist.");
        String name = f.getOrDefault("toname", i.name);
        if (badName(name)) return no(2001, "Invalid file/folder name.");
        if (isIn(in, i.id)) return no(2043, "Cannot move a folder to a subfolder of itself.");
        Item there = child(in.id, name, false);
        if (there != null && there.folder && there != i || there != null && there != i && i.folder) return no(2004, "File or folder alredy exists.");
        if (what.equals("copyfile")) {
            if (there != null && f.containsKey("noover")) return no(2004, "File or folder alredy exists.");
            Item made = there == null ? file(in.id, name, i.data) : there;
            made.data = i.data;
            made.modified = f.containsKey("mtime") ? Long.parseLong(f.get("mtime")) * 1000 : System.currentTimeMillis() / 1000 * 1000;
            return done(c, made);
        }
        i.parent = in.id;
        i.name = name;
        Map<String, Object> m = show(i);
        // A file that is in the way is replaced without a question.
        if (there != null && there != i) {
            there.trashed = true;
            m.put("deletedfileid", Long.parseLong(there.id.substring(1)));
        }
        return json(c, Json.of("result", 0, "metadata", m));
    }
}
