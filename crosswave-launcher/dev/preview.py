#!/usr/bin/env python3
"""Desktop preview of Crosswave's two pages with made-up data (no Thor needed).

  python3 dev/preview.py [port] [--apps FILE]

Serves app/assets/www at /app/ and fakes the device's /api, /img and /theme routes: apps from FILE
(a JSON list of {pkg, cls, label, kind}; default: a built-in sample), a few ROM folders, notifications
from social apps, and the built-in Crosswave theme. Icons and orbs are drawn with Pillow the way the app
draws them. dev/shoot.py drives it in headless Chrome.
"""
import io
import json
import os
import sys
import threading
import time
import http.server
import socketserver
from urllib.parse import urlsplit, parse_qs

from PIL import Image, ImageDraw, ImageFilter

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
WWW = os.path.join(ROOT, 'app', 'assets', 'www')
THEMES = os.path.join(ROOT, 'app', 'assets', 'themes')
sys.path.insert(0, os.path.join(ROOT, 'tools'))
import make_glyphs  # noqa: E402

SAMPLE = [
    ('com.android.chrome', 'Chrome', 'network'), ('com.google.android.youtube', 'YouTube', 'video'),
    ('com.twitter.android', 'X', 'social'), ('com.discord', 'Discord', 'social'), ('com.reddit.frontpage', 'Reddit', 'social'),
    ('com.android.vending', 'Google Play Store', 'network'), ('dev.anideck.app', 'AniDeck', 'video'), ('dev.crossbar.launcher', 'CrossBar', 'video'),
    ('com.spotify.music', 'Spotify', 'music'), ('com.google.android.apps.photos', 'Photos', 'photo'), ('com.android.settings', 'Settings', 'app'),
    ('com.odin.settings', 'Thor Settings', 'app'), ('pl.solidexplorer2', 'Solid Explorer', 'app'), ('com.termux', 'Termux', 'network'),
    ('com.example.companion', 'Companion', 'app'), ('com.android.deskclock', 'Clock', 'app'), ('com.google.android.calendar', 'Calendar', 'app'),
    ('com.example.screens', 'Screen Tools', 'app'), ('moe.shizuku.privileged.api', 'Shizuku', 'app'),
    ('com.example.racer', 'Sky Racer', 'game'), ('com.example.brawler', 'Pixel Brawler', 'game'), ('com.example.rpg', 'Moon Quest', 'game'),
    ('com.example.fighter', 'Arena Fighter', 'game'), ('com.example.puzzle', 'Block Garden', 'game'),
    ('com.example.moba', 'Lane Heroes', 'game'), ('com.droiddeck.launcher', 'DroidDeck', 'game'),
    ('org.ppsspp.ppsspp', 'PPSSPP', 'emulator'), ('me.magnum.melonds', 'melonDS', 'emulator'), ('org.azahar_emu.azahar', 'Azahar', 'emulator'),
    ('xyz.aethersx2.android', 'NetherSX2', 'emulator'), ('dev.igawa6.edenduo', 'Eden Duo', 'emulator'), ('com.retroarch.aarch64', 'RetroArch', 'emulator'),
    ('cyou.joiplay.joiplay', 'JoiPlay', 'emulator'), ('org.proninyaroslav.libretorrent', 'LibreTorrent', 'network'),
]
GLYPHS = {'com.android.settings': 'settings', 'com.odin.settings': 'thor', 'com.android.chrome': 'web', 'com.google.android.youtube': 'media',
          'com.twitter.android': 'social', 'com.discord': 'chat', 'org.ppsspp.ppsspp': 'ppsspp', 'me.magnum.melonds': 'melonds',
          'org.azahar_emu.azahar': 'azahar', 'com.retroarch.aarch64': 'retroarch', 'com.example.companion': 'flame',
          'com.android.vending': 'store', 'com.termux': 'terminal', 'pl.solidexplorer2': 'files', 'com.android.deskclock': 'clock'}
STATE = {'settings': None, 'started': time.time()}
COLORS = [(232, 67, 60), (60, 140, 232), (40, 180, 120), (240, 180, 40), (150, 90, 220), (30, 30, 30), (230, 120, 40), (240, 240, 240)]


def defaults():
    return {'theme': 'crosswave', 'themedIcons': False, 'stickLights': 'theme', 'music': True, 'musicVol': 1.0, 'sounds': True, 'soundVol': 1.0,
            'screenMode': 'dual', 'oneTap': False, 'rowLabels': True, 'badges': True, 'banners': True, 'notifApps': {}, 'labels': {}, 'hidden': [],
            'clock24': False, 'romRoot': '/storage/emulated/0/Roms', 'downloadArt': True, 'onlineGameInfo': True, 'players': {}, 'perfPreset': 'smooth60'}


def theme_json():
    t = json.load(open(os.path.join(THEMES, 'crosswave', 'theme.json')))
    url = lambda rel: '/theme/file?id=crosswave&p=' + rel + '&v=1'
    find = lambda base: next((base + e for e in ('.webp', '.png', '.jpg') if os.path.isfile(os.path.join(THEMES, 'crosswave', base + e))), None)
    cs = t['color_scheme']

    def rgba(v):
        v = v.lstrip('#')
        a = 255
        if len(v) == 8:
            a, v = int(v[:2], 16), v[2:]
        return 'rgba(%d,%d,%d,%.3f)' % (int(v[0:2], 16), int(v[2:4], 16), int(v[4:6], 16), a / 255)
    out = {'id': 'crosswave', 'name': t['name'], 'author': t['author'], 'mode': 'OLED', 'stamp': 1, 'builtIn': True,
           'colors': {k: rgba(v) for k, v in cs.items()}, 'settings': t['settings'],
           'wall': {'main': url('wallpapers/main.jpg'), 'mainType': 'image', 'external': url('wallpapers/external.jpg'), 'externalType': 'image'},
           'folderArt': {}, 'heroes': {}, 'icons': {}, 'smart': {}, 'overlays': {}, 'sounds': {}, 'music': [],
           'musicVolume': 0.32, 'sfxVolume': 0.55, 'lights': ['#1AA7FF', '#7CDBFF']}
    for f in ('game', 'joiplay', 'music', 'photos', 'retroarch', 'settings', 'video', 'web'):
        a, h = find('folder_art/' + f), find('folder_art/' + f + '-hero')
        if a: out['folderArt'][f] = url(a)
        if h: out['heroes'][f] = url(h)
    for p in ('psp', 'nds', 'n3ds', 'ps2'):
        out['smart'][p] = {'icon': url(find('smart_folders/by_platform/' + p + '/icon')), 'hero': url(find('smart_folders/by_platform/' + p + '/hero'))}
    out['smart']['emulators'] = {'icon': url(find('smart_folders/emulators/icon')), 'hero': url(find('smart_folders/emulators/hero'))}
    for s in os.listdir(os.path.join(THEMES, 'crosswave', 'sounds')):
        out['sounds'][os.path.splitext(s)[0]] = url('sounds/' + s)
    return out


def apps():
    path = None
    if '--apps' in sys.argv:
        path = sys.argv[sys.argv.index('--apps') + 1]
    rows = json.load(open(path)) if path else [{'pkg': p, 'cls': p + '.Main', 'label': l, 'kind': k} for p, l, k in SAMPLE]
    now = int(time.time() * 1000)
    out = []
    for i, a in enumerate(sorted(rows, key=lambda x: x['label'].lower())):
        a = dict(a)
        a.setdefault('system', a['pkg'].startswith('com.android'))
        a['updated'] = 1700000000000 + i
        a['mono'] = a['pkg'] in ('com.google.android.youtube', 'com.android.chrome')
        a['glyph'] = GLYPHS.get(a['pkg'], '')
        a['lastUsed'] = now - i * 3600_000
        a['fgTime'] = (37 - i) * 600_000 if a['kind'] == 'game' else 0
        out.append(a)
    return out


GAMES = [('psp', 'Homebrew Racer'), ('psp', 'Demo Disc'), ('nds', 'Puzzle Garden DS'),
         ('n3ds', 'Sample Adventure 3D'), ('ps2', 'Test Drive Demo'), ('switch', 'Homebrew Party')]
PLATS = [('psp', 'PlayStation Portable', 'PPSSPP'), ('ps2', 'PlayStation 2', 'NetherSX2'), ('nds', 'Nintendo DS', 'melonDS'),
         ('n3ds', 'Nintendo 3DS', 'Azahar'), ('switch', 'Nintendo Switch', 'Eden Duo')]


def home():
    s = STATE['settings']
    return {'settings': s, 'apps': apps(),
            'platforms': [{'id': p, 'name': n, 'short': p.upper(), 'emulator': e, 'players': [{'key': 'x.' + p, 'name': e, 'pkg': 'x'}]} for p, n, e in PLATS],
            'games': [{'id': 'g%d' % i, 'platform': p, 'title': t, 'file': t + '.iso', 'art': {}} for i, (p, t) in enumerate(GAMES)],
            'history': {'game:g0': {'last': int(time.time() * 1000) - 7200_000, 'count': 4, 'time': 1260000}},
            'theme': theme_json(), 'badges': {'com.twitter.android': 3, 'com.discord': 1},
            'perms': {'storage': True, 'listener': True, 'home': False, 'shortcuts': False, 'usage': True, 'write': False, 'bottomScreen': True},
            'device': {'model': 'AYN Thor', 'android': '13', 'version': '1.0.preview', 'dualScreen': True, 'joystickLights': True, 'thorSettings': True}}


NOTIFS = [
    {'key': 'n1', 'pkg': 'com.twitter.android', 'app': 'X', 'title': 'Grok', 'text': 'Your post is getting attention: 120 likes', 'social': True},
    {'key': 'n2', 'pkg': 'com.twitter.android', 'app': 'X', 'title': 'New follower', 'text': 'Someone followed you', 'social': True},
    {'key': 'n3', 'pkg': 'com.discord', 'app': 'Discord', 'title': '#handhelds', 'text': 'Who is up for a match tonight?', 'social': True,
     'actions': [{'i': 0, 'title': 'Mark as read'}]},
    {'key': 'n4', 'pkg': 'com.google.android.youtube', 'app': 'YouTube', 'title': 'New video from a channel you follow', 'text': 'Dual-screen handhelds, one year later', 'social': True},
    {'key': 'n5', 'pkg': 'com.example.companion', 'app': 'Companion', 'title': 'An update is installed', 'text': 'Sky Racer 1.2 is ready'},
]


def notifs():
    now = int(time.time() * 1000)
    allowed = lambda p: STATE['settings']['notifApps'].get(p, True)
    lst = [dict(n, time=now - i * 900_000, clearable=True, active=True, actions=n.get('actions', [])) for i, n in enumerate(NOTIFS) if allowed(n['pkg'])]
    counts = {}
    for n in lst:
        counts[n['pkg']] = counts.get(n['pkg'], 0) + 1
    return {'list': lst, 'feed': [n for n in lst if n.get('social')], 'counts': counts, 'granted': True}


def status():
    return {'wifi': True, 'wifiConnected': True, 'online': True, 'wifiLevel': 3, 'wifiMax': 4, 'bt': False, 'dnd': False, 'canWrite': False,
            'brightness': 0.62, 'autoBrightness': False, 'volume': 0.27, 'lights': STATE['settings']['stickLights'], 'lightsSupported': True,
            'music': STATE['settings']['music'], 'screenMode': STATE['settings']['screenMode'], 'listener': True, 'battery': 88, 'charging': True,
            'time': int(time.time() * 1000), 'notifs': len(notifs()['list']),
            'np': {'active': True, 'pkg': 'com.spotify.music', 'app': 'Spotify', 'title': 'Night Drive', 'artist': 'Sample Artist', 'playing': True}}


_cache = {}


def png(img):
    b = io.BytesIO()
    img.save(b, 'PNG')
    return b.getvalue()


def app_icon(pkg):
    if pkg in _cache:
        return _cache[pkg]
    label = next((l for p, l, k in SAMPLE if p == pkg), pkg.split('.')[-1])
    c = COLORS[sum(map(ord, pkg)) % len(COLORS)]
    im = Image.new('RGBA', (192, 192), c + (255,))
    d = ImageDraw.Draw(im)
    fg = (20, 20, 20) if sum(c) > 600 else (255, 255, 255)
    d.ellipse([46, 46, 146, 146], outline=fg, width=10)
    d.text((80, 80), label[:1], fill=fg)
    _cache[pkg] = png(im)
    return _cache[pkg]


BASE = None


def orb(key, size):
    global BASE
    if BASE is None:
        BASE = Image.open(os.path.join(THEMES, 'crosswave', 'orb.png')).convert('RGBA')
    kind, _, name = key.partition(':')
    rel = {'folder': ['folder_art/' + name], 'plat': ['smart_folders/by_platform/%s/icon' % name], 'smart': ['smart_folders/%s/icon' % name],
           'glyph': ['icons/' + name, 'folder_art/' + name]}.get(kind, [])
    for r in rel:
        for e in ('.webp', '.png'):
            f = os.path.join(THEMES, 'crosswave', r + e)
            if os.path.isfile(f):
                return png(Image.open(f).convert('RGBA').resize((size, size), Image.LANCZOS))
    g = {'plat': {'switch': 'switch', 'psx': 'disc'}.get(name, 'game'), 'smart': 'retroarch'}.get(kind, name)
    gp = os.path.join(WWW, 'glyphs', g + '.png')
    if not os.path.isfile(gp):
        gp = os.path.join(WWW, 'glyphs', 'apps.png')
    gl = Image.open(gp).convert('RGBA')
    return png(make_glyphs.compose(BASE, gl).resize((size, size), Image.LANCZOS))


class Handler(http.server.BaseHTTPRequestHandler):
    protocol_version = 'HTTP/1.1'

    def log_message(self, *a):
        pass

    def send(self, data, ctype='application/json', code=200):
        if isinstance(data, (dict, list)):
            data = json.dumps(data).encode()
        elif isinstance(data, str):
            data = data.encode()
        self.send_response(code)
        self.send_header('Content-Type', ctype)
        self.send_header('Content-Length', str(len(data)))
        self.send_header('Cache-Control', 'no-cache')
        self.end_headers()
        self.wfile.write(data)

    def do_POST(self):
        n = int(self.headers.get('Content-Length') or 0)
        body = self.rfile.read(n) if n else b''
        u = urlsplit(self.path)
        if u.path == '/api/settings':
            STATE['settings'].update(json.loads(body or b'{}'))
            return self.send(STATE['settings'])
        if u.path == '/api/log':
            print('ui:', body.decode(errors='replace'), flush=True)
            return self.send('ok', 'text/plain')
        if u.path == '/dev/vm':
            STATE['vm'] = body.decode()
            return self.send('ok', 'text/plain')
        self.send('not found', 'text/plain', 404)

    def do_GET(self):
        u = urlsplit(self.path)
        q = {k: v[0] for k, v in parse_qs(u.query).items()}
        p = u.path
        if p.startswith('/app/'):
            f = os.path.normpath(os.path.join(WWW, p[5:]))
            if not f.startswith(WWW) or not os.path.isfile(f):
                return self.send('not found', 'text/plain', 404)
            ext = os.path.splitext(f)[1]
            t = {'.html': 'text/html', '.js': 'application/javascript', '.css': 'text/css', '.png': 'image/png', '.ttf': 'font/ttf'}.get(ext, 'application/octet-stream')
            return self.send(open(f, 'rb').read(), t)
        routes = {'/api/home': home, '/api/status': status, '/api/notifs': notifs, '/api/theme': theme_json,
                  '/api/settings': lambda: STATE['settings'], '/api/quick': status,
                  '/api/themes': lambda: [{'id': 'crosswave', 'name': 'Crosswave', 'author': 'Grok', 'source': 'built-in',
                                           'preview': '/theme/file?id=crosswave&p=preview.jpg', 'previewType': 'image', 'accent': '#1AA7FF'}],
                  '/api/notifapps': lambda: [{'pkg': n['pkg'], 'label': n['app'], 'allowed': STATE['settings']['notifApps'].get(n['pkg'], True), 'social': True, 'updated': 1}
                                             for n in {x['pkg']: x for x in NOTIFS}.values()],
                  '/api/playlog': lambda: [{'id': 'app:' + a['pkg'], 'pkg': a['pkg'], 'cls': a['cls'], 'label': a['label'], 'time': a['fgTime'], 'count': 3, 'last': a['lastUsed']}
                                           for a in sorted(apps(), key=lambda a: -a['fgTime']) if a['fgTime']],
                  '/api/shots': lambda: [], '/api/shortcuts': lambda: [], '/dev/vm': lambda: STATE.get('vm', '')}
        if p in routes:
            r = routes[p]()
            return self.send(r if not isinstance(r, str) else r.encode(), 'application/json')
        if p == '/theme/file':
            f = os.path.normpath(os.path.join(THEMES, q.get('id', ''), q.get('p', '')))
            if not f.startswith(THEMES) or not os.path.isfile(f):
                return self.send('nf', 'text/plain', 404)
            ext = os.path.splitext(f)[1]
            t = {'.jpg': 'image/jpeg', '.webp': 'image/webp', '.png': 'image/png', '.wav': 'audio/wav', '.m4a': 'audio/mp4'}.get(ext, 'application/octet-stream')
            return self.send(open(f, 'rb').read(), t)
        if p == '/img/app':
            return self.send(app_icon(q.get('pkg', '')), 'image/png')
        if p == '/img/orb':
            return self.send(orb(q.get('k', 'glyph:apps'), int(q.get('s', 256))), 'image/png')
        if p == '/img/apporb':
            g = GLYPHS.get(q.get('pkg', ''), 'apps')
            return self.send(orb('glyph:' + g, int(q.get('s', 256))), 'image/png')
        self.send('not found', 'text/plain', 404)


class Server(socketserver.ThreadingMixIn, http.server.HTTPServer):
    daemon_threads = True
    allow_reuse_address = True


def main():
    port = int(sys.argv[1]) if len(sys.argv) > 1 and sys.argv[1].isdigit() else 8765
    STATE['settings'] = defaults()
    print('http://127.0.0.1:%d/app/index.html' % port, flush=True)
    Server(('127.0.0.1', port), Handler).serve_forever()


if __name__ == '__main__':
    main()
