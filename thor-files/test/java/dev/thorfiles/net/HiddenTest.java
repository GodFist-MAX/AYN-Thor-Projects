package dev.thorfiles.net;

import static dev.thorfiles.Check.fails;
import static dev.thorfiles.Check.same;
import static dev.thorfiles.Check.that;

import dev.thorfiles.Test;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FileSink;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.SourceContract;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.SourceException.Kind;
import dev.thorfiles.fs.Stop;
import java.io.BufferedReader;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.NavigableSet;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentSkipListSet;

/**
 * Nobody loses a file because a folder on a server looks empty. nginx leaves out every name with a dot at its start and
 * deletes a folder with everything in it. Some FTP servers delete full folders as well.
 */
public final class HiddenTest {
    /** The files of a made-up server by their paths. A folder's path ends with a slash. */
    private static final class Tree {
        final NavigableSet<String> all = new ConcurrentSkipListSet<>(Arrays.asList("/", "/game/", "/game/rom.bin"));
        /** What it was asked for. */
        final List<String> orders = new ArrayList<>();
        /** Names with a dot at their start are missing in its lists. */
        boolean hides;
        /** It deletes a folder only when nothing is in it. */
        boolean careful;
        boolean noNewFolders;
        /** At which order the line breaks, counted from 1. */
        int breaksAt;

        Tree(String... more) {
            all.addAll(Arrays.asList(more));
        }

        /** Null if the line is gone. */
        synchronized Boolean order(String verb, String path) {
            orders.add(verb + " " + path);
            if (orders.size() == breaksAt) return null;
            if (verb.equals("make")) return !noNewFolders && all.add(path);
            if (!all.contains(path) || careful && path.endsWith("/") && all.subSet(path, false, path + "\uFFFF", true).size() > 0) return false;
            all.removeIf(p -> p.equals(path) || path.endsWith("/") && p.startsWith(path));
            return true;
        }

        /** The paths right below a folder, as the server lists them. */
        List<String> in(String folder) {
            List<String> in = new ArrayList<>();
            for (String p : all) {
                String rest = p.startsWith(folder) ? p.substring(folder.length()) : "";
                int slash = rest.indexOf('/');
                if (rest.isEmpty() || slash >= 0 && slash < rest.length() - 1 || hides && rest.startsWith(".")) continue;
                in.add(p);
            }
            return in;
        }

        void has(String... paths) {
            same(new TreeSet<>(Arrays.asList(paths)), new TreeSet<>(all));
        }

        /** What the app leaves behind when a line breaks goes in the background. */
        void hasSoon(String... paths) throws InterruptedException {
            for (int i = 0; i < 100 && !all.equals(new TreeSet<>(Arrays.asList(paths))); i++) Thread.sleep(50);
            has(paths);
        }
    }

    private static String entry(String path) {
        boolean folder = path.endsWith("/");
        return "<d:response><d:href>" + path + "</d:href><d:propstat><d:prop><d:resourcetype>" + (folder ? "<d:collection/>" : "") + "</d:resourcetype>"
            + (folder ? "" : "<d:getcontentlength>6</d:getcontentlength>") + "</d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response>";
    }

    private static Script web(Tree t) throws IOException {
        return new Script((head, body) -> {
            String[] line = head.split(" ", 3);
            String path = t.all.contains(line[1] + "/") ? line[1] + "/" : line[1];
            if (line[0].equals("PROPFIND")) {
                if (!t.all.contains(path)) return Script.status("404 Not Found", "");
                StringBuilder all = new StringBuilder("<d:multistatus xmlns:d=\"DAV:\">").append(entry(path));
                if (head.contains("Depth: 1")) for (String p : t.in(path)) all.append(entry(p));
                return Script.list(all.append("</d:multistatus>").toString());
            }
            boolean make = line[0].equals("MKCOL");
            if (!make && !line[0].equals("DELETE")) return Script.status("405 Method Not Allowed", "");
            Boolean done = t.order(make ? "make" : "delete", path);
            return done == null ? "" : Script.status(done ? "204 No Content" : "403 Forbidden", "");
        });
    }

    /** An FTP server of the old kind, without MLSD. */
    private static final class Ftp implements Closeable {
        private final ServerSocket door = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"));
        private final Tree tree;
        /** Lines that come along in each list. */
        private final String[] more;

        Ftp(Tree tree, String... more) throws IOException {
            this.tree = tree;
            this.more = more;
            start(() -> {
                while (true) {
                    Socket s = door.accept();
                    start(() -> talk(s));
                }
            });
        }

        private interface Talk {
            void run() throws IOException;
        }

        private static void start(Talk talk) {
            Thread t = new Thread(() -> {
                try {
                    talk.run();
                } catch (IOException e) {
                    // One side has hung up.
                }
            });
            t.setDaemon(true);
            t.start();
        }

        Server server() {
            Server s = Server.create(Server.Kind.FTP);
            s.name = "Old one";
            s.host = "127.0.0.1";
            s.port = door.getLocalPort();
            s.safety = Server.Safety.NONE;
            return s;
        }

        private void talk(Socket socket) throws IOException {
            try (Socket s = socket; ServerSocket data = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
                BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8));
                say(s, "220 Hello");
                String at = "/";
                for (String line; (line = in.readLine()) != null;) {
                    String[] order = line.split(" ", 2);
                    String path = order.length < 2 ? at : order[1].startsWith("/") ? order[1] : at + order[1];
                    String folder = path.endsWith("/") ? path : path + "/";
                    switch (order[0]) {
                        case "USER":
                        case "TYPE":
                        case "NOOP":
                            say(s, "200 Fine");
                            break;
                        case "PWD":
                            say(s, "257 \"" + at + "\"");
                            break;
                        case "CWD":
                            if (tree.all.contains(folder)) at = folder;
                            say(s, tree.all.contains(folder) ? "250 Fine" : "550 No such folder");
                            break;
                        case "EPSV":
                            say(s, "229 Here (|||" + data.getLocalPort() + "|)");
                            break;
                        case "LIST":
                            say(s, "150 Here it comes");
                            try (Socket d = data.accept()) {
                                StringBuilder all = new StringBuilder("total 12\r\n").append(unix(".", true)).append(unix("..", true));
                                for (String p : tree.in(at)) all.append(unix(p.substring(at.length()).replace("/", ""), p.endsWith("/")));
                                for (String l : more) all.append(l).append("\r\n");
                                d.getOutputStream().write(all.toString().getBytes(StandardCharsets.UTF_8));
                            }
                            say(s, "226 That was all");
                            break;
                        case "MKD":
                        case "RMD":
                        case "DELE":
                            Boolean done = tree.order(order[0].equals("MKD") ? "make" : "delete", order[0].equals("DELE") ? path : folder);
                            if (done == null) return;
                            say(s, done ? "250 Fine" : "550 Refused");
                            break;
                        default:
                            say(s, "502 What is that?");
                    }
                }
            }
        }

        private static String unix(String name, boolean folder) {
            return (folder ? "drwxr-xr-x" : "-rw-r--r--") + "   1 user group        6 Jan  2 04:12 " + name + "\r\n";
        }

        private static void say(Socket s, String line) throws IOException {
            OutputStream out = s.getOutputStream();
            out.write((line + "\r\n").getBytes(StandardCharsets.UTF_8));
            out.flush();
        }

        @Override
        public void close() throws IOException {
            door.close();
        }
    }

    private interface Try {
        void with(FileSource source, Tree tree) throws Exception;
    }

    /** The same over WebDAV and over FTP. */
    private static void both(Tree web, Tree ftp, Try body) throws Exception {
        try (Script script = web(web); DavSource s = new DavSource(script.server("/"), Servers.LOGINS)) {
            body.with(s, web);
        }
        try (Ftp server = new Ftp(ftp); FtpSource s = new FtpSource(server.server(), Servers.LOGINS)) {
            body.with(s, ftp);
        }
    }

    private static void stays(FileSource s, String folder, Kind kind, String why) throws Exception {
        String message = fails(kind, () -> s.delete(folder, Stop.NEVER)).getMessage();
        that(message.contains(why), message);
    }

    /** What a job does that moves a folder away: each file that the list has, and then the folder. */
    private static void empty(FileSource s, String folder) throws IOException {
        for (FileItem i : SourceContract.list(s, folder).values()) s.delete(i.path, Stop.NEVER);
    }

    @Test
    public void whatTheListLeavesOutStays() throws Exception {
        Tree[] trees = {new Tree("/game/.save", "/game/.cloud/"), new Tree("/game/.save", "/game/.cloud/")};
        for (Tree t : trees) t.hides = true;
        both(trees[0], trees[1], (s, t) -> {
            stays(s, "/game", Kind.EXISTS, "isn't empty");
            empty(s, "/game");
            stays(s, "/game", Kind.UNSUPPORTED, "doesn't show hidden files");
            t.has("/", "/game/", "/game/.save", "/game/.cloud/");
            stays(s, "/game", Kind.UNSUPPORTED, "doesn't show hidden files");
            same(2L, t.orders.stream().filter(o -> o.startsWith("make")).count(), "It tries that only once");
        });
    }

    /** Then the server itself takes care, and the app doesn't have to. */
    @Test
    public void aServerThatHidesAndKeepsFullFolders() throws Exception {
        Tree[] trees = {new Tree("/game/.save", "/empty/"), new Tree("/game/.save", "/empty/")};
        for (Tree t : trees) t.hides = t.careful = true;
        both(trees[0], trees[1], (s, t) -> {
            s.delete("/empty", Stop.NEVER);
            t.has("/", "/game/", "/game/rom.bin", "/game/.save");
            empty(s, "/game");
            fails(Kind.DENIED, () -> s.delete("/game", Stop.NEVER));
            t.has("/", "/game/", "/game/.save");
        });
    }

    @Test
    public void aServerThatShowsEverything() throws Exception {
        both(new Tree("/game/.save", "/empty/", "/second/"), new Tree("/game/.save", "/empty/", "/second/"), (s, t) -> {
            s.delete("/empty", Stop.NEVER);
            s.delete("/second", Stop.NEVER);
            List<String> deleted = new ArrayList<>(t.orders);
            deleted.removeIf(o -> !o.equals("delete /empty/") && !o.equals("delete /second/"));
            same(List.of("delete /empty/", "delete /second/"), deleted);
            same(4, t.orders.size() - (s instanceof FtpSource ? 2 : 0), "It tries that only once: " + t.orders);
            s.delete("/game/rom.bin", Stop.NEVER);
            stays(s, "/game", Kind.EXISTS, "isn't empty");
            t.has("/", "/game/", "/game/.save");
        });
    }

    /** What has no name for the app is there all the same. */
    @Test
    public void namesThatCantBeShown() throws Exception {
        for (String name : new String[] {"AC%2FDC.sav", "%2e%2e", "a%00b", "deep/er.sav", "?x"}) {
            Tree t = new Tree();
            try (Script script = new Script((head, body) -> head.startsWith("DELETE") ? Script.status(t.order("delete", "/game/") ? "204 No Content" : "403 No", "")
                    : Script.list("<d:multistatus xmlns:d=\"DAV:\">" + entry("/game/") + (head.contains("Depth: 1") ? entry("/game/" + name) : "") + "</d:multistatus>"));
                    DavSource s = new DavSource(script.server("/"), Servers.LOGINS)) {
                that(fails(SourceException.class, () -> s.delete("/game", Stop.NEVER)).getMessage().contains("“game”"), name);
                same(0, t.orders.size(), name);
            }
        }
        for (String line : new String[] {"-rw-r--r--   1 user group        6 Jan  2 04:12 AC/DC.sav", "srwxr-xr-x   1 user group        0 Jan  2 04:12 socket",
                "a line of another kind of server", "-rw-r--r--   1 user group        6 Foo  2 04:12 x"}) {
            Tree t = new Tree();
            t.all.remove("/game/rom.bin");
            try (Ftp server = new Ftp(t, line); FtpSource s = new FtpSource(server.server(), Servers.LOGINS)) {
                fails(Kind.EXISTS, () -> s.delete("/game", Stop.NEVER));
                t.has("/", "/game/");
            }
        }
    }

    /** An answer in which not even the folder itself is, doesn't say that nothing is in there. */
    @Test
    public void anAnswerThatSaysNothing() throws Exception {
        Tree t = new Tree();
        try (Script script = new Script((head, body) -> head.startsWith("DELETE") ? Script.status(t.order("delete", "/game/") ? "204 No Content" : "403 No", "")
                : Script.list("<d:multistatus xmlns:d=\"DAV:\">" + (head.contains("Depth: 1") ? "" : entry("/game/")) + "</d:multistatus>"));
                DavSource s = new DavSource(script.server("/"), Servers.LOGINS)) {
            stays(s, "/game", Kind.UNSUPPORTED, "isn't complete");
            same(0, t.orders.size());
        }
    }

    @Test
    public void whereTheAppCantFindOut() throws Exception {
        Tree[] trees = {new Tree("/empty/"), new Tree("/empty/")};
        for (Tree t : trees) t.noNewFolders = true;
        both(trees[0], trees[1], (s, t) -> {
            stays(s, "/empty", Kind.UNSUPPORTED, "couldn't find out");
            t.has("/", "/game/", "/game/rom.bin", "/empty/");
        });
    }

    /** Wherever the line breaks, the app's own folders go, and nothing else does. */
    @Test(seconds = 60)
    public void aBreakInTheMiddle() throws Exception {
        for (int at = 1; at <= 8; at++) {
            for (boolean careful : new boolean[] {false, true}) {
                Tree[] trees = {new Tree("/save/.save", "/empty/"), new Tree("/save/.save", "/empty/")};
                for (Tree t : trees) {
                    t.hides = true;
                    t.careful = careful;
                    t.breaksAt = at;
                }
                both(trees[0], trees[1], (s, t) -> {
                    boolean gone = true;
                    try {
                        s.delete("/empty", Stop.NEVER);
                    } catch (SourceException e) {
                        gone = false;
                        that(e.kind == Kind.OFFLINE || !t.careful && e.kind == Kind.UNSUPPORTED, e.toString());
                    }
                    String[] rest = {"/", "/game/", "/game/rom.bin", "/save/.save", "/empty/"};
                    t.hasSoon(gone ? Arrays.copyOf(rest, 4) : rest);
                    t.breaksAt = 0;
                    if (!t.careful) stays(s, "/empty", Kind.UNSUPPORTED, "doesn't show hidden files");
                    else if (!gone) s.delete("/empty", Stop.NEVER);
                });
            }
        }
    }

    @Test
    public void theAppsOwnFoldersAreHidden() {
        that(FileSink.partName().startsWith("."), "Otherwise the trial says nothing");
    }
}
