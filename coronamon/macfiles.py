"""The Mac's folders for the Thor, over the USB cable. The watcher runs it next to relay.py.

Coronamon shows them as "Mac" in Android's Files app and in every app's file picker (MacFiles.java, a document
provider) while the Thor is plugged in. adb reverse brings the Thor's 127.0.0.1:FILES_PORT here (relay.py keeps it),
and every request carries relay.py's token as "Authorization: Bearer TOKEN".
  GET  /list?p=PATH             {"items": [{name, dir, size, mtime, w}]}; PATH "" lists the shared folders and adds
                                "mac", the Mac's name
  GET  /stat?p=PATH             one of those items
  GET  /file?p=PATH             the file, or part of it with "Range: bytes=A-B"
  PUT  /file?p=PATH             writes the body (chunked or with a length) to the file, new or replaced
  POST /mkdir?p=PATH            a new folder
  POST /rename?p=PATH&to=NAME   a new name in the same folder
  POST /trash?p=PATH            into the Mac's Trash, so nothing is deleted for good
PATH is relative and starts with a shared folder (FOLDERS, or "macFolders" in state/settings.json). Hidden files, and
anything a link leads out of the shared folders, can't be reached. Errors are {"error": text} with an HTTP status.
"""
import http.server
import json
import os
import re
import secrets
import socketserver
import stat
import subprocess
import threading
import time
import urllib.parse

from relay import FILES_PORT as PORT, token

HOME = os.path.expanduser("~")
ROOT = os.path.dirname(os.path.abspath(__file__))
SETTINGS = os.path.join(ROOT, "state", "settings.json")
FOLDERS = ["Desktop", "Documents", "Downloads", "Movies", "Music", "Pictures"]
TRASH = os.path.join(HOME, ".Trash")
CHUNK = 1 << 20


class Refused(Exception):
    def __init__(self, code, msg):
        super().__init__(msg)
        self.code = code


def folders():
    try:
        with open(SETTINGS) as f:
            names = json.load(f).get("macFolders")
        if isinstance(names, list):
            return [n for n in names if isinstance(n, str) and n and "/" not in n and not n.startswith(".")]
    except (OSError, ValueError):
        pass
    return FOLDERS


def mac_name():
    try:
        return subprocess.run(["scutil", "--get", "ComputerName"], capture_output=True, text=True,
                              timeout=5).stdout.strip()
    except (OSError, subprocess.TimeoutExpired):
        return ""


def good_name(name):
    return bool(name) and "/" not in name and name not in (".", "..") and not name.startswith(".") and "\0" not in name


def split(rel):
    parts = [p for p in (rel or "").split("/") if p]
    if parts and (not all(good_name(p) for p in parts) or parts[0] not in folders()):
        raise Refused(404, "that isn't in the Mac's shared folders")
    return parts


def inside(real, base):
    return real == base or real.startswith(base + os.sep)


def resolve(rel):
    """The real path of an existing PATH, or None for the top (the list of shared folders)."""
    parts = split(rel)
    if not parts:
        return None
    base = os.path.realpath(os.path.join(HOME, parts[0]))
    real = os.path.realpath(os.path.join(base, *parts[1:]))
    if not inside(real, base):
        raise Refused(404, "that leads out of the Mac's shared folders")
    if not os.path.exists(real):
        raise Refused(404, "it isn't on the Mac any more")
    return real


def resolve_new(rel):
    """Where a new file or folder at PATH goes: its folder must exist and be shared, the name can be new."""
    parts = split(rel)
    if len(parts) < 2:
        raise Refused(403, "the shared folders themselves can't be changed from the Thor")
    folder = resolve("/".join(parts[:-1]))
    if not os.path.isdir(folder):
        raise Refused(409, "that isn't inside a folder")
    return os.path.join(folder, parts[-1])


def item(path, name):
    st = os.stat(path)
    d = stat.S_ISDIR(st.st_mode)
    return {"name": name, "dir": d, "size": 0 if d else st.st_size, "mtime": int(st.st_mtime * 1000),
            "w": os.access(path, os.W_OK)}


def listing(rel):
    real = resolve(rel)
    out = []
    if real is None:
        for n in folders():
            p = os.path.join(HOME, n)
            if os.path.isdir(p):
                out.append(item(p, n))
        return out
    if not os.path.isdir(real):
        raise Refused(400, "that's a file, not a folder")
    base = os.path.realpath(os.path.join(HOME, split(rel)[0]))
    with os.scandir(real) as it:
        for e in it:
            if not good_name(e.name) or "\r" in e.name:
                continue
            try:
                if e.is_symlink() and not inside(os.path.realpath(e.path), base):
                    continue
                out.append(item(e.path, e.name))
            except OSError:
                continue
    return out


class Handler(http.server.BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"
    server_version = "CoronamonMacFiles/1"

    def log_message(self, fmt, *args):
        pass

    def do_GET(self):
        self.route("GET")

    def do_PUT(self):
        self.route("PUT")

    def do_POST(self):
        self.route("POST")

    def route(self, method):
        u = urllib.parse.urlsplit(self.path)
        q = {k: v[-1] for k, v in urllib.parse.parse_qs(u.query, keep_blank_values=True).items()}
        rel = q.get("p", "")
        try:
            auth = self.headers.get("Authorization", "")
            if not (auth.startswith("Bearer ") and secrets.compare_digest(auth[7:].strip(), token())):
                raise Refused(401, "the Mac didn't recognize this Thor; plug it in again")
            if (method, u.path) == ("GET", "/list"):
                out = {"items": listing(rel)}
                if not split(rel):
                    out["mac"] = self.server.mac
                return self.send_json(out)
            if (method, u.path) == ("GET", "/stat"):
                real = resolve(rel)
                parts = split(rel)
                return self.send_json(item(real, parts[-1]) if real else {"name": "", "dir": True, "size": 0, "mtime": 0, "w": False})
            if (method, u.path) == ("GET", "/file"):
                return self.send_file(resolve(rel))
            if (method, u.path) == ("PUT", "/file"):
                return self.send_json(self.receive(resolve_new(rel)))
            if (method, u.path) == ("POST", "/mkdir"):
                dst = resolve_new(rel)
                os.mkdir(dst)
                return self.send_json(item(dst, os.path.basename(dst)))
            if (method, u.path) == ("POST", "/rename"):
                return self.send_json(self.rename(rel, q.get("to", "")))
            if (method, u.path) == ("POST", "/trash"):
                return self.send_json(self.trash(rel))
            raise Refused(404, "the Mac doesn't know that request")
        except Refused as e:
            self.fail(e.code, str(e))
        except FileExistsError:
            self.fail(409, "something on the Mac already has that name")
        except FileNotFoundError:
            self.fail(404, "it isn't on the Mac any more")
        except PermissionError as e:
            self.fail(403, "the Mac won't let Coronamon's watcher %s that (%s)"
                      % ("open" if method == "GET" else "change", e.strerror or e))
        except (ConnectionError, BrokenPipeError):
            self.close_connection = True
        except OSError as e:
            self.fail(500, "the Mac couldn't do that: %s" % (e.strerror or e))

    def fail(self, code, msg):
        # A request body that wasn't read would be taken for the next request.
        if self.command == "PUT" or int(self.headers.get("Content-Length") or 0) > 0:
            self.close_connection = True
        try:
            self.send_json({"error": msg}, code)
        except OSError:
            self.close_connection = True

    def send_json(self, data, code=200):
        body = json.dumps(data).encode()
        self.send_response(code)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def send_file(self, real):
        if real is None or not os.path.isfile(real):
            raise Refused(400, "that's a folder, not a file")
        with open(real, "rb") as f:
            size = os.fstat(f.fileno()).st_size
            start, end, code = 0, size - 1, 200
            rng = self.headers.get("Range")
            if rng:
                m = re.match(r"bytes=(\d*)-(\d*)$", rng.strip())
                if not m or m.groups() == ("", ""):
                    raise Refused(416, "bad range")
                a, b = m.groups()
                if a:
                    start, end = int(a), min(size - 1, int(b)) if b else size - 1
                else:
                    start = max(0, size - int(b))
                if start >= size or start > end:
                    self.send_response(416)
                    self.send_header("Content-Range", "bytes */%d" % size)
                    self.send_header("Content-Length", "0")
                    self.end_headers()
                    return
                code = 206
            self.send_response(code)
            self.send_header("Content-Type", "application/octet-stream")
            self.send_header("Content-Length", str(end - start + 1))
            self.send_header("Accept-Ranges", "bytes")
            if code == 206:
                self.send_header("Content-Range", "bytes %d-%d/%d" % (start, end, size))
            self.end_headers()
            f.seek(start)
            left = end - start + 1
            try:
                while left > 0:
                    b = f.read(min(CHUNK, left))
                    if not b:
                        break
                    self.wfile.write(b)
                    left -= len(b)
            except OSError:
                # The headers are out, so an error can't be sent any more: cutting the connection tells the Thor.
                self.close_connection = True

    def receive(self, dst):
        if os.path.isdir(dst):
            raise Refused(409, "a folder on the Mac already has that name")
        part = os.path.join(os.path.dirname(dst), ".%s.coronamon-part" % os.path.basename(dst))
        chunked = "chunked" in self.headers.get("Transfer-Encoding", "").lower()
        try:
            with open(part, "wb") as f:
                if chunked:
                    while True:
                        n = int(self.rfile.readline(1024).split(b";")[0].strip() or b"0", 16)
                        if n == 0:
                            while self.rfile.readline(1024) not in (b"\r\n", b"\n", b""):
                                pass
                            break
                        self.copy(f, n)
                        self.rfile.readline(8)
                else:
                    self.copy(f, int(self.headers.get("Content-Length") or 0))
            os.replace(part, dst)
        finally:
            if os.path.exists(part):
                os.unlink(part)
        return item(dst, os.path.basename(dst))

    def copy(self, f, n):
        while n > 0:
            b = self.rfile.read(min(CHUNK, n))
            if not b:
                raise ConnectionError("the Thor stopped sending")
            f.write(b)
            n -= len(b)

    def rename(self, rel, to):
        parts = split(rel)
        if len(parts) < 2:
            raise Refused(403, "the shared folders themselves can't be renamed from the Thor")
        if not good_name(to):
            raise Refused(400, "that name can't be used on the Mac")
        real = resolve(rel)
        dst = os.path.join(os.path.dirname(real), to)
        if os.path.exists(dst):
            raise FileExistsError(dst)
        os.rename(real, dst)
        return item(dst, to)

    def trash(self, rel):
        if len(split(rel)) < 2:
            raise Refused(403, "the shared folders themselves can't be deleted from the Thor")
        real = resolve(rel)
        name = os.path.basename(real)
        dst = os.path.join(TRASH, name)
        if os.path.lexists(dst):
            stem, ext = os.path.splitext(name)
            dst = os.path.join(TRASH, "%s %s%s" % (stem, time.strftime("%H.%M.%S"), ext))
        os.rename(real, dst)
        return {"trashed": name}


class Server(socketserver.ThreadingMixIn, http.server.HTTPServer):
    daemon_threads = True
    allow_reuse_address = True


def start(log):
    """Serves on a thread while the watcher runs; relay.py's plugged() makes the port reachable from the Thor."""

    def run():
        while True:
            try:
                srv = Server(("127.0.0.1", PORT), Handler)
                srv.mac = mac_name()
                srv.serve_forever()
            except OSError as e:
                log("mac files: can't listen on port %d (%s); trying again in a minute" % (PORT, e))
                time.sleep(60)

    threading.Thread(target=run, name="macfiles", daemon=True).start()
