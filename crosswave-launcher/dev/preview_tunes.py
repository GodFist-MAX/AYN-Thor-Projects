"""Made-up answers for the Music section in dev/preview.py: /api/tunes as Tunes.java gives them.

Everything can be tried: name a song, pair the extension, sign out, delete the YouTube settings. It starts over with
the next run.
"""
import time

NOW = int(time.time() * 1000)
DAY = 86_400_000
WORDS = ['Night', 'Glass', 'Wave', 'Paper', 'Copper', 'Velvet', 'Harbor', 'Static']


def item(n, title='', artist='', category='unknown', kind='video', caption=''):
    number = 7_400_000_000_000_000_000 + n
    return {'key': '%s:%d' % (kind, number), 'kind': kind, 'url': 'https://www.tiktokv.com/share/video/%d/' % number, 'author': None,
            'likedAt': NOW - n * DAY, 'favoritedAt': 0, 'sharedAt': 0, 'title': title, 'artist': artist, 'identifiedBy': 'user' if title else None,
            'caption': caption, 'hashtags': [], 'isAi': None, 'category': category, 'categoryChosen': category != 'unknown',
            'musicUrl': 'https://music.youtube.com/search?q=' + title}


def track(n, source='youtube'):
    title = '%s %s' % (WORDS[n % 8], WORDS[(n * 3 + 1) % 8])
    return {'id': '%s-%d' % (source, n), 'title': title, 'artist': 'Sample Artist', 'album': 'Samples', 'durationMs': 180_000 + n * 7_000, 'isrc': None,
            'artworkUrl': None, 'source': source, 'uri': None, 'youtubeVideoId': 'sample%05d' % n if source == 'youtube' else None,
            'channel': 'Sample Channel', 'embeddable': n % 5 != 4}


def page(playlists=(), tracks=(), more=None):
    return {'playlists': list(playlists), 'tracks': list(tracks), 'nextPageToken': more}


ITEMS = [item(n, caption='A made-up caption' if n % 4 == 3 else '') for n in range(1, 25)] + [
    item(31, 'Night Drive', 'Sample Artist', 'song'), item(32, 'Paper Comet', 'Sample Artist', 'dance'), item(33, kind='sound')]
YOUTUBE = {}
EXTENSION = {'packageName': 'com.example.extension', 'label': 'Sample Extension', 'authority': 'com.example.extension.music',
             'fingerprint': ':'.join('%02X' % (i * 7) for i in range(32)), 'state': 'available'}
LISTS = {'all': lambda i: True, 'waiting': lambda i: not i['title'], 'songs': lambda i: i['title'], 'sounds': lambda i: i['kind'] == 'sound',
         'dance': lambda i: i['category'] == 'dance', 'ai_dance': lambda i: i['category'] == 'ai_dance'}


def youtube(state, **more):
    YOUTUBE.update({'state': state, 'keyHint': None if state == 'not_configured' else 'demo', 'clientId': None,
                    'account': 'listener@example.com' if state == 'ready' else None}, **more)


youtube('ready', searchesUsed=2, searchesLeft=98, searchesResetAt=NOW + DAY, packageName='dev.crosswave.launcher',
        sha1=':'.join('%02X' % (i * 11) for i in range(20)), terms='https://www.youtube.com/t/terms',
        privacy='https://policies.google.com/privacy', permissions='https://security.google.com/settings/security/permissions')


def get(path, q):
    if path == '':
        return {'counts': {k: len([i for i in ITEMS if f(i)]) for k, f in LISTS.items()}, 'youtube': YOUTUBE, 'extensions': [EXTENSION], 'job': {}}
    if path == '/items':
        some = [i for i in ITEMS if LISTS[q['list']](i)]
        return {'total': len(some), 'items': some[:int(q['limit'])]}
    if path == '/radio':
        works = YOUTUBE['state'] != 'not_configured'
        return {'youtube': works, 'songs': [{'key': i['title'].lower(), 'title': i['title'], 'artist': i['artist'], 'likes': 1, 'musicUrl': i['musicUrl'],
                                             'here': i['title'] == 'Night Drive', 'track': dict(track(0), id=0, title=i['title'])} for i in ITEMS if i['title']]}
    if path == '/yt/search':
        return {'videos': [track(n) for n in range(25)]}
    if path == '/ext/info':
        return {'v': 1, 'name': 'Sample', 'capabilities': ['library', 'playlist', 'identify']}
    if path in ('/yt/playlists', '/ext/library') and q.get('section', 'playlists') == 'playlists':
        return page([{'id': 'p%d' % n, 'title': 'Sample Playlist %d' % (n + 1), 'trackCount': 60, 'artworkUrl': None} for n in range(12)])
    if path in ('/yt/liked', '/yt/playlist', '/ext/library', '/ext/playlist'):
        first = int(q.get('page', 0))
        return page(tracks=[track(n, 'youtube' if path.startswith('/yt') else 'local') for n in range(first, first + 30)], more=None if first else '30')
    return {}


def post(path, b):
    if path == '/item':
        i = next(x for x in ITEMS if x['key'] == b['key'])
        if b.get('remove'):
            ITEMS.remove(i)
        i.update({k: b[k] for k in ('title', 'artist') if k in b})
        if 'category' in b:
            i.update(category=b['category'] or 'unknown', categoryChosen=bool(b['category']))
    elif path == '/forget':
        ITEMS.clear()
    elif path == '/yt':
        youtube('not_configured' if b.get('clear') else 'signed_out')
    elif path in ('/yt/signin', '/yt/signout'):
        youtube('ready' if path == '/yt/signin' else 'signed_out')
    elif path == '/ext':
        EXTENSION['state'] = {'pair': 'waiting', 'check': 'paired', 'revoke': 'available'}.get(b['do'], EXTENSION['state'])
    return {'ok': True}
