#!/usr/bin/env python3
"""Copies a theme in Cocoon's format into the APK's built-in themes, in smaller formats.

  python3 tools/import_theme.py SRC_DIR ID

SRC_DIR is a Cocoon theme folder (theme.json, wallpapers/, folder_art/, icons/, smart_folders/,
icon_overlays/, sounds/, music/). Pictures with transparency become WebP, opaque ones JPEG,
and music becomes AAC (.m4a, through macOS afconvert). Crosswave reads both these and Cocoon's
original names, so a theme folder copied straight from Cocoon works the same.
"""
import json
import os
import shutil
import subprocess
import sys

from PIL import Image

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)


def opaque(im):
    if im.mode != 'RGBA':
        return True
    return im.getchannel('A').getextrema()[0] >= 250


def picture(src, dst_base, force_jpeg=False):
    im = Image.open(src)
    im.load()
    if force_jpeg or opaque(im.convert('RGBA')):
        rgb = Image.new('RGB', im.size, (0, 0, 0))
        rgba = im.convert('RGBA')
        rgb.paste(rgba, mask=rgba.getchannel('A'))
        rgb.save(dst_base + '.jpg', quality=93, optimize=True, progressive=True)
        return os.path.basename(dst_base) + '.jpg'
    im.convert('RGBA').save(dst_base + '.webp', quality=94, method=6)
    return os.path.basename(dst_base) + '.webp'


def main():
    if len(sys.argv) != 3:
        sys.exit(__doc__)
    src, tid = sys.argv[1], sys.argv[2]
    dst = os.path.join(ROOT, 'app', 'assets', 'themes', tid)
    keep = {'orb.png'}
    os.makedirs(dst, exist_ok=True)
    for name in os.listdir(dst):
        if name in keep:
            continue
        p = os.path.join(dst, name)
        shutil.rmtree(p) if os.path.isdir(p) else os.remove(p)
    tracks = []
    for dirpath, _, files in os.walk(src):
        rel = os.path.relpath(dirpath, src)
        for f in sorted(files):
            if f.startswith('.'):
                continue
            s = os.path.join(dirpath, f)
            out_dir = os.path.join(dst, rel) if rel != '.' else dst
            os.makedirs(out_dir, exist_ok=True)
            base, ext = os.path.splitext(f)
            ext = ext.lower()
            if rel.startswith('smart_folders') and base == 'logo':
                continue  # Crosswave's logos are copies of the icons
            if ext in ('.png', '.jpg', '.jpeg', '.webp'):
                hero = base.endswith('-hero') or base == 'hero' or rel == 'wallpapers' or base == 'preview'
                picture(s, os.path.join(out_dir, base), force_jpeg=hero and rel != 'icon_overlays')
            elif ext in ('.wav', '.mp3', '.ogg', '.m4a') and rel == 'music':
                out = os.path.join(out_dir, base + '.m4a')
                if ext == '.m4a':
                    shutil.copyfile(s, out)
                else:
                    # AAC's top bitrate depends on the channels and sample rate (Crosswave's tracks are 22 kHz mono).
                    for rate in ('160000', '128000', '96000', '64000'):
                        r = subprocess.run(['afconvert', '-f', 'm4af', '-d', 'aac', '-b', rate, s, out], capture_output=True)
                        if r.returncode == 0:
                            break
                    else:
                        sys.exit('afconvert could not encode ' + s)
                tracks.append('music/' + base + '.m4a')
            elif ext == '.json' and f == 'theme.json':
                continue
            else:
                shutil.copyfile(s, os.path.join(out_dir, f))
    with open(os.path.join(src, 'theme.json'), encoding='utf-8') as fh:
        t = json.load(fh)
    if tracks:
        order = [os.path.splitext(os.path.basename(x))[0] for x in t.get('music_playlist', '').split('||') if x]
        tracks.sort(key=lambda x: order.index(os.path.splitext(os.path.basename(x))[0])
                    if os.path.splitext(os.path.basename(x))[0] in order else 99)
        t['music_playlist'] = '||'.join(tracks)
    with open(os.path.join(dst, 'theme.json'), 'w', encoding='utf-8') as fh:
        json.dump(t, fh, indent=2)
        fh.write('\n')
    total = sum(os.path.getsize(os.path.join(d, f)) for d, _, fs in os.walk(dst) for f in fs)
    print('%s: %.1f MB' % (dst, total / 1e6))


if __name__ == '__main__':
    main()
