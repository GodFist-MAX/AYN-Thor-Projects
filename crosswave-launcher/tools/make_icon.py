#!/usr/bin/env python3
"""Draws Crosswave's launcher icon: the built-in orb with a white wave, at each mipmap density."""
import math
import os

from PIL import Image, ImageDraw, ImageFilter

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
ORB = os.path.join(ROOT, 'app', 'assets', 'themes', 'crosswave', 'orb.png')
SIZES = {'mdpi': 48, 'hdpi': 72, 'xhdpi': 96, 'xxhdpi': 144, 'xxxhdpi': 192}


def main():
    orb = Image.open(ORB).convert('RGBA')
    ss = 4
    n = 512 * ss
    mask = Image.new('L', (n, n), 0)
    d = ImageDraw.Draw(mask)
    for k, (amp, y0, w) in enumerate(((44, 236, 30), (30, 300, 18))):
        # Stamped circles give a smooth round stroke; PIL's joints break up on short segments.
        r = w * ss / 2
        for i in range(0, 1201):
            x = (150 + i * (212 / 1200)) * ss
            y = (y0 + amp * math.sin((i / 1200) * 2 * math.pi + k * 0.9)) * ss
            d.ellipse([x - r, y - r, x + r, y + r], fill=255)
    mask = mask.resize((512, 512), Image.LANCZOS)
    out = orb.copy()
    shadow = Image.new('RGBA', out.size, (6, 18, 60, 0))
    shadow.putalpha(mask.filter(ImageFilter.GaussianBlur(5)).point(lambda v: int(v * 0.38)))
    out.alpha_composite(shadow, (0, 3))
    white = Image.new('RGBA', out.size, (255, 255, 255, 0))
    white.putalpha(mask)
    out.alpha_composite(white)
    box = out.getbbox()
    out = out.crop(box)
    for name, s in SIZES.items():
        d = os.path.join(ROOT, 'app', 'res', 'mipmap-' + name)
        os.makedirs(d, exist_ok=True)
        out.resize((s, s), Image.LANCZOS).save(os.path.join(d, 'ic_launcher.png'), optimize=True)
    out.resize((512, 512), Image.LANCZOS).save('/tmp/cw/ref/launcher-icon.png')
    print('icons written')


if __name__ == '__main__':
    main()
