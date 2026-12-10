"""Lets the Thor use the Mac's Grok Build (signed in here, with Claude Opus) over the USB cable. The watcher runs it.

While the Thor is plugged in, `adb reverse` brings its 127.0.0.1:PORT here. A client's first line is "TOKEN MODE ARGS":
  acp MCPPORT          Grok Build's agent (ACP over the socket) for Coronamon's Claude brain. It runs in brain/, whose
                       config denies files and shell, so a chat on the Thor can't reach the Mac's files. His MCP server
                       (MCPPORT on the Thor) gets an adb forward; the reply "OK MACPORT FOLDER" names the Mac's end of
                       it and the folder his sessions must use.
  tui ROWS COLS TERM   The Grok Build screen in a pseudo-terminal, for Termux's grok-mac. Client frames are a type byte,
                       a 2-byte length and the payload: 0 = keys, 1 = "ROWS COLS" after a resize. The reply is "OK", then
                       the screen as raw bytes.
A refusal is "NO reason". The token is in state/relay.token; each time the Thor is plugged in it goes to Coronamon
(bridge method relay) and to Termux (~/.config/coronamon-relay/token), over adb's stdin so no process list shows it.
The same plug-in brings the Thor's FILES_PORT to macfiles.py, which shares the Mac's folders with the same token.
"""
import base64
import fcntl
import os
import pty
import secrets
import signal
import socket
import struct
import subprocess
import termios
import threading
import time

PORT = 24250
FILES_PORT = 24251
HOME = os.path.expanduser("~")
ROOT = os.path.dirname(os.path.abspath(__file__))
TOKEN_FILE = os.path.join(ROOT, "state", "relay.token")
BRAIN = os.path.join(ROOT, "brain")
GROK = os.path.join(HOME, ".grok", "bin", "grok")
TERMUX_DIR = "/data/data/com.termux/files/home/.config/coronamon-relay"
URI = "content://dev.grokbuild.coronamon.bridge"
STRIP = ("GROK_", "CURSOR_", "__CURSOR", "CLAUDE_")


def token():
    try:
        with open(TOKEN_FILE) as f:
            t = f.read().strip()
        if len(t) >= 32:
            return t
    except OSError:
        pass
    os.makedirs(os.path.dirname(TOKEN_FILE), exist_ok=True)
    t = secrets.token_hex(24)
    fd = os.open(TOKEN_FILE, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600)
    with os.fdopen(fd, "w") as f:
        f.write(t + "\n")
    return t


def clean_env(**extra):
    """The Mac's environment without a parent Grok Build session's variables, which would confuse the new one."""
    env = {k: v for k, v in os.environ.items()
           if k == "GROK_HOME" or not (k.startswith(STRIP) or k == "AGENT_TRANSCRIPTS")}
    env["HOME"] = HOME
    env.setdefault("LANG", "en_US.UTF-8")
    path = env.get("PATH", "")
    for d in ("/usr/local/bin", "/usr/bin", "/bin", "/usr/sbin", "/sbin", os.path.join(HOME, ".grok", "bin")):
        if d not in path.split(":"):
            path = path + ":" + d if path else d
    env["PATH"] = path
    env.update(extra)
    return env


class Relay:
    def __init__(self, adb, serial, log):
        self.adb, self.serial, self.log = adb, serial, log
        self.live = 0

    # ---- the link to the Thor ----

    def adb_run(self, *args, data=None, timeout=30):
        return subprocess.run([self.adb, "-s", self.serial] + list(args), input=data, capture_output=True,
                              text=True, timeout=timeout)

    def plugged(self):
        """While the Thor is plugged in: the reverse ports exist, and Coronamon and Termux know the token.
        Returns True when it had to set things up (a fresh plug-in)."""
        have = self.adb_run("reverse", "--list", timeout=15).stdout or ""
        missing = [p for p in (PORT, FILES_PORT) if "tcp:%d tcp:%d" % (p, p) not in have]
        if not missing:
            return False
        for p in missing:
            r = self.adb_run("reverse", "tcp:%d" % p, "tcp:%d" % p, timeout=15)
            if r.returncode != 0:
                self.log("relay: adb reverse failed: %s" % (r.stderr or r.stdout).strip()[:200])
                return False
        self.push()
        self.log("relay: the Thor can reach Grok Build and the Mac's files (ports %d and %d)" % (PORT, FILES_PORT))
        return True

    def push(self):
        t = token()
        enc = lambda s: base64.b64encode(str(s).encode()).decode()
        call = ("content call --uri %s --method relay --extra enc:s:b64 --extra port:s:%s --extra files:s:%s "
                "--extra token:s:%s\n" % (URI, enc(PORT), enc(FILES_PORT), enc(t)))
        r = self.adb_run("shell", data=call, timeout=30)
        if '"ok":true' not in (r.stdout or "").replace(" ", ""):
            self.log("relay: Coronamon didn't take the token: %s" % ((r.stdout or "") + (r.stderr or "")).strip()[-200:])
        termux = ("run-as com.termux sh -c 'umask 077; mkdir -p %s && cat > %s/token && echo %d > %s/port' <<'EOF'\n%s\nEOF\n"
                  % (TERMUX_DIR, TERMUX_DIR, PORT, TERMUX_DIR, t))
        r = self.adb_run("shell", data=termux, timeout=30)
        if r.returncode != 0:
            self.log("relay: Termux didn't take the token: %s" % (r.stderr or r.stdout).strip()[-200:])

    # ---- the server ----

    def serve(self):
        s = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
        s.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        s.bind(("127.0.0.1", PORT))
        s.listen(8)
        while True:
            conn, _ = s.accept()
            threading.Thread(target=self.client, args=(conn,), name="relay-client", daemon=True).start()

    def client(self, conn):
        try:
            conn.settimeout(10)
            parts = readline(conn).split()
            if len(parts) < 2 or not secrets.compare_digest(parts[0], token()):
                conn.sendall(b"NO the Mac didn't recognize this Thor; plug it in again\n")
                return
            conn.settimeout(None)
            self.live += 1
            if parts[1] == "acp":
                self.acp(conn, parts[2:])
            elif parts[1] == "tui":
                self.tui(conn, parts[2:])
            else:
                conn.sendall(b"NO unknown mode\n")
        except Exception as e:
            self.log("relay: client failed: %s" % e)
        finally:
            self.live = max(0, self.live - 1)
            try:
                conn.close()
            except OSError:
                pass

    def acp(self, conn, args):
        mcp = int(args[0]) if args and args[0].isdigit() else 0
        mac = 0
        if mcp:
            r = self.adb_run("forward", "tcp:0", "tcp:%d" % mcp, timeout=15)
            mac = int((r.stdout or "0").strip() or 0)
            if not mac:
                conn.sendall(b"NO couldn't forward Coronamon's tools to the Mac\n")
                return
        os.makedirs(BRAIN, exist_ok=True)
        p = subprocess.Popen([GROK, "agent", "stdio"], stdin=subprocess.PIPE, stdout=subprocess.PIPE,
                             stderr=subprocess.DEVNULL, cwd=BRAIN, start_new_session=True,
                             env=clean_env(GROK_MEMORY="0", GROK_DISABLE_AUTOUPDATER="1"))
        self.log("relay: Coronamon's Claude brain connected (grok pid %d)" % p.pid)
        t0 = time.time()
        try:
            conn.sendall(("OK %d %s\n" % (mac, BRAIN)).encode())
            up = threading.Thread(target=pump_in, args=(conn, p.stdin), daemon=True)
            up.start()
            while True:
                b = os.read(p.stdout.fileno(), 65536)
                if not b:
                    break
                conn.sendall(b)
        except OSError:
            pass
        finally:
            stop(p)
            if mac:
                self.adb_run("forward", "--remove", "tcp:%d" % mac, timeout=15)
            self.log("relay: Coronamon's Claude brain hung up after %d s" % (time.time() - t0))

    def tui(self, conn, args):
        rows = int(args[0]) if len(args) > 0 and args[0].isdigit() and int(args[0]) > 0 else 24
        cols = int(args[1]) if len(args) > 1 and args[1].isdigit() and int(args[1]) > 0 else 80
        term = args[2] if len(args) > 2 else "xterm-256color"
        env = clean_env(TERM=term, COLORTERM="truecolor")
        pid, fd = pty.fork()
        if pid == 0:
            try:
                os.chdir(HOME)
                os.execve(GROK, [GROK], env)
            finally:
                os._exit(127)
        winsize(fd, rows, cols)
        self.log("relay: Grok Build opened on the Thor's screen (pid %d, %dx%d)" % (pid, cols, rows))
        t0 = time.time()
        try:
            conn.sendall(b"OK\n")
            threading.Thread(target=self.keys, args=(conn, fd, pid), daemon=True).start()
            while True:
                try:
                    b = os.read(fd, 65536)
                except OSError:
                    break
                if not b:
                    break
                conn.sendall(b)
        except OSError:
            pass
        finally:
            for sig in (signal.SIGHUP, signal.SIGTERM, signal.SIGKILL):
                try:
                    os.kill(pid, sig)
                except ProcessLookupError:
                    break
                for _ in range(20):
                    if os.waitpid(pid, os.WNOHANG)[0]:
                        break
                    time.sleep(0.1)
                else:
                    continue
                break
            try:
                os.close(fd)
            except OSError:
                pass
            self.log("relay: Grok Build on the Thor's screen closed after %d s" % (time.time() - t0))

    def keys(self, conn, fd, pid):
        buf = b""
        try:
            while True:
                b = conn.recv(65536)
                if not b:
                    break
                buf += b
                while len(buf) >= 3:
                    kind, n = buf[0], struct.unpack(">H", buf[1:3])[0]
                    if len(buf) < 3 + n:
                        break
                    body, buf = buf[3:3 + n], buf[3 + n:]
                    if kind == 0:
                        os.write(fd, body)
                    elif kind == 1:
                        r, c = (int(x) for x in body.split()[:2])
                        winsize(fd, r, c)
                        os.kill(pid, signal.SIGWINCH)
        except (OSError, ValueError):
            pass
        try:
            os.kill(pid, signal.SIGHUP)
        except OSError:
            pass


def readline(conn, limit=512):
    b = b""
    while not b.endswith(b"\n"):
        c = conn.recv(1)
        if not c:
            break
        b += c
        if len(b) > limit:
            break
    return b.decode("ascii", "replace").strip()


def pump_in(conn, pipe):
    try:
        while True:
            b = conn.recv(65536)
            if not b:
                break
            pipe.write(b)
            pipe.flush()
    except (OSError, ValueError):
        pass
    try:
        pipe.close()
    except OSError:
        pass


def stop(p):
    try:
        p.stdin.close()
    except OSError:
        pass
    try:
        p.wait(timeout=5)
    except subprocess.TimeoutExpired:
        try:
            os.killpg(p.pid, signal.SIGTERM)
            p.wait(timeout=5)
        except (OSError, subprocess.TimeoutExpired):
            os.killpg(p.pid, signal.SIGKILL)


def winsize(fd, rows, cols):
    fcntl.ioctl(fd, termios.TIOCSWINSZ, struct.pack("HHHH", rows, cols, 0, 0))


def start(adb, serial, log):
    """Starts the server on a thread and returns the Relay; the watcher calls plugged() while the Thor is connected."""
    r = Relay(adb, serial, log)

    def run():
        while True:
            try:
                r.serve()
            except OSError as e:
                log("relay: can't listen on port %d (%s); trying again in a minute" % (PORT, e))
                time.sleep(60)

    threading.Thread(target=run, name="relay", daemon=True).start()
    return r
