package dev.thorfiles.share;

import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Space;
import dev.thorfiles.fs.StoppedException;
import dev.thorfiles.net.Names;
import dev.thorfiles.net.Wire;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;
import java.util.regex.Pattern;

/** One FTP program, from its sign-in to its goodbye. Any name will do, and the code is the password. */
final class FtpLine implements Runnable {
    private static final int BLOCK = 256 * 1024, IDLE = 300, STEP = 90, WAIT = 30_000, LONGEST = 8192;
    private static final Charset OLD = Charset.forName("windows-1252");

    /** The program's wish can't be met. */
    private static final class No extends IOException {
        No(String answer) {
            super(answer);
        }
    }

    private interface Work {
        void run(Socket data) throws IOException;
    }

    private final Sharing sharing;
    private final SharedFolder folder;
    private final Line line;
    private final SimpleDateFormat exact = new SimpleDateFormat("yyyyMMddHHmmss", Locale.ROOT);
    private Guest guest;
    private String at = "/", from;
    private long skip;
    private boolean safe, safeData, over;
    /** A command that came while a file was on its way. */
    private String next;
    private ServerSocket door;
    private InetSocketAddress target;

    FtpLine(Sharing sharing, Line line) {
        this.sharing = sharing;
        this.folder = sharing.folder;
        this.line = line;
        exact.setTimeZone(TimeZone.getTimeZone("UTC"));
        exact.setLenient(false);
    }

    @Override
    public void run() {
        try {
            say("220 " + sharing.plan.app + ". Any name will do. The password is the code on the device's screen.");
            while (!over) {
                line.allow(guest == null ? 60 : IDLE);
                String command = next == null ? read() : next;
                next = null;
                if (command == null) return;
                answer(command);
            }
        } catch (IOException | RuntimeException e) {
            // The program is gone, or the sharing has ended.
        } finally {
            Wire.quiet(door);
        }
    }

    // --- Talking

    private void say(String s) throws IOException {
        line.out.write(Names.encode(s.replace('\r', ' ').replace('\n', ' ') + "\r\n"));
        line.out.flush();
    }

    /** Null at the end of the connection. */
    private String read() throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream(80);
        for (int c; (c = line.in.read()) != '\n';) {
            if (c < 0) return null;
            if (b.size() >= LONGEST) throw new IOException("The command is too long.");
            b.write(c);
        }
        byte[] all = b.toByteArray();
        int n = all.length, i = 0;
        if (n > 0 && all[n - 1] == '\r') n--;
        // Programs announce ABOR with signs from Telnet.
        while (i < n && (all[i] & 0xff) >= 0xf0) i++;
        String s = Names.decode(all, i, n);
        // Old programs don't write names as UTF-8.
        for (int k = 0; k < s.length(); k++) {
            if (s.charAt(k) >= 0xdc80 && s.charAt(k) <= 0xdcff && (k == 0 || !Character.isHighSurrogate(s.charAt(k - 1)))) return new String(all, i, n - i, OLD);
        }
        return s;
    }

    private void answer(String command) throws IOException {
        int i = command.indexOf(' ');
        String what = (i < 0 ? command : command.substring(0, i)).toUpperCase(Locale.ROOT), rest = i < 0 ? "" : command.substring(i + 1);
        long start = skip;
        String renamed = from;
        // These only count for the very next command.
        skip = 0;
        from = null;
        try {
            if (guest == null ? before(what, rest) : before(what, rest) || after(what, rest, start, renamed)) return;
            say(guest == null ? "530 This needs the code as the password first." : "502 This isn't possible here.");
        } catch (StoppedException e) {
            throw e;
        } catch (No e) {
            say(e.getMessage());
        } catch (SourceException e) {
            say((e.kind == SourceException.Kind.NO_SPACE || e.kind == SourceException.Kind.TOO_BIG ? "552 "
                : e.kind == SourceException.Kind.BAD_NAME || e.kind == SourceException.Kind.EXISTS ? "553 " : "550 ") + e.getMessage());
        } catch (RuntimeException e) {
            say("550 The device couldn't do this.");
        }
    }

    /** What works before the sign-in. False if it isn't one of these. */
    private boolean before(String what, String rest) throws IOException {
        switch (what) {
            case "USER":
                if (sharing.plan.certificate != null && !safe) throw new No("530 The sharing is encrypted. Choose FTP with TLS in this program.");
                say("331 The password is the code on the device's screen.");
                return true;
            case "PASS":
                signIn(rest);
                return true;
            case "AUTH":
                if (sharing.plan.certificate == null) throw new No("534 The sharing isn't encrypted.");
                if (safe || !rest.toUpperCase(Locale.ROOT).startsWith("TLS") && !rest.equalsIgnoreCase("SSL")) throw new No("504 This isn't possible here.");
                // What came before the answer wasn't protected and may not count as if it were.
                if (line.in.available() > 0) throw new IOException("Somebody has put something in between.");
                say("234 TLS, please.");
                line.secure(sharing.plan.certificate);
                safe = true;
                return true;
            case "PBSZ":
                say("200 PBSZ=0");
                return true;
            case "PROT":
                if (!safe || !rest.equalsIgnoreCase("P") && !rest.equalsIgnoreCase("C")) throw new No("536 This isn't possible here.");
                safeData = rest.equalsIgnoreCase("P");
                say("200 OK");
                return true;
            case "FEAT":
                line.out.write(("211-What this can do:\r\n EPSV\r\n EPRT\r\n PASV\r\n REST STREAM\r\n SIZE\r\n MDTM\r\n MFMT\r\n"
                    + " MLST type*;size*;modify*;perm*;\r\n TVFS\r\n UTF8\r\n AVBL\r\n" + (sharing.plan.certificate == null ? "" : " AUTH TLS\r\n PBSZ\r\n PROT\r\n"))
                    .getBytes(StandardCharsets.US_ASCII));
                say("211 End");
                return true;
            case "OPTS":
                say(rest.toUpperCase(Locale.ROOT).startsWith("UTF8") || rest.toUpperCase(Locale.ROOT).startsWith("MLST") ? "200 OK" : "501 This isn't possible here.");
                return true;
            case "SYST":
                say("215 UNIX Type: L8");
                return true;
            case "NOOP":
                say("200 OK");
                return true;
            case "QUIT":
                say("221 Goodbye.");
                over = true;
                return true;
            default:
                return false;
        }
    }

    private void signIn(String given) throws IOException {
        if (sharing.plan.certificate != null && !safe) throw new No("530 The sharing is encrypted. Choose FTP with TLS in this program.");
        int wait = sharing.codes.wait(line.from);
        if (wait == 0 && sharing.codes.right(line.from, given)) {
            guest = sharing.welcome(line.from, "FTP");
            line.guest = guest;
            say("230 Welcome.");
            return;
        }
        over = true;
        say(wait > 0 ? "530 Too many wrong codes. Wait " + wait + " seconds." : "530 That isn't the code on the device's screen.");
    }

    private boolean after(String what, String rest, long start, String renamed) throws IOException {
        // Programs send these by themselves, without anybody in front of them.
        if (!what.equals("PWD") && !what.equals("TYPE")) sharing.used(guest);
        switch (what) {
            case "PWD":
            case "XPWD":
                say("257 \"" + at.replace("\"", "\"\"") + "\"");
                return true;
            case "CWD":
            case "XCWD":
                at = to(path(rest));
                say("250 OK");
                return true;
            case "CDUP":
            case "XCUP":
                at = to(path(".."));
                say("250 OK");
                return true;
            case "TYPE":
                // Text goes out as it is, too. A changed file would be a damaged file.
                say(rest.matches("(?i)[AI]( N)?|L 8") ? "200 OK" : "504 This isn't possible here.");
                return true;
            case "MODE":
                say(rest.equalsIgnoreCase("S") ? "200 OK" : "504 This isn't possible here.");
                return true;
            case "STRU":
                say(rest.equalsIgnoreCase("F") ? "200 OK" : "504 This isn't possible here.");
                return true;
            case "ALLO":
                say("202 Not needed.");
                return true;
            case "ABOR":
                say("226 Nothing is on its way.");
                return true;
            case "STAT":
                say("211 " + sharing.plan.app + ", folder " + at);
                return true;
            case "PASV":
            case "EPSV":
                passive(what, rest);
                return true;
            case "PORT":
            case "EPRT":
                active(what, rest);
                return true;
            case "REST":
                if (!rest.matches("\\d{1,18}")) throw new No("501 This isn't a number.");
                skip = Long.parseLong(rest);
                say("350 It goes on from there.");
                return true;
            case "LIST":
            case "NLST":
            case "MLSD":
                list(what, rest);
                return true;
            case "MLST": {
                FileItem i = folder.find(path(rest), line.from, line.stop);
                line.out.write(Names.encode("250-Here it is\r\n " + facts(i) + " " + folder.outside(i) + "\r\n"));
                say("250 End");
                return true;
            }
            case "SIZE": {
                FileItem i = folder.find(path(rest), line.from, line.stop);
                if (i.folder) throw new No("550 This is a folder.");
                say("213 " + i.size);
                return true;
            }
            case "MDTM":
                time(rest);
                return true;
            case "MFMT":
                setTime(rest);
                return true;
            case "AVBL": {
                Space s = folder.space(line.stop);
                if (s == null) throw new No("550 Nobody knows.");
                say("213 " + s.free);
                return true;
            }
            case "RETR":
                send(path(rest), start);
                return true;
            case "STOR":
                receive(path(rest), start, false);
                return true;
            case "STOU":
                receive(path(rest.isEmpty() ? "file" : rest), start, true);
                return true;
            case "MKD":
            case "XMKD": {
                String p = path(rest);
                folder.makeFolder(p, line.from, line.stop);
                say("257 \"" + p.replace("\"", "\"\"") + "\"");
                return true;
            }
            case "RMD":
            case "XRMD":
                folder.deleteEmpty(path(rest), line.from, line.stop);
                say("250 OK");
                return true;
            case "DELE": {
                String p = path(rest);
                if (folder.find(p, line.from, line.stop).folder) throw new No("550 This is a folder.");
                folder.delete(p, line.from, line.stop);
                say("250 OK");
                return true;
            }
            case "RNFR": {
                String p = path(rest);
                folder.find(p, line.from, line.stop);
                from = p;
                say("350 And the new name?");
                return true;
            }
            case "RNTO":
                if (renamed == null) throw new No("503 RNFR comes first.");
                folder.move(renamed, path(rest), line.from, line.stop);
                say("250 OK");
                return true;
            default:
                return false;
        }
    }

    // --- Paths, lists and times

    /** The path that a program means, from where it is. ".." stops at the shared folder. */
    private String path(String given) throws IOException {
        StringBuilder p = new StringBuilder(given.startsWith("/") || at.equals("/") ? "" : at);
        for (String n : given.split("/")) {
            if (n.isEmpty() || n.equals(".")) continue;
            if (n.equals("..")) p.setLength(Math.max(0, p.lastIndexOf("/")));
            else if (FilePath.isName(n)) p.append('/').append(n);
            else throw new No("553 This can't be a name.");
        }
        return p.length() == 0 ? "/" : p.toString();
    }

    private String to(String path) throws IOException {
        folder.folder(path, line.from, line.stop);
        return path;
    }

    private void list(String what, String rest) throws IOException {
        // Many programs add options for "ls".
        String name = rest.replaceAll("^(?:-[A-Za-z]+ ?)++", "").trim();
        if (what.equals("MLSD")) name = rest;
        FileItem i = folder.find(path(name), line.from, line.stop);
        if (!i.folder && what.equals("MLSD")) throw new No("501 This isn't a folder.");
        List<FileItem> all = i.folder ? folder.list(i, line.from, line.stop) : List.of(i);
        SimpleDateFormat near = new SimpleDateFormat("MMM dd HH:mm", Locale.US), far = new SimpleDateFormat("MMM dd  yyyy", Locale.US);
        data(socket -> {
            OutputStream out = new BufferedOutputStream(socket.getOutputStream(), 64 * 1024);
            int n = 0;
            if (what.equals("MLSD")) out.write(Names.encode(facts(i).replaceFirst("type=dir", "type=cdir") + " " + folder.outside(i) + "\r\n"));
            for (FileItem f : all) {
                String s = what.equals("MLSD") ? facts(f) + " " + f.name : what.equals("NLST") ? f.name : listed(f, near, far) + " " + f.name;
                out.write(Names.encode(s.replace('\r', '?').replace('\n', '?') + "\r\n"));
                if (++n % 500 == 0) line.allow(STEP);
            }
            out.flush();
        });
    }

    /** As "ls -l" writes it. Programs without MLSD read nothing else. */
    private static String listed(FileItem f, SimpleDateFormat near, SimpleDateFormat far) {
        long age = System.currentTimeMillis() - f.modified;
        boolean old = age < -86_400_000L || age > 180 * 86_400_000L;
        return (f.folder ? "drwxr-xr-x" : "-rw-r--r--") + " 1 share share " + String.format(Locale.ROOT, "%12d ", Math.max(0, f.size))
            + (old ? far : near).format(new Date(Math.max(0, f.modified)));
    }

    private String facts(FileItem f) {
        Rights r = folder.rights;
        String may = f.folder ? "el" + (r.add() ? "cm" : "") + (r.change() ? "dfp" : "") : "r" + (r.change() ? "adfw" : "");
        return "type=" + (f.folder ? "dir" : "file") + ";" + (f.folder || f.size < 0 ? "" : "size=" + f.size + ";")
            + (f.modified < 0 ? "" : "modify=" + exact.format(new Date(f.modified)) + ";") + "perm=" + may + ";";
    }

    private void time(String rest) throws IOException {
        // Some programs set a time with this command.
        if (rest.matches("\\d{14} .+")) {
            setTime(rest);
            return;
        }
        FileItem i = folder.find(path(rest), line.from, line.stop);
        if (i.modified < 0) throw new No("550 Nobody knows.");
        say("213 " + exact.format(new Date(i.modified)));
    }

    private void setTime(String rest) throws IOException {
        if (!rest.matches("\\d{14}(\\.\\d+)? .+")) throw new No("501 This isn't a time.");
        String p = path(rest.substring(rest.indexOf(' ') + 1));
        long t;
        try {
            t = exact.parse(rest.substring(0, 14)).getTime();
        } catch (ParseException e) {
            throw new No("501 This isn't a time.");
        }
        folder.setTime(p, t, line.from, line.stop);
        say("213 Modify=" + rest.substring(0, 14) + "; " + folder.outside(folder.find(p, line.from, line.stop)));
    }

    // --- The second connection

    private void passive(String what, String rest) throws IOException {
        if (what.equals("EPSV") && rest.equalsIgnoreCase("ALL")) {
            say("200 OK");
            return;
        }
        InetAddress own = line.at.address;
        boolean four = own.getAddress().length == 4;
        if (what.equals("PASV") && !four) throw new No("425 This needs EPSV.");
        Wire.quiet(door);
        target = null;
        door = new ServerSocket();
        door.setSoTimeout(WAIT);
        door.bind(new InetSocketAddress(own, 0), 5);
        ServerSocket d = door;
        line.stop.onStop(() -> Wire.quiet(d));
        int port = door.getLocalPort();
        say(what.equals("EPSV") ? "229 Extended passive mode (|||" + port + "|)"
            : "227 Passive mode (" + own.getHostAddress().replace('.', ',') + "," + (port >> 8) + "," + (port & 255) + ")");
    }

    /** Only to the program's own device. Otherwise, somebody could make this one knock on other devices' doors. */
    private void active(String what, String rest) throws IOException {
        int port;
        if (what.equals("PORT")) {
            if (!rest.matches("\\d{1,3}(,\\d{1,3}){5}")) throw new No("501 This isn't an address.");
            String[] n = rest.split(",");
            port = (Integer.parseInt(n[4]) & 255) << 8 | Integer.parseInt(n[5]) & 255;
            if (!line.from.getHostAddress().equals(n[0] + "." + n[1] + "." + n[2] + "." + n[3])) throw new No("500 Only to the device that asks.");
        } else {
            if (rest.isEmpty()) throw new No("501 This isn't an address.");
            String[] n = rest.split(Pattern.quote(rest.substring(0, 1)));
            if (n.length != 4 || !n[3].matches("\\d{1,5}") || !n[2].matches("[0-9a-fA-F:.]{2,45}")) throw new No("501 This isn't an address.");
            port = Integer.parseInt(n[3]);
            if (!InetAddress.getByName(n[2]).equals(line.from)) throw new No("500 Only to the device that asks.");
        }
        if (port < 1024 || port > 65_535) throw new No("500 This port isn't for files.");
        Wire.quiet(door);
        door = null;
        target = new InetSocketAddress(line.from, port);
        say("200 OK");
    }

    private Socket connect() throws IOException {
        ServerSocket d = door;
        InetSocketAddress t = target;
        door = null;
        target = null;
        try {
            if (d != null) {
                for (;;) {
                    Socket s = d.accept();
                    if (s.getInetAddress().equals(line.from)) return s;
                    Wire.quiet(s); // Somebody else was faster.
                }
            }
            Socket s = new Socket();
            s.bind(new InetSocketAddress(line.at.address, 0));
            s.connect(t, WAIT);
            return s;
        } catch (IOException e) {
            line.stop.check();
            throw new No("425 The second connection didn't come about.");
        } finally {
            Wire.quiet(d);
        }
    }

    private void data(Work work) throws IOException {
        if (door == null && target == null) throw new No("425 PASV or PORT comes first.");
        if (sharing.plan.certificate != null && !safeData) throw new No("522 The sharing is encrypted. This needs PROT P.");
        say("150 Here it comes.");
        line.allow(STEP);
        Socket raw = connect();
        Runnable cut = () -> Wire.quiet(raw);
        line.stop.onStop(cut);
        boolean done = false;
        try (Socket s = safeData ? sharing.plan.certificate.wrap(raw) : raw) {
            s.setSoTimeout(60_000);
            work.run(s);
            done = true;
        } catch (SourceException | StoppedException | No e) {
            throw e;
        } catch (IOException e) {
            line.stop.check();
            throw new No("426 The second connection broke.");
        } finally {
            line.stop.forget(cut);
            if (!done) Wire.quiet(raw);
        }
        say("226 Done.");
    }

    private void send(String path, long start) throws IOException {
        FileItem f = folder.find(path, line.from, line.stop);
        if (f.folder) throw new No("550 This is a folder.");
        if (start > f.size) throw new No("554 The file isn't that long.");
        try (SeekableByteChannel in = folder.open(f, line.stop)) {
            if (start > 0) in.position(start);
            data(s -> {
                Transfer t = sharing.begin(guest, f.path, f.name, false, f.size);
                boolean done = false;
                try {
                    t.done = start;
                    OutputStream out = s.getOutputStream();
                    ByteBuffer b = ByteBuffer.allocate(BLOCK);
                    for (int n; (n = in.read(b)) >= 0; b.clear()) {
                        moved();
                        out.write(b.array(), 0, n);
                        t.done += n;
                    }
                    out.flush();
                    done = true;
                } finally {
                    sharing.end(t, done);
                }
            });
        }
    }

    private void receive(String path, long start, boolean any) throws IOException {
        if (start > 0) throw new No("554 An upload can't go on in the middle. Start it again.");
        if (FilePath.parent(path) == null) throw new No("553 This can't be a name.");
        SharedFolder.Upload u = any ? folder.add(folder.folder(FilePath.parent(path), line.from, line.stop), FilePath.name(path), -1, -1, line.from, line.stop)
            : folder.put(path, line.from, line.stop);
        Transfer t = null;
        boolean[] done = {false};
        try {
            Transfer now = t = sharing.begin(guest, u.full, FilePath.name(u.full), true, -1);
            data(s -> {
                InputStream in = s.getInputStream();
                byte[] b = new byte[BLOCK];
                for (int n; (n = in.read(b, 0, b.length)) >= 0;) {
                    moved();
                    u.write(b, 0, n);
                    now.done += n;
                }
                // The end of a file and a program that gives up look the same on the second connection.
                if (line.in.available() > 0) {
                    next = read();
                    if (next != null && next.toUpperCase(Locale.ROOT).startsWith("ABOR")) throw new No("426 The upload was called off.");
                }
                u.commit();
                done[0] = true;
            });
        } finally {
            if (t != null) sharing.end(t, done[0]);
            Wire.quiet(u);
        }
    }

    private void moved() {
        line.allow(STEP);
        sharing.used(guest);
    }
}
