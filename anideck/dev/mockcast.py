#!/usr/bin/env python3
"""A stand-in Chromecast for testing casting without a TV.

Speaks the Cast protocol (CASTV2: TLS on port 8009; each message a 4-byte length and a protobuf CastMessage carrying
JSON) and answers the way Google's Default Media Receiver (app CC1AD845) does. On LOAD it reads what a TV would: the
video (ffmpeg probes it, then seeks into the middle and decodes a frame; HLS playlists, keys and first segments are
fetched one by one), every text track (checked as WebVTT) and the image, all with the receiver's Origin so missing
CORS headers show up. Playback is simulated: the clock runs while the state is PLAYING.

    python3 dev/mockcast.py
    adb reverse tcp:8009 tcp:8009      # then add the receiver in the app at 127.0.0.1:8009:
        AniDeck:  Deck.cmd(JSON.stringify({c: 'castAdd', name: 'Mock TV', host: '127.0.0.1', port: 8009})) on the bottom page
        CrossBar: adb shell setprop debug.crossbar.cast 127.0.0.1:8009 (the player's Cast to TV list shows it)

Media on the Thor's Wi-Fi address is fetched directly when this Mac can reach it, else through `adb forward`.

Control, as if someone used the TV's remote: http://127.0.0.1:8010/<name>
    status            the receiver's state and what the last LOAD's check found
    pause, play, seek?t=S
    finish            the video ends where it is (a test never reports reaching the end of an episode)
    fail              the TV's player hits an error
    close             the player is closed on the TV
    drop              the TV disappears: the connection is cut
    mute, unmute      the TV stops answering anything, and starts again
    reject?type=T&order=status-first|error-first
                      LOADs of content type T fail (IDLE/ERROR and LOAD_FAILED, in that order or the other);
                      reject with no type accepts everything again
Every message (heartbeats aside) goes to /tmp/mockcast/log.jsonl.
"""
import json
import os
import re
import signal
import socket
import ssl
import struct
import subprocess
import sys
import threading
import time
import traceback
import urllib.error
import urllib.parse
import urllib.request
import uuid
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer


def tool(rel):
    """A path under ~ or ~/Documents, whichever holds it."""
    home = os.path.expanduser('~')
    for base in (home, os.path.join(home, 'Documents')):
        path = os.path.join(base, rel)
        if os.path.exists(path):
            return path
    return os.path.join(home, rel)


ADB = os.path.expanduser('~/platform-tools/adb')
FFMPEG = tool('xmb-launcher/tools/ffmpeg')
DIR = '/tmp/mockcast'
CAST_PORT, CONTROL_PORT = 8009, 8010
DMR, BACKDROP = 'CC1AD845', 'E8C28D3C'
CONNECTION = 'urn:x-cast:com.google.cast.tp.connection'
HEARTBEAT = 'urn:x-cast:com.google.cast.tp.heartbeat'
RECEIVER = 'urn:x-cast:com.google.cast.receiver'
MEDIA = 'urn:x-cast:com.google.cast.media'
PLATFORM = 'receiver-0'
# The Default Media Receiver is a page from gstatic.com, so its requests for streams and subtitles carry this Origin.
ORIGIN = 'https://www.gstatic.com'
AGENT = 'Mozilla/5.0 (X11; Linux armv7l) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/114.0.0.0 Safari/537.36 CrKey/1.56.500000 mockcast'


# ---- CastMessage: 1 protocol_version, 2 source_id, 3 destination_id, 4 namespace, 5 payload_type, 6 payload_utf8 ----

def varint(n):
    out = bytearray()
    while True:
        b, n = n & 0x7F, n >> 7
        out.append(b | 0x80 if n else b)
        if not n:
            return bytes(out)


def field(tag, s):
    v = s.encode('utf-8')
    return bytes([tag]) + varint(len(v)) + v


def encode(src, dst, ns, payload):
    return (b'\x08\x00' + field(0x12, src) + field(0x1a, dst) + field(0x22, ns) + b'\x28\x00'
            + field(0x32, json.dumps(payload, separators=(',', ':'))))


def decode(b):
    out, i = {}, 0

    def rv():
        nonlocal i
        v = shift = 0
        while True:
            x = b[i]
            i += 1
            v |= (x & 0x7F) << shift
            if not x & 0x80:
                return v
            shift += 7

    while i < len(b):
        tag = rv()
        f, w = tag >> 3, tag & 7
        if w == 0:
            out[f] = rv()
        elif w == 2:
            n = rv()
            out[f] = b[i:i + n]
            i += n
        elif w == 1:
            i += 8
        elif w == 5:
            i += 4
        else:
            raise ValueError('wire type %d' % w)

    def text(k):
        v = out.get(k, b'')
        return v.decode('utf-8') if isinstance(v, bytes) else ''

    body = text(6)
    return {'version': out.get(1), 'src': text(2), 'dst': text(3), 'ns': text(4), 'ptype': out.get(5),
            'payload': json.loads(body) if body else None}


# ---- log ----

LOG_LOCK = threading.Lock()
SHORT = {CONNECTION: 'connection', HEARTBEAT: 'heartbeat', RECEIVER: 'receiver', MEDIA: 'media'}


def log(kind, **kw):
    entry = dict(at=round(time.time(), 3), kind=kind, **kw)
    with LOG_LOCK:
        with open(os.path.join(DIR, 'log.jsonl'), 'a') as f:
            f.write(json.dumps(entry) + '\n')
        if kind in ('in', 'out'):
            arrow = '<-' if kind == 'in' else '->'
            p = json.dumps(kw.get('payload'), separators=(',', ':'))
            print('%s %s %s %s' % (time.strftime('%H:%M:%S'), arrow, kw.get('ns'), p[:400]), flush=True)
        else:
            print('%s %s %s' % (time.strftime('%H:%M:%S'), kind, json.dumps(kw)[:1500]), flush=True)


# ---- reading media the way a TV does ----

FORWARDS = {}


def reach(url):
    """url, or the same address through an adb forward when this Mac can't reach the Thor directly."""
    u = urllib.parse.urlsplit(url)
    if u.hostname in (None, '127.0.0.1', 'localhost'):
        return url
    key = (u.hostname, u.port or 80)
    if key not in FORWARDS:
        try:
            socket.create_connection(key, timeout=1.5).close()
            FORWARDS[key] = None
        except OSError:
            out = subprocess.run([ADB, 'forward', 'tcp:0', 'tcp:%d' % key[1]], capture_output=True, text=True).stdout.strip()
            FORWARDS[key] = int(out)
            log('note', text='%s:%d is not reachable from this Mac; reading it through adb forward on port %s' % (key[0], key[1], out))
    local = FORWARDS[key]
    return url if local is None else urllib.parse.urlunsplit((u.scheme, '127.0.0.1:%d' % local, u.path, u.query, u.fragment))


def get(url, rng=None, limit=None):
    """(status, headers, body) with the receiver's Origin; limit stops reading early, as a player that seeks does."""
    req = urllib.request.Request(reach(url), headers={'Origin': ORIGIN, 'User-Agent': AGENT})
    if rng:
        req.add_header('Range', rng)
    try:
        with urllib.request.urlopen(req, timeout=30) as res:
            body = res.read(limit) if limit else res.read()
            return res.status, {k.lower(): v for k, v in res.headers.items()}, body
    except urllib.error.HTTPError as e:
        return e.code, {k.lower(): v for k, v in e.headers.items()}, e.read()


def ffmpeg(args, timeout=120):
    try:
        p = subprocess.run([FFMPEG, '-hide_banner', '-nostdin'] + args, capture_output=True, text=True, timeout=timeout)
        return p.returncode, p.stderr
    except subprocess.TimeoutExpired:
        return -1, 'timed out'


def probe(url):
    """ffmpeg's view of a video: its duration and streams."""
    _, err = ffmpeg(['-i', reach(url)])
    m = re.search(r'Duration: (\d+):(\d+):(\d+(?:\.\d+)?)', err)
    dur = int(m.group(1)) * 3600 + int(m.group(2)) * 60 + float(m.group(3)) if m else None
    streams = [s.strip() for s in re.findall(r'Stream #\d+:\d+.*', err)]
    return dur, streams, err


def problems_cors(h, what, r):
    if h.get('access-control-allow-origin') not in ('*', ORIGIN):
        r['problems'].append('%s has no Access-Control-Allow-Origin header, which the TV needs' % what)


def check_file(url, r):
    st, h, body = get(url, 'bytes=0-', limit=65536)
    r['first_read'] = {'status': st, 'type': h.get('content-type'), 'length': h.get('content-length'),
                       'range': h.get('content-range'), 'ranges': h.get('accept-ranges')}
    if st not in (200, 206):
        r['problems'].append('the video answered HTTP %d' % st)
        return False
    if st != 206:
        r['problems'].append('the video ignored the byte range, so the TV could not seek')
    st2, h2, _ = get(url, 'bytes=1000-1999')
    if st2 != 206 or h2.get('content-length') != '1000':
        r['problems'].append('a range from the middle answered %d with %s bytes' % (st2, h2.get('content-length')))
    dur, streams, err = probe(url)
    r['duration'], r['streams'] = dur, streams
    if not dur or not any(' Video: ' in s for s in streams):
        r['problems'].append('ffmpeg found no video: ' + err[-300:])
        return False
    rc, err = ffmpeg(['-v', 'error', '-ss', '%.1f' % (dur / 2), '-i', reach(url), '-frames:v', '1', '-f', 'null', '-'])
    r['seek_middle'] = 'ok' if rc == 0 else err[-300:]
    if rc != 0:
        r['problems'].append('seeking to the middle failed')
        return False
    return True


def kind_of(seg):
    if seg[:1] == b'\x47':
        return 'mpeg-ts'
    if seg[4:8] in (b'ftyp', b'styp', b'moof', b'sidx'):
        return 'fmp4'
    if seg[:3] == b'ID3' or seg[:2] in (b'\xff\xf1', b'\xff\xf9'):
        return 'aac'
    return 'unknown %r' % seg[:8]


def check_playlist(url, r, depth=0):
    st, h, body = get(url)
    text = body.decode('utf-8', 'replace')
    entry = {'url': url.rsplit('/', 1)[-1], 'status': st, 'type': h.get('content-type')}
    r['playlists'].append(entry)
    problems_cors(h, 'playlist ' + entry['url'], r)
    if st != 200 or not text.startswith('#EXTM3U'):
        r['problems'].append('playlist %s answered %d: %r' % (entry['url'], st, text[:80]))
        return None
    lines = [l.strip() for l in text.splitlines()]
    if any(l.startswith('#EXT-X-STREAM-INF') for l in lines):
        kids = []
        for i, l in enumerate(lines):
            if l.startswith('#EXT-X-STREAM-INF'):
                nxt = next((x for x in lines[i + 1:] if x and not x.startswith('#')), None)
                if nxt:
                    kids.append(('video', nxt))
            for m in re.finditer(r'TYPE=(AUDIO|SUBTITLES),.*?URI="([^"]+)"', l):
                kids.append((m.group(1).lower(), m.group(2)))
        entry['master'] = [k for k, _ in kids]
        total = None
        for k, u in kids[:6]:
            d = check_playlist(urllib.parse.urljoin(url, u), r, depth + 1)
            if k == 'video' and d and total is None:
                total = d
        return total
    segs = [l for l in lines if l and not l.startswith('#')]
    entry['segments'] = len(segs)
    entry['duration'] = round(sum(float(m) for m in re.findall(r'#EXTINF:([\d.]+)', text)), 2)
    for l in lines:
        m = re.search(r'URI="([^"]+)"', l)
        if m and (l.startswith('#EXT-X-KEY') or l.startswith('#EXT-X-MAP')):
            what = 'key' if l.startswith('#EXT-X-KEY') else 'init segment'
            s2, h2, b2 = get(urllib.parse.urljoin(url, m.group(1)))
            entry[what] = '%d, %d bytes' % (s2, len(b2))
            problems_cors(h2, what, r)
            if s2 != 200:
                r['problems'].append('%s answered %d' % (what, s2))
    if segs:
        s3, h3, b3 = get(urllib.parse.urljoin(url, segs[0]), limit=4096)
        entry['first_segment'] = '%d, %s, %s' % (s3, h3.get('content-type'), kind_of(b3))
        problems_cors(h3, 'segment', r)
        if s3 not in (200, 206):
            r['problems'].append('first segment answered %d' % s3)
    return entry['duration']


def check_hls(url, r):
    r['playlists'] = []
    dur = check_playlist(url, r)
    r['duration'] = dur
    rc, err = ffmpeg(['-v', 'error', '-i', reach(url), '-t', '4', '-f', 'null', '-'], timeout=180)
    r['first_seconds'] = 'ok' if rc == 0 else err[-400:]
    if rc != 0:
        r['problems'].append('ffmpeg could not play the first seconds')
    return bool(dur) and rc == 0


def check_track(t):
    url = t.get('trackContentId', '')
    out = {'id': t.get('trackId'), 'name': t.get('name'), 'language': t.get('language'),
           'type': t.get('trackContentType')}
    st, h, body = get(url)
    text = body.decode('utf-8', 'replace')
    times = re.findall(r'^(\S+) --> (\S+)', text, re.M)
    bad = [a + ' --> ' + b for a, b in times
           if not re.fullmatch(r'(\d{2}:)?\d{2}:\d{2}\.\d{3}', a) or not re.fullmatch(r'(\d{2}:)?\d{2}:\d{2}\.\d{3}', b)]
    cues = [c for c in re.split(r'\n\n+', text) if '-->' in c]
    sample = next((c.split('\n', 1)[1] for c in cues if '\n' in c and c.split('\n', 1)[1].strip()), '')
    out.update(status=st, served_as=h.get('content-type'), cors=h.get('access-control-allow-origin'),
               cues=len(cues), bad_times=bad[:3], sample=sample[:120],
               ok=st == 200 and text.startswith('WEBVTT') and bool(cues) and not bad
               and h.get('access-control-allow-origin') in ('*', ORIGIN))
    return out


def check(load):
    media = load.get('media') or {}
    url = media.get('contentUrl') or media.get('contentId') or ''
    ctype = media.get('contentType', '')
    r = {'url': url, 'type': ctype, 'problems': [], 'tracks': []}
    started = time.time()
    try:
        ok = check_hls(url, r) if 'mpegurl' in ctype.lower() else check_file(url, r)
    except Exception as e:  # anything the TV would choke on
        r['problems'].append('video: %r' % e)
        ok = False
    for t in media.get('tracks') or []:
        try:
            r['tracks'].append(check_track(t))
        except Exception as e:
            r['tracks'].append({'id': t.get('trackId'), 'ok': False, 'error': repr(e)})
    images = (media.get('metadata') or {}).get('images') or []
    if images:
        try:
            st, h, body = get(images[0].get('url', ''), limit=1 << 22)
            r['image'] = '%d, %s, %d bytes' % (st, h.get('content-type'), len(body))
        except Exception as e:
            r['image'] = repr(e)
    r['ok'] = ok
    r['seconds'] = round(time.time() - started, 1)
    return r


# ---- the receiver ----

class Receiver:
    def __init__(self):
        self.lock = threading.RLock()
        self.clients = []
        self.backdrop = str(uuid.uuid4()).upper()
        self.app = None
        self.msid = 0
        self.ended = True
        self.media = None
        self.state, self.idle = 'IDLE', None
        self.base = self.since = 0.0
        self.active = []
        self.checked = None
        self.last_load = None
        self.muted = False
        self.reject = {}  # content type -> 'status-first' or 'error-first'

    # media clock
    def now(self):
        t = self.base + (time.monotonic() - self.since if self.state == 'PLAYING' else 0)
        d = (self.media or {}).get('duration')
        return min(t, d) if d else t

    def set_time(self, t):
        self.base, self.since = max(0.0, t), time.monotonic()

    def set_state(self, state, idle=None):
        self.base, self.since = self.now(), time.monotonic()
        self.state, self.idle = state, idle

    # status
    def receiver_status(self):
        if self.app:
            app = {'appId': DMR, 'appType': 'WEB', 'displayName': 'Default Media Receiver', 'iconUrl': '',
                   'isIdleScreen': False, 'launchedFromCloud': False,
                   'namespaces': [{'name': n} for n in ('urn:x-cast:com.google.cast.cac', 'urn:x-cast:com.google.cast.debugoverlay',
                                                         'urn:x-cast:com.google.cast.broadcast', MEDIA)],
                   'sessionId': self.app, 'statusText': 'Default Media Receiver', 'transportId': self.app, 'universalAppId': DMR}
        else:
            app = {'appId': BACKDROP, 'appType': 'WEB', 'displayName': 'Backdrop', 'iconUrl': '', 'isIdleScreen': True,
                   'launchedFromCloud': False, 'namespaces': [{'name': 'urn:x-cast:com.google.cast.sse'}],
                   'sessionId': self.backdrop, 'statusText': '', 'transportId': self.backdrop, 'universalAppId': BACKDROP}
        return {'applications': [app], 'userEq': {},
                'volume': {'controlType': 'attenuation', 'level': 1.0, 'muted': False, 'stepInterval': 0.05}}

    def media_status(self, full):
        if not self.app or self.ended or not self.msid:
            return []
        s = {'mediaSessionId': self.msid, 'playbackRate': 1, 'playerState': self.state, 'currentTime': round(self.now(), 3),
             'supportedMediaCommands': 12303, 'volume': {'level': 1, 'muted': False}, 'activeTrackIds': list(self.active),
             'currentItemId': 1, 'repeatMode': 'REPEAT_OFF'}
        if self.idle:
            s['idleReason'] = self.idle
        if full and self.media:
            s['media'] = self.media
        return [s]

    def peers(self, dest):
        """(client, sender id) for every sender connected to dest."""
        return [(c, s) for c in list(self.clients) for (s, d) in list(c.peers) if d == dest]

    def broadcast_receiver(self, rid=0, asker=None):
        for c in list(self.clients):
            for s in {s for (s, d) in c.peers if d == PLATFORM}:
                c.send(PLATFORM, s, RECEIVER, {'type': 'RECEIVER_STATUS', 'requestId': rid if (c, s) == asker else 0,
                                               'status': self.receiver_status()})

    def broadcast_media(self, rid=0, asker=None, full=False):
        status = self.media_status(full)
        for c, s in self.peers(self.app):
            c.send(self.app, s, MEDIA, {'type': 'MEDIA_STATUS', 'requestId': rid if (c, s) == asker else 0, 'status': status})

    def end_media(self, why, rid=0, asker=None):
        self.set_state('IDLE', why)
        self.broadcast_media(rid, asker)
        self.ended = True

    # messages
    def handle(self, c, m):
        ns, p, src, dst = m['ns'], m['payload'] or {}, m['src'], m['dst']
        if not c.sender:
            c.sender = src
        t = p.get('type')
        if ns == HEARTBEAT:
            if t == 'PING':
                c.send(dst, src, HEARTBEAT, {'type': 'PONG'})
            return
        log('in', src=src, dst=dst, ns=SHORT.get(ns, ns), payload=p)
        if m['version'] not in (0, None) or m['ptype'] not in (0, None):
            log('problem', text='protocol_version %s, payload_type %s' % (m['version'], m['ptype']))
        with self.lock:
            if ns == CONNECTION:
                if t == 'CONNECT':
                    c.peers.add((src, dst))
                elif t == 'CLOSE':
                    c.peers.discard((src, dst))
                return
            if (src, dst) not in c.peers:
                # A real receiver drops messages on a virtual connection that was never opened.
                log('problem', text='%s sent %s to %s without a CONNECT first; dropped' % (src, t, dst))
                return
            if ns == RECEIVER and dst == PLATFORM:
                self.on_receiver(c, src, p)
            elif ns == MEDIA and self.app and dst == self.app:
                self.on_media(c, src, p)
            else:
                log('problem', text='%s to %s: nothing there answers it' % (SHORT.get(ns, ns), dst))

    def on_receiver(self, c, src, p):
        t, rid = p.get('type'), p.get('requestId', 0)
        if t == 'GET_STATUS':
            c.send(PLATFORM, src, RECEIVER, {'type': 'RECEIVER_STATUS', 'requestId': rid, 'status': self.receiver_status()})
        elif t == 'LAUNCH':
            if p.get('appId') != DMR:
                c.send(PLATFORM, src, RECEIVER, {'type': 'LAUNCH_ERROR', 'requestId': rid, 'reason': 'NOT_FOUND'})
                return

            def launched():
                time.sleep(1.5)  # a real one takes a few seconds to start the player page
                with self.lock:
                    if not self.app:
                        self.app = str(uuid.uuid4()).upper()
                        self.msid, self.ended, self.media = 0, True, None
                    self.broadcast_receiver(rid, (c, src))

            threading.Thread(target=launched, daemon=True).start()
        elif t == 'STOP':
            if not self.app or p.get('sessionId') != self.app:
                c.send(PLATFORM, src, RECEIVER, {'type': 'INVALID_REQUEST', 'requestId': rid, 'reason': 'INVALID_SESSION_ID'})
                return
            self.stop_app(rid, (c, src))
        elif t in ('SET_VOLUME', 'GET_APP_AVAILABILITY'):
            c.send(PLATFORM, src, RECEIVER, {'type': 'RECEIVER_STATUS', 'requestId': rid, 'status': self.receiver_status()})
        else:
            c.send(PLATFORM, src, RECEIVER, {'type': 'INVALID_REQUEST', 'requestId': rid, 'reason': 'INVALID_COMMAND'})

    def stop_app(self, rid=0, asker=None):
        if not self.app:
            return
        for c, s in self.peers(self.app):
            c.send(self.app, s, CONNECTION, {'type': 'CLOSE'})
            c.peers.discard((s, self.app))
        self.app, self.ended, self.media, self.msid = None, True, None, 0
        self.state, self.idle = 'IDLE', None
        self.broadcast_receiver(rid, asker)

    def on_media(self, c, src, p):
        t, rid = p.get('type'), p.get('requestId', 0)
        if t == 'GET_STATUS':
            c.send(self.app, src, MEDIA, {'type': 'MEDIA_STATUS', 'requestId': rid, 'status': self.media_status(True)})
            return
        if t == 'LOAD':
            self.load(c, src, p)
            return
        if self.ended or p.get('mediaSessionId') != self.msid:
            c.send(self.app, src, MEDIA, {'type': 'INVALID_REQUEST', 'requestId': rid, 'reason': 'INVALID_MEDIA_SESSION_ID'})
            return
        if t == 'PLAY':
            self.set_state('PLAYING')
        elif t == 'PAUSE':
            self.set_state('PAUSED')
        elif t == 'SEEK':
            if self.state == 'PLAYING':
                self.set_state('PLAYING')
            self.set_time(float(p.get('currentTime', self.now())))
            if p.get('resumeState') == 'PLAYBACK_START':
                self.set_state('PLAYING')
            elif p.get('resumeState') == 'PLAYBACK_PAUSE':
                self.set_state('PAUSED')
        elif t == 'EDIT_TRACKS_INFO':
            ids = p.get('activeTrackIds')
            known = {x.get('trackId') for x in (self.media or {}).get('tracks') or []}
            if ids is not None:
                if any(i not in known for i in ids):
                    c.send(self.app, src, MEDIA, {'type': 'INVALID_REQUEST', 'requestId': rid, 'reason': 'INVALID_PARAMS'})
                    return
                self.active = list(ids)
        elif t == 'STOP':
            self.end_media('CANCELLED', rid, (c, src))
            return
        else:
            c.send(self.app, src, MEDIA, {'type': 'INVALID_REQUEST', 'requestId': rid, 'reason': 'INVALID_COMMAND'})
            return
        self.broadcast_media(rid, (c, src))

    def load(self, c, src, p):
        rid = p.get('requestId', 0)
        if not self.ended:
            self.end_media('INTERRUPTED')
        self.msid += 1
        self.ended = False
        self.media = dict(p.get('media') or {})
        self.last_load = p
        self.active = list(p.get('activeTrackIds') or [])
        self.set_time(float(p.get('currentTime') or 0))
        self.state, self.idle = 'BUFFERING', None
        self.broadcast_media(0, full=True)
        gen = self.msid
        order = self.reject.get(self.media.get('contentType', ''))
        if order:
            def refused():
                time.sleep(0.5)
                with self.lock:
                    if gen != self.msid or self.ended:
                        return
                    self.checked = {'rejected': self.media.get('contentType'), 'order': order}
                    log('rejected', type=self.media.get('contentType'), order=order)
                    failed = {'type': 'LOAD_FAILED', 'requestId': rid, 'itemId': 1}
                    if order == 'error-first':
                        c.send(self.app, src, MEDIA, failed)
                        self.end_media('ERROR')
                    else:
                        self.end_media('ERROR')
                        c.send(self.app, src, MEDIA, failed)

            threading.Thread(target=refused, daemon=True).start()
            return

        def checked():
            r = check(p)
            with self.lock:
                if gen != self.msid or self.ended:
                    return
                self.checked = r
                log('checked', **r)
                if not r['ok']:
                    c.send(self.app, src, MEDIA, {'type': 'LOAD_FAILED', 'requestId': rid, 'itemId': 1})
                    self.end_media('ERROR')
                    return
                if r.get('duration'):
                    self.media['duration'] = r['duration']
                self.set_state('PLAYING' if p.get('autoplay', True) else 'PAUSED')
                self.broadcast_media(rid, (c, src), full=True)

        threading.Thread(target=checked, daemon=True).start()

    def clock(self):
        while True:
            time.sleep(0.5)
            with self.lock:
                d = (self.media or {}).get('duration')
                if self.app and not self.ended and self.state == 'PLAYING' and d and self.now() >= d:
                    self.end_media('FINISHED')

    def gone(self, c):
        with self.lock:
            if c in self.clients:
                self.clients.remove(c)

    def summary(self):
        with self.lock:
            m = self.media or {}
            return {'app': bool(self.app), 'senders': [sorted(c.peers) for c in self.clients], 'mediaSessionId': self.msid,
                    'state': self.state if not self.ended else 'IDLE', 'idleReason': self.idle, 'time': round(self.now(), 1),
                    'duration': m.get('duration'), 'title': (m.get('metadata') or {}).get('title'),
                    'subtitle': (m.get('metadata') or {}).get('subtitle'), 'activeTrackIds': self.active,
                    'tracks': [(t.get('trackId'), t.get('name'), t.get('language')) for t in m.get('tracks') or []],
                    'muted': self.muted, 'checked': self.checked}


class Client(threading.Thread):
    def __init__(self, rx, sock, addr):
        super().__init__(daemon=True)
        self.rx, self.sock, self.addr = rx, sock, addr
        self.wlock = threading.Lock()
        self.alive = True
        self.sender = None
        self.peers = set()

    def send(self, src, dst, ns, payload):
        if self.rx.muted or not self.alive:
            return
        data = encode(src, dst, ns, payload)
        try:
            with self.wlock:
                self.sock.sendall(struct.pack('>I', len(data)) + data)
        except OSError:
            self.alive = False
            return
        if ns != HEARTBEAT:
            log('out', src=src, dst=dst, ns=SHORT.get(ns, ns), payload=payload)

    def recv(self, n):
        b = b''
        while len(b) < n:
            chunk = self.sock.recv(n - len(b))
            if not chunk:
                raise EOFError('closed')
            b += chunk
        return b

    def run(self):
        log('connected', peer='%s:%d' % self.addr[:2], tls=self.sock.version())
        threading.Thread(target=self.pinger, daemon=True).start()
        why = 'closed'
        try:
            while self.alive:
                n = struct.unpack('>I', self.recv(4))[0]
                if n > 1 << 20:
                    raise ValueError('message of %d bytes' % n)
                raw = self.recv(n)
                if self.rx.muted:
                    continue
                try:
                    self.rx.handle(self, decode(raw))
                except Exception:
                    log('problem', text='a message it could not handle: ' + traceback.format_exc(limit=3), raw=raw[:200].hex())
        except (EOFError, OSError, ValueError) as e:
            why = str(e)
        finally:
            self.alive = False
            log('disconnected', peer='%s:%d' % self.addr[:2], why=why)
            self.rx.gone(self)
            try:
                self.sock.close()
            except OSError:
                pass

    def pinger(self):
        while self.alive:
            time.sleep(5)
            if self.sender:
                self.send(PLATFORM, self.sender, HEARTBEAT, {'type': 'PING'})

    def drop(self):
        self.alive = False
        try:
            self.sock.shutdown(socket.SHUT_RDWR)
        except OSError:
            pass


def control(rx):
    class H(BaseHTTPRequestHandler):
        def log_message(self, *a):
            pass

        def do_GET(self):
            u = urllib.parse.urlsplit(self.path)
            q = dict(urllib.parse.parse_qsl(u.query))
            name = u.path.strip('/') or 'status'
            with rx.lock:
                live = rx.app and not rx.ended
                if name == 'pause' and live:
                    rx.set_state('PAUSED')
                    rx.broadcast_media()
                elif name == 'play' and live:
                    rx.set_state('PLAYING')
                    rx.broadcast_media()
                elif name == 'seek' and live:
                    rx.set_time(float(q.get('t', 0)))
                    rx.broadcast_media()
                elif name == 'finish' and live:
                    rx.end_media('FINISHED')
                elif name == 'fail' and live:
                    rx.end_media('ERROR')
                elif name == 'close':
                    rx.stop_app()
                elif name == 'drop':
                    for c in list(rx.clients):
                        c.drop()
                elif name == 'mute':
                    rx.muted = True
                elif name == 'unmute':
                    rx.muted = False
                elif name == 'reject':
                    if q.get('type'):
                        rx.reject[q['type']] = q.get('order', 'status-first')
                    else:
                        rx.reject.clear()
                elif name != 'status':
                    self.send_response(400)
                    self.end_headers()
                    self.wfile.write(b'unknown, or nothing is playing\n')
                    return
                if name != 'status':
                    log('control', action=name, **q)
            body = json.dumps(rx.summary(), indent=1).encode()
            self.send_response(200)
            self.send_header('Content-Type', 'application/json')
            self.send_header('Content-Length', str(len(body)))
            self.end_headers()
            self.wfile.write(body)

    ThreadingHTTPServer(('127.0.0.1', CONTROL_PORT), H).serve_forever()


def main():
    os.makedirs(DIR, exist_ok=True)
    cert, key = os.path.join(DIR, 'cert.pem'), os.path.join(DIR, 'key.pem')
    if not os.path.exists(cert):
        subprocess.run(['openssl', 'req', '-x509', '-newkey', 'rsa:2048', '-nodes', '-keyout', key, '-out', cert,
                        '-days', '30', '-subj', '/CN=mockcast'], check=True, capture_output=True)
    tls = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    tls.load_cert_chain(cert, key)
    rx = Receiver()
    threading.Thread(target=rx.clock, daemon=True).start()
    threading.Thread(target=control, args=(rx,), daemon=True).start()

    def bye(*_):
        for local in FORWARDS.values():
            if local:
                subprocess.run([ADB, 'forward', '--remove', 'tcp:%d' % local], capture_output=True)
        os._exit(0)

    signal.signal(signal.SIGINT, bye)
    signal.signal(signal.SIGTERM, bye)
    srv = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
    srv.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
    srv.bind(('127.0.0.1', CAST_PORT))
    srv.listen(8)
    log('listening', cast=CAST_PORT, control=CONTROL_PORT, python=sys.version.split()[0], ssl=ssl.OPENSSL_VERSION)
    while True:
        s, addr = srv.accept()
        try:
            s = tls.wrap_socket(s, server_side=True)
        except (ssl.SSLError, OSError) as e:
            log('tls failed', peer='%s:%d' % addr[:2], why=str(e))
            s.close()
            continue
        c = Client(rx, s, addr)
        with rx.lock:
            rx.clients.append(c)
        c.start()


if __name__ == '__main__':
    main()
