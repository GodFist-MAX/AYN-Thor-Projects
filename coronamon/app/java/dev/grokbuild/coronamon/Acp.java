package dev.grokbuild.coronamon;

import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.os.SystemClock;

import org.json.JSONObject;

import java.io.BufferedOutputStream;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * The link to Grok Build for his Claude brain: ACP (JSON-RPC, one message per line) over a socket to `grok agent
 * stdio`. That runs on the Mac through relay.py while the Thor is plugged in (adb reverse brings 127.0.0.1:port to
 * the Mac, where Grok Build is signed in), or else in Termux's Debian on the Thor: Termux starts it through
 * RUN_COMMAND, and the bridge script connects back to a one-off local port and proves itself with a token it got on
 * stdin. Only the unified build of Grok Build has the Claude models, and it has no WebSocket server (`grok agent
 * serve`), hence the sockets.
 */
final class Acp implements Closeable {
    interface Handler {
        /** A notification from the agent: session/update and Grok's own _x.ai ones. On the reader thread. */
        void notice(String method, JSONObject params);

        /** A request from the agent, such as session/request_permission. On its own thread; it may block. Null: unknown method. */
        JSONObject request(String method, JSONObject params) throws Exception;

        /** The link dropped. why is null when we closed it. */
        void closed(Acp acp, String why);
    }

    /** An error reply from the agent. */
    static final class Failure extends IOException {
        final int code;

        Failure(int code, String msg) {
            super(msg);
            this.code = code;
        }
    }

    /** No reply in time; the link is still up. */
    static final class Timeout extends IOException {
        Timeout(String msg) {
            super(msg);
        }
    }

    /** Grok Build in Termux isn't signed in. */
    static final class Unsigned extends IOException {
        Unsigned(String msg) {
            super(msg);
        }
    }

    static final String TERMUX = "com.termux";
    static final String RUN_PERMISSION = "com.termux.permission.RUN_COMMAND";
    private static final String FILES = "/data/data/com.termux/files";
    private static final String BASH = FILES + "/usr/bin/bash", HOME = FILES + "/home";
    private static final String DONE = "dev.grokbuild.coronamon.TERMUX_DONE";
    /** Termux's log of each link, in its home folder. */
    static final String LOG = "~/.cache/coronamon-brain.log";
    /** His Claude sessions' folder in Termux's Debian. */
    private static final String THOR_CWD = "/root/coronamon";

    /** Exit codes of BRIDGE before it hands over to Grok Build. */
    private static final String[][] EXITS = {
            {"10", "Grok Build isn't installed in Termux's Debian on the Thor"},
            {"11", "Grok Build on the Thor isn't signed in. In Termux, run grok-signin"},
            {"12", "Termux couldn't connect back to me"},
    };

    /** Runs in Termux. Reads the port and token from stdin, then becomes Grok Build with the socket as its stdin and stdout. */
    private static final String BRIDGE = String.join("\n",
            "read -r port token || exit 3",
            "rootfs=$PREFIX/var/lib/proot-distro/containers/debian/rootfs",
            "[ -x \"$rootfs/root/.grok/bin/grok\" ] || exit 10",
            "[ -s \"$rootfs/root/.grok/auth.json\" ] || exit 11",
            "mkdir -p \"$rootfs/root/coronamon\" \"$HOME/.cache\"",
            "exec 3<>\"/dev/tcp/127.0.0.1/$port\" || exit 12",
            "printf '%s\\n' \"$token\" >&3",
            "log=$HOME/.cache/coronamon-brain.log",
            "[ \"$(stat -c %s \"$log\" 2>/dev/null || echo 0)\" -gt 2000000 ] && mv -f \"$log\" \"$log.1\"",
            "echo \"--- $(date '+%F %T') Coronamon connected\" >>\"$log\"",
            "exec proot-distro login debian --shared-tmp -- /usr/bin/env GROK_MEMORY=0 GROK_DISABLE_AUTOUPDATER=1 \\",
            "  /root/.grok/bin/grok agent stdio <&3 >&3 2>>\"$log\" 3>&-");

    private static final AtomicInteger LAUNCHES = new AtomicInteger();
    /** How each launch ended, from Termux's result, by launch number. */
    private static final Map<Integer, String> ENDED = new ConcurrentHashMap<>();
    private static final SecureRandom RND = new SecureRandom();

    /** Where Grok Build runs: "mac" or "thor". */
    final String where;
    /** His MCP server's port as Grok Build sees it, and the folder its sessions run in. */
    final int mcpPort;
    final String cwd;
    private final Socket sock;
    private final BufferedReader in;
    private final OutputStream out;
    private final Handler handler;
    private final int launch;
    private final Map<Long, CompletableFuture<JSONObject>> waiting = new ConcurrentHashMap<>();
    private final AtomicLong ids = new AtomicLong();
    private final ExecutorService requests = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "acp-request");
        t.setDaemon(true);
        return t;
    });
    private volatile boolean closed;

    private Acp(Socket sock, int launch, Handler handler, String where, int mcpPort, String cwd) throws IOException {
        this.sock = sock;
        this.launch = launch;
        this.handler = handler;
        this.where = where;
        this.mcpPort = mcpPort;
        this.cwd = cwd;
        in = new BufferedReader(new InputStreamReader(sock.getInputStream(), StandardCharsets.UTF_8), 65536);
        out = new BufferedOutputStream(sock.getOutputStream(), 65536);
        Thread t = new Thread(this::readLoop, "acp-read");
        t.setDaemon(true);
        t.start();
    }

    static boolean termuxInstalled(Context ctx) {
        try {
            ctx.getPackageManager().getPackageInfo(TERMUX, 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    static boolean allowed(Context ctx) {
        return ctx.checkSelfPermission(RUN_PERMISSION) == PackageManager.PERMISSION_GRANTED;
    }

    /** What stops the link from starting at all, or null. */
    static String blocker(Context ctx) {
        if (!termuxInstalled(ctx)) return "Termux isn't installed, and Grok Build runs in it";
        if (!allowed(ctx)) return "I'm not allowed to run commands in Termux yet. On the Mac, run coro setup";
        return null;
    }

    static String randomHex(int bytes) {
        byte[] b = new byte[bytes];
        RND.nextBytes(b);
        return Util.hex(b);
    }

    /** Remembers the relay the Mac set up (coro's watcher sends it each time the Thor is plugged in). */
    static JSONObject setRelay(Context ctx, String port, String token) {
        int p;
        try {
            p = Integer.parseInt(String.valueOf(port).trim());
        } catch (NumberFormatException e) {
            p = 0;
        }
        if (p <= 0 || token == null || token.trim().length() < 32) return Util.obj("ok", false, "error", "need a port and a token");
        ctx.getSharedPreferences("relay", Context.MODE_PRIVATE).edit().putInt("port", p).putString("token", token.trim()).apply();
        return Util.obj("ok", true, "port", p);
    }

    static boolean hasRelay(Context ctx) {
        return ctx.getSharedPreferences("relay", Context.MODE_PRIVATE).getInt("port", 0) > 0;
    }

    /** The Mac's Grok Build through relay.py; fails at once unless the Thor is plugged into the Mac. */
    static Acp openMac(Context ctx, int localMcpPort, Handler h) throws IOException {
        android.content.SharedPreferences p = ctx.getSharedPreferences("relay", Context.MODE_PRIVATE);
        int port = p.getInt("port", 0);
        String token = p.getString("token", null);
        if (port <= 0 || token == null) throw new IOException("the Mac hasn't set up its relay yet");
        Socket s = new Socket();
        try {
            s.connect(new java.net.InetSocketAddress(InetAddress.getLoopbackAddress(), port), 2000);
            s.setSoTimeout(30_000);
            OutputStream o = s.getOutputStream();
            o.write((token + " acp " + localMcpPort + "\n").getBytes(StandardCharsets.US_ASCII));
            o.flush();
            String[] first = firstLine(s.getInputStream()).split(" ", 3);
            if ("NO".equals(first[0])) throw new IOException(first.length > 1 ? first[1] + (first.length > 2 ? " " + first[2] : "") : "the Mac said no");
            if (!"OK".equals(first[0]) || first.length < 3) throw new IOException("the Mac isn't answering");
            int mac = Integer.parseInt(first[1]);
            s.setSoTimeout(0);
            s.setTcpNoDelay(true);
            Log.i("claude: connected to Grok Build on the Mac");
            return new Acp(s, 0, h, "mac", mac, first[2].trim());
        } catch (IOException e) {
            closeQuietly(s);
            throw e;
        } catch (RuntimeException e) {
            closeQuietly(s);
            throw new IOException("the Mac answered strangely");
        }
    }

    /** Has Termux start Grok Build and waits up to timeoutMs for it to connect. */
    static Acp open(Context ctx, long timeoutMs, Handler h, int mcpPort) throws IOException {
        String no = blocker(ctx);
        if (no != null) throw new IOException(no);
        ServerSocket server = new ServerSocket(0, 4, InetAddress.getLoopbackAddress());
        try {
            server.setSoTimeout(500);
            String token = randomHex(16);
            int launch = LAUNCHES.incrementAndGet();
            ENDED.keySet().removeIf(k -> k < launch - 8);
            Intent i = command(BRIDGE, true, "Coronamon's Claude brain")
                    .putExtra("com.termux.RUN_COMMAND_STDIN", server.getLocalPort() + " " + token + "\n");
            Intent done = new Intent(ctx, Done.class).setAction(DONE).putExtra("launch", launch);
            i.putExtra("com.termux.RUN_COMMAND_PENDING_INTENT",
                    PendingIntent.getBroadcast(ctx, launch, done, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_MUTABLE));
            try {
                ctx.startForegroundService(i);
            } catch (RuntimeException e) {
                throw new IOException("Termux wouldn't start Grok Build: " + e.getMessage());
            }
            long end = SystemClock.uptimeMillis() + timeoutMs;
            while (SystemClock.uptimeMillis() < end) {
                String gone = ENDED.remove(launch);
                if (gone != null) throw EXITS[1][1].equals(gone) ? new Unsigned(gone) : new IOException(gone);
                Socket s;
                try {
                    s = server.accept();
                } catch (SocketTimeoutException e) {
                    continue;
                }
                try {
                    s.setSoTimeout(5000);
                    String first = firstLine(s.getInputStream());
                    if (MessageDigest.isEqual(first.getBytes(StandardCharsets.US_ASCII), token.getBytes(StandardCharsets.US_ASCII))) {
                        s.setSoTimeout(0);
                        s.setTcpNoDelay(true);
                        Log.i("claude: Grok Build connected from Termux (launch " + launch + ")");
                        return new Acp(s, launch, h, "thor", mcpPort, THOR_CWD);
                    }
                } catch (IOException ignored) {
                }
                closeQuietly(s);
            }
            throw new IOException("Grok Build didn't start in Termux within " + timeoutMs / 1000 + " seconds");
        } finally {
            server.close();
        }
    }

    /** A RUN_COMMAND intent that runs script with Termux's bash. */
    private static Intent command(String script, boolean background, String label) {
        return new Intent("com.termux.RUN_COMMAND")
                .setClassName(TERMUX, "com.termux.app.RunCommandService")
                .putExtra("com.termux.RUN_COMMAND_PATH", BASH)
                .putExtra("com.termux.RUN_COMMAND_ARGUMENTS", new String[]{"-c", script})
                .putExtra("com.termux.RUN_COMMAND_WORKDIR", HOME)
                .putExtra("com.termux.RUN_COMMAND_BACKGROUND", background)
                .putExtra("com.termux.RUN_COMMAND_COMMAND_LABEL", label);
    }

    /**
     * Opens Termux on the top screen with Grok Build running in a new session: the Thor's own once it's signed in,
     * else the Mac's over the cable (grok-mac).
     */
    static void openTerminal(Context ctx) throws IOException {
        String no = blocker(ctx);
        if (no != null) throw new IOException(no);
        Intent i = command("if [ -s \"$PREFIX/var/lib/proot-distro/containers/debian/rootfs/root/.grok/auth.json\" ]; then "
                + "\"$PREFIX/bin/grok\"; else \"$HOME/.local/bin/grok-mac\"; fi; exec \"$PREFIX/bin/bash\" -l", false, "Grok Build")
                .putExtra("com.termux.RUN_COMMAND_SESSION_ACTION", "0");
        try {
            ctx.startForegroundService(i);
        } catch (RuntimeException e) {
            throw new IOException("Termux wouldn't open: " + e.getMessage());
        }
    }

    /** The token line, read a byte at a time so nothing after it is taken from the stream. */
    private static String firstLine(InputStream in) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        int c;
        while ((c = in.read()) >= 0 && c != '\n') {
            if (b.size() >= 256) throw new IOException("not the bridge");
            b.write(c);
        }
        return b.toString("US-ASCII").trim();
    }

    boolean isClosed() {
        return closed;
    }

    /** Sends a request and waits for its result. A JSON-RPC error throws Failure. */
    JSONObject call(String method, JSONObject params, long timeoutMs) throws IOException, InterruptedException {
        if (closed) throw new IOException("the link to Grok Build is closed");
        long id = ids.incrementAndGet();
        CompletableFuture<JSONObject> f = new CompletableFuture<>();
        waiting.put(id, f);
        JSONObject reply;
        try {
            send(Util.obj("jsonrpc", "2.0", "id", id, "method", method, "params", params));
            reply = f.get(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            throw new Timeout("Grok Build didn't answer " + method + " in time");
        } catch (java.util.concurrent.ExecutionException e) {
            throw new IOException(String.valueOf(e.getCause() != null ? e.getCause().getMessage() : e.getMessage()));
        } finally {
            waiting.remove(id);
        }
        JSONObject err = reply.optJSONObject("error");
        if (err != null) throw new Failure(err.optInt("code"), err.optString("message", "Grok Build said no"));
        JSONObject r = reply.optJSONObject("result");
        return r != null ? r : new JSONObject();
    }

    void notify(String method, JSONObject params) throws IOException {
        send(Util.obj("jsonrpc", "2.0", "method", method, "params", params));
    }

    private synchronized void send(JSONObject m) throws IOException {
        if (closed) throw new IOException("the link to Grok Build is closed");
        out.write(m.toString().getBytes(StandardCharsets.UTF_8));
        out.write('\n');
        out.flush();
    }

    private void readLoop() {
        String why = "Grok Build stopped";
        try {
            String line;
            while ((line = in.readLine()) != null) {
                if (line.isEmpty() || line.charAt(0) != '{') continue;
                JSONObject m = Util.parse(line);
                String method = m.optString("method", null);
                if (method != null && m.has("id")) {
                    requests.execute(() -> answer(m));
                } else if (method != null) {
                    try {
                        handler.notice(method, m.optJSONObject("params") != null ? m.optJSONObject("params") : new JSONObject());
                    } catch (RuntimeException e) {
                        Log.w("claude notice " + method + ": " + e);
                    }
                } else if (m.has("id")) {
                    CompletableFuture<JSONObject> f = waiting.get(m.optLong("id", -1));
                    if (f != null) f.complete(m);
                }
            }
        } catch (IOException e) {
            why = closed ? null : "the link to Grok Build dropped (" + e.getMessage() + ")";
        }
        boolean asked = closed;
        shut();
        String ended = ENDED.remove(launch);
        if (!asked && ended != null) why = ended;
        handler.closed(this, asked ? null : why);
    }

    private void answer(JSONObject m) {
        String method = m.optString("method");
        Object id = m.opt("id");
        JSONObject reply;
        try {
            JSONObject r = handler.request(method, m.optJSONObject("params") != null ? m.optJSONObject("params") : new JSONObject());
            reply = r == null ? Util.obj("jsonrpc", "2.0", "id", id, "error", Util.obj("code", -32601, "message", "Coronamon doesn't do " + method))
                    : Util.obj("jsonrpc", "2.0", "id", id, "result", r);
        } catch (Exception e) {
            reply = Util.obj("jsonrpc", "2.0", "id", id, "error", Util.obj("code", -32603, "message", String.valueOf(e.getMessage())));
        }
        try {
            send(reply);
        } catch (IOException ignored) {
        }
    }

    private void shut() {
        closed = true;
        closeQuietly(sock);
        requests.shutdownNow();
        IOException gone = new IOException("the link to Grok Build closed");
        for (CompletableFuture<JSONObject> f : waiting.values()) f.completeExceptionally(gone);
    }

    /** Hangs up. Grok Build sees its stdin end and exits, and Termux's background task with it. */
    @Override
    public void close() {
        if (closed) return;
        shut();
    }

    private static void closeQuietly(Socket s) {
        try {
            if (s != null) s.close();
        } catch (IOException ignored) {
        }
    }

    /** Termux's result for a launch: how the bridge script ended. */
    public static final class Done extends BroadcastReceiver {
        @Override
        public void onReceive(Context ctx, Intent i) {
            int launch = i.getIntExtra("launch", 0);
            Bundle r = i.getBundleExtra("result");
            if (launch == 0 || r == null) return;
            int code = r.getInt("exitCode", -1);
            String err = r.getString("stderr", "").trim(), msg = r.getString("errmsg", "");
            String why = null;
            for (String[] e : EXITS) if (e[0].equals(String.valueOf(code))) why = e[1];
            if (why == null) {
                why = "Grok Build in Termux ended (exit " + code + ")";
                String detail = !err.isEmpty() ? err : msg == null ? "" : msg.trim();
                if (!detail.isEmpty()) why += ": " + Bugs.clip(detail.replaceAll("\\s+", " "), 200);
            }
            Log.i("claude: launch " + launch + " ended, exit " + code + (err.isEmpty() ? "" : ", " + Bugs.clip(err, 200)));
            ENDED.put(launch, why);
        }
    }
}
