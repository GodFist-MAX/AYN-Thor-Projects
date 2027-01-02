package dev.thorfiles.share;

import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.SourceException.Kind;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.fs.StopSwitch;
import dev.thorfiles.net.Wire;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

/**
 * One folder on offer in the local network, as a web page, over FTP, or both, from the start until it ends. The user can
 * end it at any time. By itself it ends after a while without use, after too many wrong codes, and when the device
 * leaves the network or the folder is gone. Nothing of it listens before the start or after the end.
 */
public final class Sharing {
    /** What the user has chosen. */
    public static final class Plan {
        public FileSource source;
        public String folder = "/";
        public Rights rights = Rights.READ;
        /** Whether guests see files whose names start with a dot. */
        public boolean hidden;
        public boolean web = true, ftp;
        /** It ends after so many minutes without use. */
        public int minutes = 15;
        /** If another app has one of these, the next one that is free is taken. */
        public int webPort = 8080, ftpPort = 2121;
        /** Six digits, or null for new ones. */
        public String code;
        /** Null: everything travels unencrypted. */
        public OwnCertificate certificate;
        /** The app's name. */
        public String app = "";
        public Assets assets;
        /** The device's addresses at the moment. Asked again and again while the sharing runs. */
        public Callable<List<Local>> network;
    }

    private static final int MOST = 96, MOST_FOR_ONE = 32, KEPT = 50;
    private static final long SECOND = 1_000_000_000L;

    final Plan plan;
    final SharedFolder folder;
    final CodeCheck codes;
    private final Consumer<Sharing> whenOver;
    private final String code;
    private final ExecutorService threads;
    private final ScheduledExecutorService clock;
    private final StopSwitch stop = new StopSwitch();
    private final List<ServerSocket> doors = Collections.synchronizedList(new ArrayList<>());
    private final Set<Line> lines = ConcurrentHashMap.newKeySet();
    private final List<Guest> guests = new ArrayList<>();
    private final Set<InetAddress> banned = ConcurrentHashMap.newKeySet();
    private final List<Transfer> transfers = new ArrayList<>();
    private volatile List<Local> homes = Collections.emptyList();
    private volatile int web, ftp;
    private volatile long used = System.nanoTime(), home = System.nanoTime();
    private volatile boolean over;
    private volatile String why;
    /** After how many seconds without use, and without the network, it ends. A Wi-Fi that comes back soon ends nothing. */
    volatile long idle, gone = 30;
    private int ticks;

    private Sharing(Plan plan, Consumer<Sharing> whenOver) {
        this.plan = plan;
        this.whenOver = whenOver;
        folder = new SharedFolder(plan.source, plan.folder, plan.rights, plan.hidden);
        code = CodeCheck.isCode(plan.code) ? plan.code : CodeCheck.random();
        codes = new CodeCheck(code, System::nanoTime);
        idle = plan.minutes * 60L;
        AtomicInteger n = new AtomicInteger();
        threads = Executors.newCachedThreadPool(r -> thread(r, "share-" + n.incrementAndGet()));
        clock = Executors.newSingleThreadScheduledExecutor(r -> thread(r, "share-clock"));
    }

    private static Thread thread(Runnable r, String name) {
        Thread t = new Thread(r, name);
        t.setDaemon(true);
        return t;
    }

    /**
     * Opens the folder to the network. Fails if the device is in none.
     *
     * @param whenOver called once, on any thread, when it has ended for whatever reason
     */
    public static Sharing start(Plan plan, Consumer<Sharing> whenOver) throws IOException {
        Sharing s = new Sharing(plan, whenOver);
        boolean done = false;
        try {
            s.open();
            done = true;
            return s;
        } finally {
            if (!done) s.close();
        }
    }

    private void open() throws IOException {
        folder.top(Stop.NEVER);
        homes = network();
        if (homes.isEmpty()) {
            throw new SourceException(Kind.OFFLINE, "The device is in no local network. Connect it to a Wi-Fi, or turn on its hotspot.");
        }
        if (plan.web) web = listen(plan.webPort, 0, l -> new WebLine(this, l).run());
        if (plan.ftp) ftp = listen(plan.ftpPort, web, l -> new FtpLine(this, l).run());
        clock.scheduleWithFixedDelay(this::tick, 1, 1, TimeUnit.SECONDS);
    }

    private List<Local> network() throws IOException {
        try {
            return plan.network.call();
        } catch (IOException | RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new IOException(e);
        }
    }

    // --- Connections

    /** Opens the same port on each of the device's addresses. */
    private int listen(int wanted, int taken, Consumer<Line> work) throws IOException {
        for (int port = wanted;; port++) {
            if (port == taken) continue;
            List<ServerSocket> all = new ArrayList<>();
            try {
                for (Local l : homes) {
                    ServerSocket s = new ServerSocket();
                    all.add(s);
                    s.setReuseAddress(true);
                    s.bind(new InetSocketAddress(l.address, port), 50);
                }
            } catch (IOException e) {
                for (ServerSocket s : all) Wire.quiet(s);
                if (port < wanted + 20 && port < 65_535) continue;
                throw new SourceException(Kind.OFFLINE, "The device gives no port for the sharing.", e);
            }
            for (int i = 0; i < all.size(); i++) {
                ServerSocket s = all.get(i);
                Local l = homes.get(i);
                doors.add(s);
                threads.execute(() -> accept(s, l, work));
            }
            return port;
        }
    }

    private void accept(ServerSocket door, Local at, Consumer<Line> work) {
        while (!over) {
            Socket s;
            try {
                s = door.accept();
            } catch (IOException e) {
                if (over || door.isClosed()) return;
                pause(); // Too many open files, for example.
                continue;
            }
            Line line = null;
            try {
                if (allowed(s.getInetAddress(), at)) line = new Line(s, at, 20);
            } catch (IOException e) {
                // It is gone again.
            }
            if (line == null) {
                Wire.quiet(s);
                continue;
            }
            Line l = line;
            lines.add(l);
            try {
                threads.execute(() -> {
                    try {
                        work.accept(l);
                    } catch (StackOverflowError | OutOfMemoryError e) {
                        // Only this guest loses the connection. The app goes on.
                    } finally {
                        l.finish();
                        lines.remove(l);
                    }
                });
            } catch (RejectedExecutionException e) {
                l.close(); // It has just ended.
            }
            if (over) l.close();
        }
    }

    /** Only devices of the same network get an answer, and none of them gets all the connections. */
    private boolean allowed(InetAddress from, Local at) {
        if (!at.near(from) || banned.contains(from) || lines.size() >= MOST) return false;
        int own = 0;
        for (Line l : lines) if (l.from.equals(from)) own++;
        return own < MOST_FOR_ONE;
    }

    private static void pause() {
        try {
            Thread.sleep(200);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    // --- The end

    private void tick() {
        try {
            for (Line l : lines) if (l.late()) l.close();
            long now = System.nanoTime();
            if (now - used > idle * SECOND) {
                end("Nobody used it for " + (plan.minutes == 1 ? "a minute." : plan.minutes + " minutes."));
                return;
            }
            if (codes.over()) {
                end("Somebody entered " + CodeCheck.MOST + " wrong codes.");
                return;
            }
            look(now);
        } catch (IOException | RuntimeException e) {
            // The next second brings the next look.
        }
    }

    private void look(long now) throws IOException {
        if (++ticks % 5 != 0) return;
        boolean some = false;
        List<Local> here = network();
        for (Local l : homes) some |= here.contains(l);
        if (some) home = now;
        else if (now - home > gone * SECOND) end("The device left the network.");
        if (ticks % 15 != 0) return;
        try {
            folder.top(stop);
        } catch (SourceException e) {
            if (e.kind == Kind.NOT_FOUND || e.kind == Kind.OFFLINE || e.kind == Kind.LOCKED) end("The shared folder isn't there any more.");
        }
    }

    /** The user ends it. */
    public void stop() {
        end(null);
    }

    void end(String reason) {
        synchronized (this) {
            if (over) return;
            why = reason;
            over = true;
        }
        close();
        whenOver.accept(this);
    }

    private void close() {
        over = true;
        stop.stop();
        for (ServerSocket s : new ArrayList<>(doors)) Wire.quiet(s);
        for (Line l : lines) l.close();
        clock.shutdownNow();
        threads.execute(() -> {
            // Uploads that are just ending don't come back after this.
            while (!lines.isEmpty()) pause();
            folder.sweep();
        });
        threads.shutdown();
    }

    // --- Guests

    /** A guest with the right code. */
    Guest welcome(InetAddress from, String program) {
        Guest g = new Guest(from, program);
        synchronized (guests) {
            guests.add(g);
            if (guests.size() > KEPT) guests.remove(0);
        }
        used(g);
        return g;
    }

    /** Who sent this token. It only counts on the address that it was given to. */
    Guest guest(String token, InetAddress from) {
        synchronized (guests) {
            for (Guest g : guests) if (g.token.equals(token) && g.address.equals(from)) return g;
        }
        return null;
    }

    void forget(Guest g) {
        synchronized (guests) {
            guests.remove(g);
        }
    }

    void used(Guest g) {
        used = System.nanoTime();
        g.seen = System.currentTimeMillis();
    }

    // --- Transfers

    Transfer begin(Guest g, String path, String name, boolean in, long size) {
        synchronized (transfers) {
            for (Transfer t : transfers) {
                // The next piece of the same file, such as after a jump in a video.
                if (t.in || in || t.guest != g || !t.path.equals(path) || t.size != size) continue;
                if (t.state != Transfer.State.RUNNING) t.runs = 0;
                t.runs++;
                t.state = Transfer.State.RUNNING;
                return t;
            }
            Transfer t = new Transfer(g, path, name, in, size);
            transfers.add(t);
            for (int i = 0; transfers.size() > KEPT && i < transfers.size(); i++) {
                if (transfers.get(i).state != Transfer.State.RUNNING) transfers.remove(i--);
            }
            return t;
        }
    }

    void end(Transfer t, boolean whole) {
        synchronized (transfers) {
            if (--t.runs > 0) return;
            t.state = whole ? Transfer.State.DONE : Transfer.State.BROKEN;
            t.when = System.currentTimeMillis();
        }
    }

    // --- For the screens

    public String code() {
        return code;
    }

    /** What has to be entered in a browser, such as "http://192.168.1.20:8080". Empty without the web page. */
    public List<String> webAddresses() {
        return addresses(plan.certificate == null ? "http" : "https", web);
    }

    /** What has to be entered in an FTP program. Empty without FTP. */
    public List<String> ftpAddresses() {
        return addresses("ftp", ftp);
    }

    private List<String> addresses(String kind, int port) {
        List<String> all = new ArrayList<>();
        if (port != 0) for (Local l : homes) all.add(kind + "://" + l.host() + ":" + port);
        return all;
    }

    /** What the QR code says: the page's address with the code in it. The browser never sends this part anywhere by itself. */
    public String link(String webAddress) {
        return webAddress + "/#" + code;
    }

    public boolean running() {
        return !over;
    }

    /** Why it ended by itself, in one sentence. Null if it runs or the user ended it. */
    public String why() {
        return why;
    }

    /** How many milliseconds are left if nobody uses it from now on. */
    public long left() {
        return over ? 0 : Math.max(0, idle * 1000 - (System.nanoTime() - used) / 1_000_000);
    }

    public List<Guest> guests() {
        synchronized (guests) {
            return new ArrayList<>(guests);
        }
    }

    /** What runs and what was last. What began or ended last comes first. */
    public List<Transfer> transfers() {
        synchronized (transfers) {
            List<Transfer> all = new ArrayList<>(transfers);
            Collections.reverse(all);
            all.sort((a, b) -> Long.compare(b.when, a.when));
            return all;
        }
    }

    /** Sends a guest away. Its device gets no answer any more until the sharing ends. */
    public void ban(Guest g) {
        banned.add(g.address);
        synchronized (guests) {
            guests.removeIf(o -> o.address.equals(g.address));
        }
        for (Line l : lines) if (l.from.equals(g.address)) l.close();
    }
}
