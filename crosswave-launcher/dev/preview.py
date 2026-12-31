#!/usr/bin/env python3
"""Desktop preview of Crosswave's two pages with made-up data (no Thor needed).

  python3 dev/preview.py [port]

Serves app/assets/www at /app/ and fakes the device's /api, /img and /theme routes: sample apps, a few ROM
folders, songs, videos, photos, social notifications, and the built-in Crosswave theme (or CrossBar Classic).
Icons and orbs are drawn with Pillow the way the app draws them. dev/shoot.py drives it in headless Chrome.
"""
import io
import json
import os
import sys
import time
import http.server
import socketserver
from urllib.parse import urlsplit, parse_qs

from PIL import Image, ImageDraw, ImageFilter

import preview_tunes

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
WWW = os.path.join(ROOT, 'app', 'assets', 'www')
THEMES = os.path.join(ROOT, 'app', 'assets', 'themes')
# PREVIEW_THEME=/path/to/a/theme/folder previews another Cocoon-format theme instead of the built-in one.
THEME_DIR = os.path.abspath(os.environ.get('PREVIEW_THEME') or os.path.join(THEMES, 'crosswave'))
THEME_ID = os.path.basename(THEME_DIR)
sys.path.insert(0, os.path.join(ROOT, 'tools'))
sys.path.insert(0, os.path.join(ROOT, 'tools', 'lkd-gen'))
import make_glyphs  # noqa: E402
import lkd_gen  # noqa: E402

# A generated sample, not a Pioneer clip. The page plays it behind the menu when pioneerAnim is preview.
SAMPLE_LKD = lkd_gen.pack(lkd_gen.demo_frames(480, 270, 12))

SAMPLE = [
    ('com.android.chrome', 'Chrome', 'network'), ('com.google.android.youtube', 'YouTube', 'video'),
    ('com.google.android.videos', 'Google TV', 'video'), ('com.twitter.android', 'X', 'social'), ('com.discord', 'Discord', 'social'),
    ('com.reddit.frontpage', 'Reddit', 'social'), ('com.android.vending', 'Google Play Store', 'network'),
    ('com.spotify.music', 'Spotify', 'music'), ('com.google.android.apps.photos', 'Photos', 'photo'),
    ('com.android.settings', 'Settings', 'app'), ('pl.solidexplorer2', 'Solid Explorer', 'app'), ('com.termux', 'Termux', 'app'),
    ('com.example.companion', 'Companion', 'app'), ('com.android.deskclock', 'Clock', 'app'), ('com.google.android.calendar', 'Calendar', 'app'),
    ('com.example.racer', 'Sky Racer', 'game'), ('com.example.brawler', 'Pixel Brawler', 'game'), ('com.example.rpg', 'Moon Quest', 'game'),
    ('com.example.puzzle', 'Block Garden', 'game'),
    ('org.ppsspp.ppsspp', 'PPSSPP', 'emulator'), ('me.magnum.melonds', 'melonDS', 'emulator'), ('org.azahar_emu.azahar', 'Azahar', 'emulator'),
    ('xyz.aethersx2.android', 'NetherSX2', 'emulator'), ('com.retroarch.aarch64', 'RetroArch', 'emulator'),
]
GLYPHS = {'com.android.settings': 'settings', 'com.android.chrome': 'web', 'com.google.android.youtube': 'media',
          'com.twitter.android': 'social', 'com.discord': 'chat', 'org.ppsspp.ppsspp': 'ppsspp', 'me.magnum.melonds': 'melonds',
          'org.azahar_emu.azahar': 'azahar', 'com.retroarch.aarch64': 'retroarch', 'com.example.companion': 'flame',
          'com.android.vending': 'store', 'com.termux': 'terminal', 'pl.solidexplorer2': 'files', 'com.android.deskclock': 'clock'}
MONO = ('com.google.android.youtube', 'com.android.chrome')
COLORS = [(232, 67, 60), (60, 140, 232), (40, 180, 120), (240, 180, 40), (150, 90, 220), (30, 30, 30), (230, 120, 40), (240, 240, 240)]
STATE = {'settings': None}


def defaults():
    return {'theme': 'crosswave', 'themeIcons': True, 'themedIcons': False, 'themeSounds': True, 'themeMusic': True, 'themeMusicVol': 1.0,
            'stickLights': 'theme', 'banners': True, 'notifApps': {}, 'catApps': {}, 'hidden': [], 'bgMode': 'theme', 'themeAnim': True,
            'themeWallSet': '', 'themeLive': 'off', 'pioneerAnim': 'preview', 'pioneerSpeed': 1, 'pioneerDim': 1,
            'pioneerScale': 'stretch', 'pioneerSpan': False, 'themeWave': False, 'waveColor': 'auto',
            'waveOverlay': True, 'rotateSec': 15, 'heroArt': True, 'sounds': True, 'soundVol': 0.6, 'clock24': False, 'showDate': True,
            'downloadArt': True, 'onlineGameInfo': True, 'musicDuringGames': False, 'musicAllFolders': False, 'organizeEpisodes': True,
            'customBg': '', 'romRoot': '/storage/emulated/0/Roms', 'userName': 'Player', 'players': {}, 'perfPreset': 'smooth60', 'devMode': False}


def rgba(v):
    v = v.lstrip('#')
    a = 255
    if len(v) == 8:
        a, v = int(v[:2], 16), v[2:]
    return 'rgba(%d,%d,%d,%.3f)' % (int(v[0:2], 16), int(v[2:4], 16), int(v[4:6], 16), a / 255)


def theme_json():
    if STATE['settings']['theme'] == 'classic':
        cs = {'accent_gradient_start': '#2F6BFF', 'accent_gradient_end': '#7AA2FF'}
        return {'id': 'classic', 'name': 'CrossBar Classic', 'classic': True, 'stamp': 1, 'builtIn': True, 'colors': {k: rgba(v) for k, v in cs.items()},
                'settings': {}, 'wall': {}, 'sounds': {}, 'music': [], 'lights': ['#2F6BFF', '#7AA2FF']}
    t = json.load(open(os.path.join(THEME_DIR, 'theme.json')))
    url = lambda rel: '/theme/file?id=' + THEME_ID + '&p=' + rel + '&v=1'
    find = lambda base: next((base + e for e in ('.webp', '.png', '.jpg') if os.path.isfile(os.path.join(THEME_DIR, base + e))), None)
    wall = lambda name: next(('wallpapers/' + name + e for e in ('.jpg', '.png', '.webp', '.mp4') if os.path.isfile(os.path.join(THEME_DIR, 'wallpapers', name + e))), None)
    main, ext = wall(t.get('wallpaper_main', 'main')), wall(t.get('wallpaper_external', 'external'))
    out = {'id': THEME_ID, 'name': t['name'], 'author': t['author'], 'mode': 'OLED', 'stamp': 1, 'builtIn': True, 'classic': False,
           'colors': {k: rgba(v) for k, v in t['color_scheme'].items()}, 'settings': t['settings'],
           'wall': {'main': url(main), 'mainType': 'video' if main.endswith('.mp4') else 'image',
                    'external': url(ext), 'externalType': 'video' if ext.endswith('.mp4') else 'image'},
           'folderArt': {}, 'heroes': {}, 'icons': {}, 'smart': {}, 'overlays': {}, 'sounds': {}, 'music': [],
           'fonts': [dict({'url': url(f['file'])}, **({'range': f['unicode_range']} if f.get('unicode_range') else {}),
                          **({'weight': f['weight']} if f.get('weight') else {})) for f in t.get('fonts', [])],
           'musicVolume': 0.32, 'sfxVolume': 0.55, 'lights': ['#1AA7FF', '#7CDBFF']}
    for f in ('game', 'joiplay', 'music', 'photos', 'retroarch', 'settings', 'video', 'web'):
        a, h = find('folder_art/' + f), find('folder_art/' + f + '-hero')
        if a: out['folderArt'][f] = url(a)
        if h: out['heroes'][f] = url(h)
    sounds = os.path.join(THEME_DIR, 'sounds')
    for s in (os.listdir(sounds) if os.path.isdir(sounds) else []):
        out['sounds'][os.path.splitext(s)[0]] = url('sounds/' + s)
    # Like Themes.categoryWalls, wallSets and liveWalls: <dir>/<key>/ pictures, swappable sets, live wallpapers, and the
    # theme's own moving light.
    def walls(top):
        o = {}
        for key in ('settings', 'photo', 'music', 'video', 'tv', 'game', 'apps', 'network', 'friends', 'psp', 'nds', 'n3ds', 'ps2',
                    'switch', 'retroarch', 'rpgmaker', 'android', 'all'):
            d = os.path.join(THEME_DIR, top, key)
            files = sorted(f for f in (os.listdir(d) if os.path.isdir(d) else []) if f.lower().endswith(('.jpg', '.jpeg', '.png', '.webp')))
            if files:
                o[key] = [url('%s/%s/%s' % (top, key, f)) for f in files]
        return o
    out['walls'] = walls('wallpapers')
    out['wallSets'] = [{'id': s['id'], 'name': s.get('name', s['id']), 'walls': walls(s.get('dir', 'wallpapers'))}
                       for s in t.get('wallpaper_sets', []) if s.get('id')]
    out['lives'] = [{'id': l['id'], 'name': l.get('name', l['id']), 'url': url(l['file'])} for l in t.get('live_wallpapers', [])
                    if l.get('id') and os.path.isfile(os.path.join(THEME_DIR, l.get('file', '')))]
    out['wave'] = t.get('wave', '')
    return out


def themes():
    return [{'id': 'crosswave', 'name': 'Crosswave', 'author': 'Grok', 'description': 'Glass orbs on a cyan wave.', 'source': 'built-in',
             'preview': '/theme/file?id=crosswave&p=preview.jpg&v=1', 'previewType': 'image'},
            {'id': 'classic', 'name': 'CrossBar Classic', 'author': 'Crosswave', 'description': "CrossBar's own look.", 'source': 'built-in', 'preview': ''}]


def apps():
    now = int(time.time() * 1000)
    out = []
    for i, (p, l, k) in enumerate(sorted(SAMPLE, key=lambda x: x[1].lower())):
        out.append({'pkg': p, 'cls': p + '.Main', 'label': l, 'kind': k, 'system': p.startswith('com.android'), 'updated': 1700000000000 + i,
                    'mono': p in MONO, 'glyph': GLYPHS.get(p, ''),
                    'lastUsed': now - i * 3600_000, 'fgTime': (30 - i) * 600_000 if k == 'game' else 0})
    return out


GAMES = [('psp', 'Homebrew Racer'), ('psp', 'Demo Disc'), ('nds', 'Puzzle Garden DS'), ('n3ds', 'Sample Adventure 3D'), ('ps2', 'Test Drive Demo')]
PLATS = [('psp', 'PlayStation Portable', 'PSP', 'psp', '#3a6df0', 'PPSSPP', 'org.ppsspp.ppsspp'),
         ('ps2', 'PlayStation 2', 'PS2', 'ps2', '#2f4fd8', 'NetherSX2', 'xyz.aethersx2.android'),
         ('nds', 'Nintendo DS', 'DS', 'nds', '#c94a4a', 'melonDS', 'me.magnum.melonds'),
         ('n3ds', 'Nintendo 3DS', '3DS', 'n3ds', '#d0503c', 'Azahar', 'org.azahar_emu.azahar'),
         ('retroarch', 'RetroArch', 'RetroArch', 'retroarch', '#6b6b6b', 'RetroArch', 'com.retroarch.aarch64')]


def home():
    s = STATE['settings']
    now = int(time.time() * 1000)
    return {'settings': s, 'apps': apps(),
            'platforms': [{'id': i, 'name': n, 'short': sh, 'glyph': g, 'accent': ac, 'emulator': e, 'emulatorPkg': pk, 'appPkg': pk,
                           'players': [{'key': pk, 'name': e}]} for i, n, sh, g, ac, e, pk in PLATS],
            'games': [{'id': 'g%d' % i, 'platform': p, 'title': t, 'file': t + '.iso', 'size': 700_000_000, 'art': {}} for i, (p, t) in enumerate(GAMES)],
            'history': {'game:g0': {'last': now - 7200_000, 'count': 4, 'time': 1260000}},
            'googleTv': [], 'shortcuts': {}, 'media': {'music': 3, 'videos': 2, 'photos': 4}, 'wallpapers': {'custom': []},
            'theme': theme_json(),
            'perms': {'media': True, 'allFiles': True, 'listener': True, 'romTree': True, 'home': False, 'shortcuts': False, 'usage': True,
                      'bottomScreen': True, 'shizuku': 'running', 'canWrite': False},
            'device': {'model': 'AYN Thor', 'android': '13', 'version': '1.0.preview', 'dualScreen': True, 'joystickLights': True, 'thorSettings': True}}


NOTIFS = [
    {'key': 'n1', 'pkg': 'com.twitter.android', 'app': 'X', 'title': 'Grok', 'text': 'Your post is getting attention: 120 likes', 'social': True},
    {'key': 'n2', 'pkg': 'com.discord', 'app': 'Discord', 'title': '#handhelds', 'text': 'Who is up for a match tonight?', 'social': True,
     'actions': [{'i': 0, 'title': 'Mark as read'}]},
    {'key': 'n3', 'pkg': 'com.google.android.youtube', 'app': 'YouTube', 'title': 'New video from a channel you follow', 'text': 'Dual-screen handhelds, one year later', 'social': True},
    {'key': 'n4', 'pkg': 'com.example.companion', 'app': 'Companion', 'title': 'An update is installed', 'text': 'Sky Racer 1.2 is ready'},
]


def notif_list():
    now = int(time.time() * 1000)
    allowed = lambda p: STATE['settings']['notifApps'].get(p, True)
    return [dict(n, time=now - i * 900_000, clearable=True, active=True, actions=n.get('actions', []), category='')
            for i, n in enumerate(NOTIFS) if allowed(n['pkg'])]


def quick():
    s = STATE['settings']
    return {'wifi': True, 'wifiConnected': True, 'online': True, 'wifiLevel': 3, 'wifiMax': 4, 'bt': False, 'shizuku': 'running', 'dnd': False,
            'canWrite': False, 'brightness': 0.62, 'autoBrightness': False, 'volume': 0.27, 'lights': s['stickLights'], 'lightsSupported': True,
            'music': s['themeMusic'], 'screenMode': 'dual', 'listener': True, 'thor': True}


def status():
    return {'battery': 88, 'charging': True, 'wifi': True, 'online': True, 'wifiLevel': 3, 'wifiMax': 4, 'friends': 2,
            'notifs': len(notif_list()),
            'np': {'local': {'active': False}, 'external': {'active': True, 'pkg': 'com.spotify.music', 'app': 'Spotify', 'title': 'Night Drive',
                                                            'artist': 'Sample Artist', 'playing': True, 'position': 61000, 'duration': 214000}}}


def social():
    return {'steam': {'configured': False}, 'discord': {'configured': False}, 'youtube': {'configured': False, 'videos': []},
            'notifications': [n for n in notif_list() if n.get('social')], 'listener': True, 'updated': int(time.time() * 1000)}


_cache = {}


def png(img):
    b = io.BytesIO()
    img.save(b, 'PNG')
    return b.getvalue()


def jpg(img):
    b = io.BytesIO()
    img.convert('RGB').save(b, 'JPEG', quality=85)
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
    d.text((88, 86), label[:1], fill=fg)
    _cache[pkg] = png(im)
    return _cache[pkg]


def flat_icon(pkg):
    """AppsRepo.flatIcon: the monochrome icon in white with a dark edge, or the usual icon."""
    if pkg not in MONO:
        return app_icon(pkg)
    ink = Image.open(os.path.join(WWW, 'glyphs', GLYPHS[pkg] + '.png')).getchannel('A')
    ink = ink.crop(ink.getbbox())
    ink.thumbnail((184, 184), Image.LANCZOS)
    mask = Image.new('L', (256, 256))
    mask.paste(ink, ((256 - ink.width) // 2, (256 - ink.height) // 2))
    im = Image.new('RGBA', mask.size, (7, 6, 5, 0))
    im.putalpha(mask.filter(ImageFilter.MaxFilter(23)).point(lambda a: a * 84 // 100))
    im.paste((255, 255, 255, 255), mask=mask)
    return png(im)


def thumb(i, w, h):
    c = COLORS[i % len(COLORS)]
    im = Image.new('RGB', (w, h), c)
    d = ImageDraw.Draw(im)
    for k in range(0, w, 40):
        d.line([(k, 0), (k - h, h)], fill=tuple(min(255, x + 30) for x in c), width=14)
    return jpg(im)


BASE = None


def stand_out(im):
    """Themes.standOut: a thin outline around art that is dark or light all over."""
    px = im.resize((64, 64)).tobytes()
    lum = [sum(k * (v / 255) ** 2.2 for k, v in zip((.2126, .7152, .0722), px[i:i + 3])) for i in range(0, len(px), 4) if px[i + 3] >= 160]
    light, dark = sum(v > .1 for v in lum), sum(v < .3 for v in lum)
    if min(light, dark) > len(lum) // 16:
        return im
    line, out, r = Image.new('RGBA', im.size, (244, 241, 255) if light < dark else (0, 0, 0)), Image.new('RGBA', im.size), im.width // 64
    line.putalpha(im.getchannel('A'))
    for x, y in ((r, 0), (-r, 0), (0, r), (0, -r), (r, r), (-r, r), (r, -r), (-r, -r)):
        out.alpha_composite(line, (max(x, 0), max(y, 0)), (max(-x, 0), max(-y, 0)))
    out.alpha_composite(im)
    return out


def orb(key, size, edged=False):
    global BASE
    if BASE is None:
        BASE = Image.open(os.path.join(THEME_DIR, 'orb.png')).convert('RGBA')
    if key == 'base':
        return png(BASE.resize((size, size), Image.LANCZOS))
    kind, _, name = key.partition(':')
    rel = {'folder': ['folder_art/' + name, 'icons/' + name], 'plat': ['smart_folders/by_platform/%s/icon' % name],
           'smart': ['smart_folders/%s/icon' % name], 'glyph': ['icons/' + name, 'folder_art/' + name]}.get(kind, [])
    for r in rel:
        for e in ('.webp', '.png'):
            f = os.path.join(THEME_DIR, r + e)
            if os.path.isfile(f):
                im = Image.open(f).convert('RGBA').resize((size, size), Image.LANCZOS)
                return png(stand_out(im) if edged else im)
    g = {'plat': {'switch': 'switch', 'psx': 'disc', 'gba': 'ppsspp', 'gb': 'ppsspp', 'gbc': 'ppsspp'}.get(name, 'game'), 'smart': 'retroarch'}.get(kind, name)
    gp = os.path.join(WWW, 'glyphs', g + '.png')
    if not os.path.isfile(gp):
        gp = os.path.join(WWW, 'glyphs', 'apps.png')
    return png(make_glyphs.compose(BASE, Image.open(gp).convert('RGBA')).resize((size, size), Image.LANCZOS))


class Handler(http.server.BaseHTTPRequestHandler):
    protocol_version = 'HTTP/1.1'
    vm = '{}'

    def log_message(self, *a):
        pass

    def send(self, data, ctype='application/json', code=200):
        if not isinstance(data, (bytes, bytearray)):
            data = json.dumps(data).encode()
        self.send_response(code)
        self.send_header('Content-Type', ctype)
        self.send_header('Content-Length', str(len(data)))
        self.send_header('Cache-Control', 'no-cache')
        self.end_headers()
        self.wfile.write(data)

    def do_POST(self):
        p = urlsplit(self.path).path
        body = self.rfile.read(int(self.headers.get('Content-Length') or 0)).decode('utf-8', 'replace')
        if p == '/api/settings':
            STATE['settings'].update(json.loads(body or '{}'))
            return self.send(STATE['settings'])
        if p == '/dev/vm':
            Handler.vm = body
            return self.send({'ok': True})
        if p == '/api/log':
            print('page:', body[:300])
            return self.send(b'ok', 'text/plain')
        if p.startswith('/api/tunes'):
            return self.send(preview_tunes.post(p[len('/api/tunes'):], json.loads(body or '{}')))
        self.send({'error': 'not found'}, code=404)

    def do_GET(self):
        u = urlsplit(self.path)
        p, q = u.path, {k: v[0] for k, v in parse_qs(u.query).items()}
        if p.startswith('/app/'):
            f = os.path.normpath(os.path.join(WWW, p[5:]))
            if not f.startswith(WWW) or not os.path.isfile(f):
                return self.send(b'', 'text/plain', 404)
            ext = os.path.splitext(f)[1]
            types = {'.html': 'text/html; charset=utf-8', '.js': 'application/javascript', '.css': 'text/css', '.png': 'image/png',
                     '.jpg': 'image/jpeg', '.webp': 'image/webp', '.json': 'application/json', '.woff2': 'font/woff2', '.svg': 'image/svg+xml'}
            return self.send(open(f, 'rb').read(), types.get(ext, 'application/octet-stream'))
        if p.startswith('/api/tunes'):
            return self.send(preview_tunes.get(p[len('/api/tunes'):], q))
        routes = {
            '/api/home': home, '/api/status': status, '/api/theme': theme_json, '/api/themes': themes, '/api/quick': quick,
            '/api/social': social, '/api/notifs': lambda: {'list': notif_list(), 'feed': [n for n in notif_list() if n.get('social')], 'granted': True},
            '/api/notifapps': lambda: [{'pkg': pk, 'label': l, 'allowed': STATE['settings']['notifApps'].get(pk, True), 'social': k == 'social' or pk == 'com.google.android.youtube', 'updated': 1}
                                       for pk, l, k in SAMPLE if k in ('social', 'video', 'music', 'network')],
            '/api/music': lambda: [{'id': i, 'title': t, 'artist': 'Sample Artist', 'album': 'Samples', 'duration': 200000} for i, t in enumerate(['Night Drive', 'Glass Hour', 'Wave Drift'])],
            '/api/videos': lambda: [{'id': 1, 'title': 'Sample Show - S01E01', 'path': 'Movies/Sample Show/Season 1/', 'duration': 1300000, 'size': 1}, {'id': 2, 'title': 'Trip', 'path': 'Movies/', 'duration': 60000, 'size': 1}],
            '/api/photos': lambda: [{'id': i, 'title': 'Screenshot %d' % i, 'folder': 'Screenshots', 'added': int(time.time()) - i * 86400} for i in range(4)],
            '/api/playlog': lambda: [{'id': 'app:com.example.racer', 'pkg': 'com.example.racer', 'label': 'Sky Racer', 'kind': 'game', 'time': 18_000_000, 'count': 12, 'last': 0},
                                     {'id': 'game:g0', 'game': 'g0', 'label': 'Homebrew Racer', 'kind': 'rom', 'time': 1_260_000, 'count': 4, 'last': 0}],
            '/api/shots': lambda: [{'app': 'Sky Racer', 'pkg': 'com.example.racer', 'count': 2, 'latest': int(time.time() * 1000) - 3600_000,
                                    'items': [{'id': 0, 'time': int(time.time() * 1000) - 3600_000, 'w': 1920, 'h': 1080}, {'id': 1, 'time': int(time.time() * 1000) - 7200_000, 'w': 1920, 'h': 1080}]}],
            '/api/nowplaying': lambda: status()['np'], '/api/queue': lambda: {'ids': [], 'index': 0}, '/api/googletv': lambda: [],
            '/api/appfeed': lambda: {'pkg': q.get('pkg', ''), 'sections': []}, '/api/gameinfo': lambda: {}, '/api/sysinfo': lambda: {},
            '/api/settings': lambda: STATE['settings'], '/api/rescan': lambda: [],
        }
        if p in routes:
            return self.send(routes[p]())
        if p == '/dev/vm':
            return self.send(Handler.vm.encode())
        if p == '/lkd/preview.lkd':
            return self.send(SAMPLE_LKD, 'application/octet-stream')
        if p == '/api/lkd':
            return self.send([{'id': 'preview', 'name': 'Preview'}])
        if p == '/theme/file':
            f = os.path.normpath(os.path.join(THEME_DIR, q.get('p', '')))
            if not f.startswith(THEME_DIR + os.sep) or not os.path.isfile(f):
                return self.send(b'', 'text/plain', 404)
            types = {'.png': 'image/png', '.jpg': 'image/jpeg', '.webp': 'image/webp', '.wav': 'audio/wav', '.m4a': 'audio/mp4',
                     '.ttf': 'font/ttf', '.otf': 'font/otf', '.woff2': 'font/woff2'}
            return self.send(open(f, 'rb').read(), types.get(os.path.splitext(f)[1], 'application/octet-stream'))
        if p == '/img/app':
            return self.send((flat_icon if q.get('m') else app_icon)(q.get('pkg', '')), 'image/png')
        if p == '/img/orb':
            return self.send(orb(q.get('k', 'glyph:apps'), int(q.get('s', '256')), q.get('e') == '1'), 'image/png')
        if p == '/img/apporb':
            g = GLYPHS.get(q.get('pkg', ''))
            return self.send(orb('glyph:' + g, int(q.get('s', '256'))) if g else app_icon(q.get('pkg', '')), 'image/png')
        if p in ('/img/thumb', '/img/shot', '/img/file'):
            s = int(q.get('s', q.get('w', '320')))
            return self.send(thumb(int(q.get('id', '0') or 0), s, s * 9 // 16), 'image/jpeg')
        if p in ('/img/np', '/img/notif'):
            return self.send(app_icon('com.spotify.music' if p == '/img/np' else 'com.twitter.android'), 'image/png')
        self.send({'error': 'not found'}, code=404)


class Server(socketserver.ThreadingMixIn, http.server.HTTPServer):
    daemon_threads = True
    allow_reuse_address = True


def main():
    port = int(sys.argv[1]) if len(sys.argv) > 1 and sys.argv[1].isdigit() else 8765
    STATE['settings'] = defaults()
    print('preview on http://127.0.0.1:%d/app/index.html (bottom: /app/bottom.html)' % port, flush=True)
    Server(('127.0.0.1', port), Handler).serve_forever()


if __name__ == '__main__':
    main()
