#!/usr/bin/env python3
"""Builds Crosswave's icon pieces.

  python3 tools/make_glyphs.py THEME_DIR [--sheet OUT.png]

THEME_DIR is the Crosswave theme in Cocoon's format (icons/*.png are its 12 glass orbs).
Writes:
  app/assets/www/glyphs/<name>.png        white symbols, 512 px, alpha = shape
  app/assets/www/glyphs/cover/<name>.png  each of the 12 Crosswave symbols grown by its glow,
                                          used on the device to lift an empty orb from any
                                          theme that ships Crosswave-style icons
  app/assets/themes/crosswave/orb.png     Crosswave's orb with no symbol on it

The 12 original symbols (tools/src/glyphs) were lifted from Crosswave's icons; the rest are
drawn here on a 24-unit grid in the same weight.
"""
import math
import os
import sys

import numpy as np
from PIL import Image, ImageDraw, ImageFilter
from scipy.ndimage import gaussian_filter, maximum_filter

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)
OUT = os.path.join(ROOT, 'app', 'assets', 'www', 'glyphs')
ORIGINAL = ['azahar', 'game', 'joiplay', 'melonds', 'music', 'nethersx2', 'photos', 'ppsspp',
            'retroarch', 'settings', 'video', 'web']

SS = 4
N = 512 * SS
UNIT = 11 * SS  # pixels per grid unit; 20 units span about 220 px, like Crosswave's symbols


def p(u, v):
    return (N / 2 + (u - 12) * UNIT, N / 2 + (v - 12) * UNIT)


class G:
    def __init__(self):
        self.im = Image.new('L', (N, N), 0)
        self.d = ImageDraw.Draw(self.im)

    def rrect(self, x0, y0, x1, y1, r=0, on=True):
        a, b = p(x0, y0), p(x1, y1)
        self.d.rounded_rectangle([a, b], radius=r * UNIT, fill=255 if on else 0)

    def circle(self, cx, cy, r, on=True):
        a, b = p(cx - r, cy - r), p(cx + r, cy + r)
        self.d.ellipse([a, b], fill=255 if on else 0)

    def ring(self, cx, cy, r, w, on=True):
        self.circle(cx, cy, r + w / 2, on)
        self.circle(cx, cy, r - w / 2, not on)

    def poly(self, pts, on=True):
        self.d.polygon([p(*q) for q in pts], fill=255 if on else 0)

    def line(self, pts, w, on=True):
        q = [p(*x) for x in pts]
        self.d.line(q, fill=255 if on else 0, width=int(w * UNIT), joint='curve')
        for x in pts:
            self.circle(x[0], x[1], w / 2, on)

    def arc(self, cx, cy, r, w, a0, a1, on=True):
        a, b = p(cx - r - w / 2, cy - r - w / 2), p(cx + r + w / 2, cy + r + w / 2)
        self.d.arc([a, b], a0, a1, fill=255 if on else 0, width=int(w * UNIT))
        for ang in (a0, a1):
            t = math.radians(ang)
            self.circle(cx + r * math.cos(t), cy + r * math.sin(t), w / 2, on)

    def png(self):
        return self.im.resize((512, 512), Image.LANCZOS)


def g_apps(g):
    for x, y in ((3, 3), (13.5, 3), (3, 13.5), (13.5, 13.5)):
        g.rrect(x, y, x + 7.5, y + 7.5, 2)


def g_allapps(g):
    for x, y in ((7.3, 7.3), (16.7, 7.3), (7.3, 16.7), (16.7, 16.7)):
        g.circle(x, y, 3.9)


def g_social(g):
    g.rrect(1.5, 3, 15.5, 13.5, 3.2)
    g.poly([(4.5, 12.5), (4, 17), (9, 12.5)])
    g.rrect(7.5, 8.5, 22.5, 19.5, 3.4, on=False)
    g.poly([(17, 18), (21.6, 23), (21.2, 17)], on=False)
    g.rrect(9, 10, 21, 18, 2.6)
    g.poly([(17.5, 17), (20.6, 20.8), (20.2, 16.5)])


def g_media(g):
    g.rrect(1.5, 4, 22.5, 18.5, 3)
    g.poly([(9.6, 7.6), (9.6, 14.9), (15.8, 11.25)], on=False)
    g.rrect(7, 19.8, 17, 21.6, 0.9)


def g_search(g):
    g.ring(10, 10, 6.2, 2.6)
    g.line([(14.6, 14.6), (20.6, 20.6)], 3.1)


def g_log(g):
    g.ring(12, 13.5, 7.6, 2.4)
    g.rrect(9.6, 1.6, 14.4, 3.9, 1)
    g.rrect(11, 3, 13, 6.5, 0)
    g.line([(12, 13.5), (12, 8.8)], 2.3)
    g.line([(12, 13.5), (15.4, 15.6)], 2.3)
    g.line([(18.3, 5.4), (19.6, 6.7)], 2.1)


def g_shots(g):
    w = 2.3
    for sx, sy in ((1, 1), (-1, 1), (1, -1), (-1, -1)):
        cx, cy = 12 - sx * 8.6, 12 - sy * 8.6
        g.line([(cx, cy + sy * 4.6), (cx, cy), (cx + sx * 4.6, cy)], w)
    g.circle(12, 12, 4.2)


def g_themes(g):
    g.circle(12, 12, 9.6)
    g.circle(16.9, 16.6, 3.9, on=False)
    for x, y in ((7, 10.8), (9.8, 6.6), (14.6, 6.6), (17.6, 10.6)):
        g.circle(x, y, 1.75, on=False)


def g_switch(g):
    g.rrect(1.6, 4.4, 7.6, 19.6, 3)
    g.rrect(16.4, 4.4, 22.4, 19.6, 3)
    g.rrect(8.4, 4.4, 15.6, 19.6, 1.2)
    g.rrect(9.7, 5.9, 14.3, 18.1, 0.5, on=False)
    g.circle(4.6, 8.6, 1.35, on=False)
    g.circle(19.4, 14.6, 1.35, on=False)
    g.rrect(3.8, 13.6, 5.4, 15.2, 0.3, on=False)
    g.circle(19.4, 9.2, 0.8, on=False)


def g_vita(g):
    g.rrect(0.8, 6.6, 23.2, 17.4, 5)
    g.rrect(6.3, 8.1, 17.7, 15.9, 0.8, on=False)
    g.circle(3.6, 14.4, 1.05, on=False)
    g.circle(20.4, 14.4, 1.05, on=False)
    g.rrect(2.9, 9.4, 4.3, 10.8, 0.2, on=False)
    g.circle(20.4, 10.1, 0.75, on=False)


def g_disc(g):
    g.circle(12, 12, 9.8)
    g.ring(12, 12, 6.1, 0.9, on=False)
    g.circle(12, 12, 2.5, on=False)
    g.arc(12, 12, 8, 1.1, 200, 250, on=False)


def g_cart(g):
    g.poly([(4.5, 2), (16.5, 2), (19.5, 5), (19.5, 22), (4.5, 22)])
    g.rrect(7.2, 6, 16.8, 13.5, 1, on=False)
    for x in (7.5, 10.5, 13.5):
        g.rrect(x, 17.3, x + 1.6, 22.5, 0.2, on=False)


def g_files(g):
    g.poly([(1.6, 5.2), (9.2, 5.2), (11.4, 7.4), (22.4, 7.4), (22.4, 19.6), (1.6, 19.6)])
    g.rrect(1.6, 5.2, 9.8, 8.5, 1.2)
    g.rrect(1.6, 7.4, 22.4, 19.6, 1.6)
    g.rrect(1.6, 9.6, 22.4, 10.6, 0, on=False)


def g_store(g):
    g.rrect(3.4, 7.6, 20.6, 21.6, 1.8)
    g.arc(12, 7.6, 4.2, 1.9, 180, 360)
    g.circle(8.4, 11.4, 1.2, on=False)
    g.circle(15.6, 11.4, 1.2, on=False)


def g_camera(g):
    g.rrect(1.6, 6.4, 22.4, 20.4, 2.8)
    g.rrect(7.6, 3.6, 16.4, 8, 1.4)
    g.circle(12, 13.4, 5.3, on=False)
    g.circle(12, 13.4, 3.5)
    g.circle(18.8, 9.4, 1, on=False)


def g_clock(g):
    g.ring(12, 12, 8.9, 2.4)
    g.line([(12, 12), (12, 6.6)], 2.3)
    g.line([(12, 12), (15.8, 14.4)], 2.3)


def g_calendar(g):
    g.rrect(2.6, 4.2, 21.4, 21.4, 2.2)
    g.rrect(4.6, 9.4, 19.4, 19.4, 0.6, on=False)
    g.rrect(6.6, 1.6, 9, 6.6, 0.9)
    g.rrect(15, 1.6, 17.4, 6.6, 0.9)
    g.rrect(6.6, 11.6, 10.6, 15.6, 0.6)


def g_mail(g):
    g.rrect(1.6, 4.6, 22.4, 19.4, 2.2)
    g.line([(3.4, 6.8), (12, 13), (20.6, 6.8)], 1.9, on=False)


def g_chat(g):
    g.rrect(2.2, 3, 21.8, 17.4, 3.4)
    g.poly([(5.6, 16), (5.2, 21.6), (11.4, 16.4)])
    for x in (7.6, 12, 16.4):
        g.circle(x, 10.2, 1.45, on=False)


def g_terminal(g):
    g.rrect(1.6, 3.6, 22.4, 20.4, 2.4)
    g.rrect(3.4, 7, 20.6, 18.6, 0.9, on=False)
    g.line([(6.2, 9.8), (9.4, 12.6), (6.2, 15.4)], 1.9)
    g.line([(11.6, 15.4), (16.6, 15.4)], 1.9)


def g_thor(g):
    g.rrect(3.8, 1.6, 20.2, 11, 1.6)
    g.rrect(5.3, 3.1, 18.7, 9.5, 0.4, on=False)
    g.rrect(1.8, 12.2, 22.2, 22.4, 3.2)
    g.rrect(8.2, 13.6, 15.8, 20.2, 0.5, on=False)
    g.circle(4.9, 15.6, 1.3, on=False)
    g.circle(19.1, 15.6, 1.3, on=False)
    g.circle(19.1, 19.4, 0.75, on=False)
    g.rrect(4.1, 18.6, 5.7, 20.2, 0.2, on=False)


def g_bell(g):
    g.circle(12, 10.6, 6.6)
    g.rrect(5.4, 10.6, 18.6, 17, 0)
    g.poly([(5.4, 16), (3.2, 18.6), (20.8, 18.6), (18.6, 16)])
    g.circle(12, 3.6, 1.5)
    g.circle(12, 20.4, 2)


def g_quick(g):
    for y, k in ((5.5, 15.5), (12, 8), (18.5, 13)):
        g.line([(2.8, y), (21.2, y)], 1.9)
        g.circle(k, y, 3.2, on=False)
        g.circle(k, y, 2.4)


def g_power(g):
    g.arc(12, 13, 7.8, 2.5, 300, 600)
    g.line([(12, 2.6), (12, 11.2)], 2.6)


def g_plus(g):
    g.rrect(10.6, 3.2, 13.4, 20.8, 1.4)
    g.rrect(3.2, 10.6, 20.8, 13.4, 1.4)


def g_download(g):
    g.line([(12, 2.8), (12, 14.2)], 2.6)
    g.line([(6.6, 9.4), (12, 14.8), (17.4, 9.4)], 2.6)
    g.rrect(3.4, 18.4, 20.6, 21.2, 1.4)


def g_tv(g):
    g.rrect(1.6, 5, 22.4, 18.8, 2.4)
    g.rrect(3.6, 7, 20.4, 16.8, 0.8, on=False)
    g.rrect(7.6, 19.8, 16.4, 21.6, 0.9)
    g.line([(8, 1.6), (12, 4.6), (16, 1.6)], 1.6)
    g.poly([(10, 9), (10, 14.8), (15, 11.9)])


def g_flame(g):
    # A bowl at the bottom, a tall tip leaning right and a shorter tongue on the left.
    out = [(12.6, 1.6), (15.2, 5.4), (17.6, 9.2), (19.2, 12.6), (19.6, 15.6), (18.6, 18.6), (16.4, 20.9),
           (13.4, 22.2), (10.2, 22.1), (7.3, 20.8), (5.2, 18.4), (4.4, 15.4), (4.9, 12.2), (6.2, 9.4),
           (7.4, 12.2), (8.6, 13.2), (9.2, 10.2), (10.4, 6.6)]
    g.poly(out)
    inner = [(12.4, 12.4), (14.6, 15.4), (15.2, 17.8), (14, 19.8), (12, 20.6), (10, 19.9), (8.9, 18),
             (9.4, 15.8), (10.6, 16.6)]
    g.poly(inner, on=False)


def g_deck(g):
    g.rrect(0.6, 6.8, 23.4, 17.2, 4.6)
    g.rrect(6.4, 8, 17.6, 16, 0.6, on=False)
    g.rrect(2.2, 12.6, 4.8, 15.2, 0.5, on=False)
    g.rrect(19.2, 12.6, 21.8, 15.2, 0.5, on=False)
    g.circle(3.5, 9.9, 1, on=False)
    g.circle(20.5, 9.9, 1, on=False)


def g_star(g):
    pts = []
    for i in range(10):
        r = 10.2 if i % 2 == 0 else 4.4
        t = math.radians(-90 + i * 36)
        pts.append((12 + r * math.cos(t), 12.8 + r * math.sin(t)))
    g.poly(pts)


def g_bolt(g):
    g.poly([(13.6, 1.6), (4.6, 13.4), (11, 13.4), (9.6, 22.4), (19.4, 10), (12.8, 10)])


def g_person(g):
    g.circle(12, 7.8, 4.6)
    g.rrect(3.4, 14.2, 20.6, 22, 5.4)


def g_wifi(g):
    for r in (9.6, 6.2, 2.9):
        g.arc(12, 19, r, 2.4, 225, 315)
    g.circle(12, 19, 1.9)


def g_bluetooth(g):
    g.line([(7, 7.6), (16.4, 15.8), (12, 20), (12, 4), (16.4, 8.2), (7, 16.4)], 2.2)


def g_moon(g):
    g.circle(12.6, 12, 8.6)
    g.circle(17.2, 8.6, 7.2, on=False)


def g_stick(g):
    g.ring(12, 13, 8.6, 1.9)
    g.circle(12, 13, 5.2)
    g.circle(12, 13, 2.2, on=False)
    g.arc(12, 13, 11.4, 1.6, 215, 325)


def g_sun(g):
    g.circle(12, 12, 4.4)
    for i in range(8):
        t = math.radians(i * 45)
        g.line([(12 + 7.2 * math.cos(t), 12 + 7.2 * math.sin(t)), (12 + 9.6 * math.cos(t), 12 + 9.6 * math.sin(t))], 2.1)


def g_volume(g):
    g.poly([(3, 9), (7.4, 9), (12.6, 4.4), (12.6, 19.6), (7.4, 15), (3, 15)])
    g.arc(13.6, 12, 4, 2, 300, 420)
    g.arc(13.6, 12, 8, 2, 305, 415)


def g_back(g):
    g.line([(10.6, 5), (3.8, 12), (10.6, 19)], 2.6)
    g.line([(4.4, 12), (20.4, 12)], 2.6)


NEW = {name[2:]: fn for name, fn in globals().items() if name.startswith('g_') and callable(fn)}


def lift_orb(theme_dir):
    """Crosswave's orb with no symbol: each pixel from the icons whose symbol (and its glow) is farthest away.
    Near the middle every icon has a symbol, so those pixels are filled from their surroundings
    (a blur that only counts clear samples). Orbs.java does the same on the device."""
    icons, covers = [], []
    for n in ORIGINAL:
        icons.append(np.asarray(Image.open(os.path.join(theme_dir, 'icons', n + '.png')).convert('RGBA')).astype(np.float64))
        covers.append(cover(n))
    w = np.stack([(1 - np.clip(c, 0, 1)) ** 8 + 1e-9 for c in covers])
    num = sum(w[i][..., None] * icons[i] for i in range(len(icons)))
    base = num / w.sum(0)[..., None]
    seen = w.max(0)
    clear = np.clip((seen - 0.35) / 0.5, 0, 1)
    filled = base.copy()
    for sigma in (6, 14, 30):
        den = gaussian_filter(clear, sigma)
        fill = np.stack([gaussian_filter(base[..., k] * clear, sigma) for k in range(4)], -1) / np.maximum(den, 1e-6)[..., None]
        need = (clear < 0.98) & (den > 0.05)
        t = (1 - clear)[..., None]
        filled = np.where(need[..., None], filled * (1 - t) + fill * t, filled)
        base = filled
        clear = np.maximum(clear, np.clip(den * 2, 0, 1) * (den > 0.05))
    a = np.asarray(Image.open(os.path.join(theme_dir, 'icons', ORIGINAL[0] + '.png')).convert('RGBA'))[..., 3]
    filled[..., 3] = a
    return Image.fromarray(filled.clip(0, 255).round().astype(np.uint8)), seen


def cover(name):
    m = np.asarray(Image.open(os.path.join(HERE, 'src', 'glyphs', name + '.png')).convert('L')).astype(np.float64) / 255
    grown = maximum_filter(m, size=19)
    return np.clip(gaussian_filter(grown, 5) * 1.6, 0, 1)


def compose(base, glyph):
    """What the device draws (Orbs.java): the empty orb, a soft shadow, then the white symbol."""
    g = glyph.getchannel('A') if glyph.mode == 'RGBA' else glyph.convert('L')
    out = base.copy()
    shadow = Image.new('RGBA', out.size, (6, 18, 60, 0))
    shadow.putalpha(g.filter(ImageFilter.GaussianBlur(5)).point(lambda v: int(v * 0.38)))
    out.alpha_composite(shadow, (0, 3))
    white = Image.new('RGBA', out.size, (255, 255, 255, 0))
    white.putalpha(g)
    out.alpha_composite(white)
    return out


def main():
    if len(sys.argv) < 2:
        sys.exit(__doc__)
    theme_dir = sys.argv[1]
    os.makedirs(os.path.join(OUT, 'cover'), exist_ok=True)
    glyphs = {}
    for n in ORIGINAL:
        m = Image.open(os.path.join(HERE, 'src', 'glyphs', n + '.png')).convert('L')
        glyphs[n] = m
        c = Image.fromarray((cover(n) * 255).round().astype(np.uint8), 'L')
        c.save(os.path.join(OUT, 'cover', n + '.png'), optimize=True)
    for n, fn in sorted(NEW.items()):
        g = G()
        fn(g)
        glyphs[n] = g.png()
    for n, m in glyphs.items():
        a = Image.new('RGBA', (512, 512), (255, 255, 255, 0))
        a.putalpha(m)
        a.save(os.path.join(OUT, n + '.png'), optimize=True)
    base, seen = lift_orb(theme_dir)
    dest = os.path.join(ROOT, 'app', 'assets', 'themes', 'crosswave')
    os.makedirs(dest, exist_ok=True)
    base.save(os.path.join(dest, 'orb.png'), optimize=True)
    print('glyphs:', len(glyphs), ' orb pixels with no clear sample:', int((seen < 0.5).sum()))
    if '--sheet' in sys.argv:
        out = sys.argv[sys.argv.index('--sheet') + 1]
        names = sorted(glyphs)
        cols = 10
        rows = (len(names) + cols - 1) // cols
        sheet = Image.new('RGBA', (cols * 180, rows * 200), (12, 14, 20, 255))
        d = ImageDraw.Draw(sheet)
        for i, n in enumerate(names):
            ic = compose(base, Image.merge('RGBA', [glyphs[n]] * 4)).resize((170, 170), Image.LANCZOS)
            x, y = (i % cols) * 180 + 5, (i // cols) * 200 + 4
            sheet.alpha_composite(ic, (x, y))
            d.text((x + 6, y + 172), n, fill=(200, 210, 230, 255))
        sheet.convert('RGB').save(out)
        print(out)


if __name__ == '__main__':
    main()
