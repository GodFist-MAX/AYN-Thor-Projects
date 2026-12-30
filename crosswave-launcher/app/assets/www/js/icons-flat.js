'use strict';
/* The Digivice's Time Stranger look has symbols of its own on both screens: flat white shapes with simple cutouts,
   on the same 64 x 64 box and under the same names as GLYPHS. Theme.flat says when they are drawn.

   Each symbol is one path. Its solid parts run clockwise and its cutouts the other way, so one fill draws all of it and
   one dark outline (icons-flat.css) follows its outer edge and its cutouts, whatever is behind it. */
const { FLAT, flatBattery, flatWifi } = (() => {
  /* A shape is a closed list of points. [x, y] is reached by a line, [x, y, r] by an arc of that radius: clockwise, or
     the other way round when r is negative. */
  const outline = s => s.reduce((d, [x, y, r]) => d + (r ? `A${+Math.abs(r).toFixed(2)} ${+Math.abs(r).toFixed(2)} 0 0 ${r > 0 ? 1 : 0} ` : 'L')
    + `${+x.toFixed(2)} ${+y.toFixed(2)}`, `M${+s[s.length - 1][0].toFixed(2)} ${+s[s.length - 1][1].toFixed(2)}`) + 'Z';
  const path = shapes => shapes.map(outline).join('');
  /* The same shape as a cutout, which only works inside a solid one and not across another cutout. */
  const cut = s => s.map(([x, y], i) => [x, y, -(s[(i + 1) % s.length][2] || 0)]).reverse();
  const mirror = s => cut(s.map(([x, y, r]) => [64 - x, y, -(r || 0)]));
  const turn = (s, deg, cx = 32, cy = 32) => {
    const c = Math.cos(deg * Math.PI / 180), n = Math.sin(deg * Math.PI / 180);
    return s.map(([x, y, r]) => [cx + (x - cx) * c - (y - cy) * n, cy + (x - cx) * n + (y - cy) * c, r]);
  };

  /* A polygon with its corners rounded by r, or by the third number of a point. */
  function poly(r, ...pts) {
    return pts.flatMap(([x, y, own = r], i) => {
      const [ax, ay] = pts[(i + pts.length - 1) % pts.length], [bx, by] = pts[(i + 1) % pts.length];
      const a = Math.hypot(ax - x, ay - y), b = Math.hypot(bx - x, by - y);
      const ux = (ax - x) / a, uy = (ay - y) / a, vx = (bx - x) / b, vy = (by - y) / b;
      const half = Math.acos(clamp(ux * vx + uy * vy, -1, 1)) / 2;
      if (!own || half > 1.57) return [[x, y]];
      const t = own / Math.tan(half);
      return [[x + ux * t, y + uy * t], [x + vx * t, y + vy * t, ux * vy - uy * vx < 0 ? own : -own]];
    });
  }
  const box = (x, y, w, h, r = 2) => poly(r, [x, y], [x + w, y], [x + w, y + h], [x, y + h]);
  const dot = (x, y, r) => [[x - r, y, r], [x + r, y, r]];
  /* A line of width w through the points. bend rounds the inside of its corners. */
  function line(w, bend, ...pts) {
    const side = k => pts.map(([x, y], i) => {
      const [ax, ay] = pts[Math.max(0, i - 1)], [bx, by] = pts[Math.min(pts.length - 1, i + 1)];
      const a = Math.hypot(x - ax, y - ay) || 1, b = Math.hypot(bx - x, by - y) || 1;
      let nx = (y - ay) / a, ny = (ax - x) / a, mx = (by - y) / b, my = (x - bx) / b, r = 1.2;
      if (!i) { nx = mx; ny = my; } else if (i === pts.length - 1) { mx = nx; my = ny; } else r = (nx * my - ny * mx) * k > 0 ? bend + w : bend;
      const f = k * w / 2 / (1 + nx * mx + ny * my);
      return [x + (nx + mx) * f, y + (ny + my) * f, r];
    });
    return poly(0, ...side(1), ...side(-1).reverse());
  }
  /* A thick arc around (x, y), clockwise from angle a to b in degrees. 0 is to the right. */
  function arc(x, y, r, w, a, b) {
    const at = (q, deg) => [x + q * Math.cos(deg * Math.PI / 180), y + q * Math.sin(deg * Math.PI / 180)];
    const o = r + w / 2, i = r - w / 2, m = (a + b) / 2;
    return [at(o, a), [...at(o, m), o], [...at(o, b), o], at(i, b), [...at(i, m), -i], [...at(i, a), -i]];
  }
  const plus = (x, y, len, w, r = 1) => {
    const a = len / 2, b = w / 2;
    return poly(r, [x - b, y - a], [x + b, y - a], [x + b, y - b, 0], [x + a, y - b], [x + a, y + b], [x + b, y + b, 0],
      [x + b, y + a], [x - b, y + a], [x - b, y + b, 0], [x - a, y + b], [x - a, y - b], [x - b, y - b, 0]);
  };
  const star = (x, y, out, inn, r) => poly(r, ...[...Array(10)].map((_, i) => {
    const a = (i * 36 - 90) * Math.PI / 180, q = i % 2 ? inn : out;
    return [x + q * Math.cos(a), y + q * Math.sin(a), i % 2 ? 0 : r];
  }));
  const gear = (teeth, out, root) => poly(1.6, ...[...Array(teeth)].flatMap((_, i) => {
    const at = (q, k) => [32 + q * Math.cos((i + k) * 2 * Math.PI / teeth), 32 + q * Math.sin((i + k) * 2 * Math.PI / teeth)];
    return [[...at(root, -.31), 0], at(out, -.2), at(out, .2), [...at(root, .31), 0]];
  }));
  /* A disc cut by two parallels and a meridian on either side. */
  function globe() {
    const R = 26, gap = 2.1, lat = 9.2;
    const out = y => Math.sqrt(R * R - y * y);
    const lens = (bulge, y) => { const q = (R * R + bulge * bulge) / (2 * bulge); return [bulge - q + Math.sqrt(q * q - y * y), q]; };
    const parts = [];
    for (const [y0, y1] of [[-R, -lat - gap], [-lat + gap, lat - gap], [lat + gap, R]]) {
      const [i0, q] = lens(8.4, y0), [i1] = lens(8.4, y1), [e0, p] = lens(13, y0), [e1] = lens(13, y1);
      const mid = [[32 - i0, 32 + y0, q], [32 + i0, 32 + y0], [32 + i1, 32 + y1, q], [32 - i1, 32 + y1]];
      const east = [[32 + e0, 32 + y0, -p], [32 + out(y0), 32 + y0], [32 + out(y1), 32 + y1, R], [32 + e1, 32 + y1]];
      parts.push(mid, east, mirror(east));
    }
    return parts;
  }
  const bars = [17, 29.5, 42].map(r => arc(32, 53, r, 7.5, -135, -45));
  const bolt = poly(.6, [33, 13], [31, 27.6], [43.5, 27.6], [26, 51], [28, 36.4], [15.5, 36.4]);

  const set = {
    // ---- categories ----
    settings: [gear(8, 29.5, 21.5), cut(dot(32, 32, 13)), dot(32, 32, 7)],
    photo: [box(4, 17, 56, 38, 6), poly(3, [18, 19], [23, 8], [41, 8], [46, 19]), cut(dot(32, 36, 13.5)), dot(32, 36, 8), cut(dot(51, 25.5, 2.8))],
    music: [dot(15, 48, 9.5), dot(45.5, 42, 9.5), box(18, 15, 6.5, 33, 1), box(48.5, 8, 6.5, 34, 1), poly(1.5, [18, 14], [55, 5], [55, 18], [18, 27])],
    video: [box(6, 7, 52, 50, 5), ...[12, 24, 36, 48].flatMap(y => [cut(box(10.5, y - 1.5, 6.5, 6.5, 1)), cut(box(47, y - 1.5, 6.5, 6.5, 1))]), cut(box(22, 29.7, 20, 4.6, 1))],
    tv: [box(4, 17, 56, 38, 6), line(5.5, 0, [18, 4], [32, 19], [46, 4]), cut(box(10, 23, 32, 26, 3)), box(14.5, 27.5, 23, 17, 1.5), cut(dot(51, 30, 3.4)), cut(dot(51, 41, 3.4))],
    game: [poly(6, [13, 14, 11], [51, 14, 11], [62, 47, 7], [54, 55, 6], [41, 42, 3], [23, 42, 3], [10, 55, 6], [2, 47, 7]), cut(plus(20, 28, 15, 5)), cut(dot(40, 32, 3.5)), cut(dot(48, 24, 3.5))],
    apps: [0, 1, 2].flatMap(i => [0, 1, 2].map(j => box(6 + i * 19, 6 + j * 19, 14, 14, 3))),
    network: globe(),
    friends: [dot(24, 19, 11.5), poly(2, [3, 57], [3, 35, 21], [45, 35, 21], [45, 57]), dot(49, 21.5, 9), [[42.5, 35.5, -23.5], [47, 35.5], [61.5, 50, 14.5], [61.5, 57], [49.5, 57], [49.5, 54]]],
    // ---- generic ----
    folder: [poly(3.5, [5, 10], [25, 10], [31, 17], [59, 17], [59, 24.5, 1], [5, 24.5, 1]), poly(3.5, [5, 29, 1], [59, 29, 1], [59, 55], [5, 55])],
    user: [dot(32, 19, 13), poly(2, [6, 59], [6, 37, 21], [58, 37, 21], [58, 59])],
    info: [dot(31, 11.5, 7.8), poly(1.5, [20, 24.5], [39.5, 24.5], [39.5, 49.5, 0], [46, 49.5], [46, 60], [18.5, 60], [18.5, 49.5], [25.5, 49.5, 0], [25.5, 35, 0], [20, 35])],
    warn: [poly(5, [32, 2], [63, 58], [1, 58]), cut(box(28.4, 22, 7.2, 18, 2)), cut(dot(32, 47.8, 4.2))],
    star: [star(32, 34, 31, 13, 2.2)],
    clock: [dot(32, 32, 27), cut(line(6, 0, [32, 14], [32, 34.5], [45, 42]))],
    refresh: [arc(31, 34, 21, 8.5, 8, 302), poly(1.5, [48.5, 4], [58, 24], [36, 26])],
    search: [dot(26, 26, 21.5), cut(dot(26, 26, 12.5)), line(10, 0, [40, 40], [58, 58])],
    palette: [[[14, 10.5, 28], [58, 42.5, 28], [40, 38.5], [37.8, 59.4]], dot(52, 40, 6.5), dot(36.5, 53, 6.5), ...[[16.1, 36.8], [19.8, 20.8], [35.6, 15.4], [48, 26]].map(([x, y]) => cut(dot(x, y, 4.4)))],
    sound: [poly(2.5, [5, 22], [16, 22], [33, 7], [33, 57], [16, 42], [5, 42]), arc(32, 32, 13.5, 6.5, -48, 48), arc(32, 32, 25, 6.5, -48, 48)],
    display: [dot(32, 32, 12), ...[...Array(8)].map((_, i) => turn(box(28.7, 4, 6.6, 10.5, 1.5), i * 45))],
    stick: [dot(32, 32, 13.5), ...[...Array(4)].map((_, i) => turn(poly(1.6, [32, 3], [41, 14.5], [23, 14.5]), i * 90))],
    wifi: [dot(32, 53, 6.5), ...bars],
    bluetooth: [line(6.6, 0, [16.5, 19.5], [46, 45], [32, 57], [32, 7], [46, 19], [16.5, 44.5])],
    battery: [box(3, 16, 51, 32, 6), box(56.5, 25, 5, 14, 1.5), cut(poly(.6, [31.5, 19], [30, 29.2], [41, 29.2], [25.5, 45], [27, 34.8], [16, 34.8]))],
    storage: [poly(4, [11, 4], [39, 4], [54, 19], [54, 60], [11, 60]), ...[17.5, 26, 34.5].map(x => cut(box(x, 10, 4.8, 11, 1)))],
    key: [dot(19, 32, 15.5), cut(dot(19, 32, 6.8)), box(32, 28, 29, 8, 1.5), box(51, 33, 7, 12, 1.5), box(39.5, 33, 7, 9, 1.5)],
    bell: [dot(32, 8.5, 5), poly(2, [6, 47], [14.5, 37, 5], [14.5, 9, 17.4], [49.5, 9, 17.4], [49.5, 37, 5], [58, 47]), [[40, 51.5], [24, 51.5, 8]]],
    chat: [box(4, 8, 56, 39, 8), poly(1.5, [13, 44], [30, 44], [15, 60]), ...[18.5, 32, 45.5].map(x => cut(dot(x, 27.5, 4.2)))],
    power: [arc(32, 34.5, 21.5, 8.5, -52, 232), box(27.8, 4, 8.4, 27, 2)],
    home: [poly(2.5, [32, 4], [63, 32], [1, 32]), box(9.5, 26, 45, 33, 3), cut(poly(1, [25.5, 38], [38.5, 38], [38.5, 59, 0], [25.5, 59, 0]))],
    shuffle: [line(7, 3, [4, 17.5], [17, 17.5], [39, 46.5], [50, 46.5]), poly(1.5, [48, 35.5], [62, 46.5], [48, 57.5]),
      line(7, 3, [4, 46.5], [17, 46.5], [23.2, 38.4]), line(7, 3, [32.8, 25.6], [39, 17.5], [50, 17.5]), poly(1.5, [48, 6.5], [62, 17.5], [48, 28.5])],
    repeat: [line(7, 5, [9.5, 34], [9.5, 18.5], [47, 18.5]), poly(1.5, [45, 7.5], [59, 18.5], [45, 29.5]),
      line(7, 5, [54.5, 30], [54.5, 45.5], [17, 45.5]), poly(1.5, [19, 34.5], [19, 56.5], [5, 45.5])],
    play: [poly(4, [13, 3], [62, 32], [13, 61])],
    pause: [box(11, 8, 15.5, 48, 3), box(37.5, 8, 15.5, 48, 3)],
    next: [poly(3, [7, 7], [47, 32], [7, 57]), box(47.5, 9, 9.5, 46, 2)],
    prev: [poly(3, [57, 7], [57, 57], [17, 32]), box(7, 9, 9.5, 46, 2)],
    album: [dot(32, 32, 27), cut(dot(32, 32, 9)), dot(32, 32, 3.8), cut(arc(32, 32, 18, 4.6, -85, -10)), cut(arc(32, 32, 18, 4.6, 95, 170))],
    artist: [box(21.5, 3, 21, 34, 10.5), arc(32, 27.5, 19.5, 6.5, 0, 180), box(28.7, 48, 6.6, 9, 0), box(17.5, 54.5, 29, 6.5, 2)],
    song: [dot(21.5, 48, 11.5), box(26.5, 6, 6.5, 42, 1), poly(1.5, [26.5, 4], [52, 12], [52, 26], [26.5, 18])],
    film: [box(4, 27, 56, 32, 4), ...[box(4, 10.5, 56, 12, 2), ...[12, 27, 42].map(x => cut(poly(0, [x + 6, 10.5], [x + 11, 10.5], [x + 5, 22.5], [x, 22.5])))].map(s => turn(s, -8, 4, 22.5))],
    image: [box(4, 8, 56, 48, 6), cut(dot(20, 22.5, 5.6)), cut(poly(1.2, [10, 50], [24, 33], [31.5, 41.5], [42, 27], [54, 43], [54, 50]))],
    check: [line(11, 0, [6, 34], [24.5, 51], [58, 14])],
    plus: [plus(32, 32, 54, 14, 2.5)],
    close: [turn(plus(32, 32, 60, 12, 2), 45)],
    moon: [[[57.4, 38.6, -22], [11.1, 51.2, 27], [27.7, 6.2, 27]]],
    log: [box(6, 9, 52, 12, 3), box(6, 26, 38, 12, 3), box(6, 43, 24, 12, 3)],
    shots: [...[0, 90, 180, 270].map(a => turn(line(7, 1, [8.5, 23], [8.5, 8.5], [23, 8.5]), a)), dot(32, 32, 12)],
    trash: [box(6, 12, 52, 8, 2), box(23, 4, 18, 10, 3), poly(3, [11, 24.5], [53, 24.5], [49, 60], [15, 60]), cut(box(23, 32, 5.4, 20, 1.5)), cut(box(35.6, 32, 5.4, 20, 1.5))],
    link: [...[line(7.5, 8.5, [26, 19.5], [7, 19.5], [7, 44.5], [26, 44.5]), line(7.5, 8.5, [38, 44.5], [57, 44.5], [57, 19.5], [38, 19.5]), box(18, 28.2, 28, 7.6, 2)].map(s => turn(s, -45))],
    // ---- emulators ----
    psp: [box(1, 16, 62, 32, 14), cut(box(16.5, 21.5, 31, 21, 1.5)), cut(plus(9, 32, 9, 3.4, .4)), cut(dot(55, 32, 3.4))],
    ps2: [box(15, 3, 34, 49.5, 3), box(9, 55, 46, 6, 2), cut(box(20.5, 9, 23, 4.4, 1)), cut(box(20.5, 18, 23, 4.4, 1)), cut(dot(38, 42, 3.6)), cut(box(20.5, 32, 4.6, 14, 1))],
    psx: [box(3, 14, 58, 36, 5), cut(dot(23.5, 32, 13)), dot(23.5, 32, 8.4), cut(dot(23.5, 32, 2.6)), cut(box(42, 21.5, 13, 4.6, 1)), cut(dot(44.5, 40, 3.2)), cut(dot(53, 40, 3.2))],
    nds: [box(10, 3, 44, 27, 5), box(10, 34, 44, 27, 5), cut(box(18, 8.5, 28, 16, 1)), cut(box(22.5, 39.5, 19, 16, 1)), cut(dot(16.3, 47.5, 2.8)), cut(dot(47.7, 47.5, 2.8))],
    n3ds: [box(5, 3, 54, 27, 5), box(9, 34, 46, 27, 5), cut(box(12, 8.5, 40, 16, 1)), cut(box(23, 39.5, 18, 16, 1)), cut(dot(16, 43.5, 3)), cut(plus(16, 52.5, 7, 2.8, .3)), cut(dot(48, 47.5, 3))],
    switch: [poly(1, [2, 11, 10], [15.5, 11], [15.5, 53], [2, 53, 10]), poly(1, [48.5, 11], [62, 11, 10], [62, 53, 10], [48.5, 53]), box(19.5, 11, 25, 42, 1), cut(dot(9, 23.5, 3.6)), cut(dot(55, 39.5, 3.6))],
    gba: [poly(6, [7, 14, 9], [57, 14, 9], [63, 41, 9], [46, 50, 4], [18, 50, 4], [1, 41, 9]), cut(box(19.5, 20, 25, 18, 1.5)), cut(plus(11.5, 29, 9.5, 3.8, .4)), cut(dot(52.5, 29, 3.6))],
    gb: [poly(4, [11, 2], [53, 2], [53, 62, 13], [11, 62]), cut(box(17, 8, 30, 23, 1.5)), cut(plus(22.5, 44, 12, 4.4, .5)), cut(dot(37, 47.5, 3.4)), cut(dot(45.5, 41, 3.4))],
    retro: [box(2, 17, 60, 30, 5), cut(plus(15.5, 32, 15, 5)), cut(dot(40.5, 36.5, 4)), cut(dot(52, 28.5, 4)), cut(box(26, 39, 8, 3.8, 1))],
    retroarch: [dot(32, 14.5, 12), box(28.2, 20, 7.6, 20, 0), poly(3, [14, 37], [50, 37], [59, 59], [5, 59]), cut(box(39, 46, 9, 5, 2))],
    joiplay: [poly(3, [32, 2], [58, 10], [55, 41, 14], [32, 62], [9, 41, 14], [6, 10]), cut(star(32, 30, 14.5, 6, .6))],
    android: [[[5, 51], [59, 51, 27], [59, 54], [5, 54]], line(5.5, 0, [20, 30], [11.5, 15.5]), line(5.5, 0, [44, 30], [52.5, 15.5]), cut(dot(20.5, 40, 3.8)), cut(dot(43.5, 40, 3.8))],
    // ---- apps and services ----
    youtube: [box(2, 11, 60, 42, 12), cut(poly(1.5, [25, 20.5], [45, 32], [25, 43.5]))],
    googletv: [box(3, 7, 58, 40, 6), box(18, 51.5, 28, 6.5, 2), cut(poly(1.5, [26, 16.5], [44, 27], [26, 37.5]))],
    ytmusic: [box(2, 11, 60, 42, 12), cut([[31, 17.5], [42.5, 21], [42.5, 28], [36, 26], [36, 40.5], [23.6, 40.5, 6.2], [31, 34.4, 6.2]])],
    x: [poly(1, [5, 6], [22, 6], [59, 58], [42, 58]), poly(1, [47, 6], [57, 6], [40.2, 25.5], [35.4, 19]), poly(1, [7, 58], [23.8, 38.5], [28.6, 45], [17, 58])],
    discord: [poly(5, [11, 11, 9], [53, 11, 9], [61, 45, 9], [47, 54, 3], [42, 47.5, 2], [22, 47.5, 2], [17, 54, 3], [3, 45, 9]), cut(dot(22.5, 30, 5.4)), cut(dot(41.5, 30, 5.4))],
    steam: [dot(42, 21.5, 18.5), cut(dot(42, 21.5, 11.5)), dot(42, 21.5, 6.2), dot(15.5, 47.5, 12.5), cut(dot(15.5, 47.5, 5.6)), line(12, 0, [21.5, 41.6], [31.2, 32])],
    tiktok: [arc(24, 42, 13, 9, 0, 270), box(32.5, 4, 9, 38, 1), arc(56, 4, 16.5, 9, 90, 180)],
    tubi: [box(3, 10, 58, 44, 11), cut(poly(1, [20, 19.5], [44, 19.5], [44, 27], [36, 27, 0], [36, 45], [28, 45], [28, 27, 0], [20, 27]))],
    browser: [poly(6, [4, 8], [60, 8], [60, 21.5, 1], [4, 21.5, 1]), poly(6, [4, 26, 1], [60, 26, 1], [60, 56], [4, 56]), cut(dot(12.5, 15, 2.8)), cut(dot(21, 15, 2.8)), cut(box(29, 12.6, 24, 4.8, 2))],
    drive: [dot(21, 38, 15), dot(38, 28, 18), dot(49, 41, 12), box(21, 36, 28, 17, 0)],
    cast: [line(6.5, 2, [6.5, 24], [6.5, 11.5], [57.5, 11.5], [57.5, 52.5], [38, 52.5]), arc(4, 55, 8, 6.5, -90, 0), arc(4, 55, 19.5, 6.5, -90, 0)],
    store: [poly(4, [6, 19], [58, 19], [53.5, 60], [10.5, 60]), arc(32, 19, 11.5, 6.5, 180, 360), cut(poly(1.2, [26, 29], [42.5, 39], [26, 49]))],
    // ---- the menu's own ----
    lyrics: [box(4, 6, 56, 41, 8), poly(1.5, [13, 44], [31, 44], [15, 60]), cut(box(13.5, 16, 37, 6.6, 1.5)), cut(box(13.5, 30, 24, 6.6, 1.5))],
    radio: [box(4, 22, 56, 36, 6), line(5.5, 0, [14, 23], [52, 6]), cut(dot(20, 40, 10)), dot(20, 40, 4.6), cut(box(36, 30.5, 17, 5, 1.5)), cut(box(36, 43.5, 17, 5, 1.5))],
  };
  set.globe = set.web = set.network;

  const svg = parts => `<svg class="flat" viewBox="0 0 64 64"><g fill="#fff">${parts}</g></svg>`;
  return {
    FLAT: Object.fromEntries(Object.entries(set).map(([name, shapes]) => [name, path(shapes)])),
    /* The status bar's symbols, which follow a level (batterySvg and wifiSvg). */
    flatBattery(level, charging) {
      const low = level <= 15 && !charging;
      return svg(`<path d="${path([box(2, 15, 54, 34, 7), box(58.5, 25, 4.5, 14, 1.5), cut(box(7.5, 20.5, 43, 23, 3))])}"/>`
        + `<path${low ? ' fill="#ff5a5a"' : ''} d="${path([box(11, 24, Math.max(4, 36 * clamp(level, 0, 100) / 100), 16, 1)])}"/>`
        + (charging ? `<path class="hot" d="${path([bolt])}"/>` : ''));
    },
    flatWifi(on, level, max) {
      const lit = on ? Math.max(1, Math.round(3 * (level + 1) / Math.max(1, max + 1))) : 3;
      const part = (s, dim) => `<path${dim ? ' fill-opacity=".4"' : ''} d="${outline(s)}"/>`;
      return svg(part(dot(32, 53, 6.5)) + bars.map((s, i) => part(s, i >= lit)).join('')
        + (on ? '' : `<path d="${outline(line(8, 0, [9, 9], [55, 59]))}"/>`));
    },
  };
})();

/* A symbol this set doesn't have is Crosswave's plain one, in white. */
function flatGlyph(name, cls = '') {
  return FLAT[name] ? `<svg class="${cls}flat" viewBox="0 0 64 64"><g fill="#fff"><path d="${FLAT[name]}"/></g></svg>`
    : `<svg class="${cls}flat plain" viewBox="0 0 64 64"><g fill="#fff">${GLYPHS[name] || ''}</g></svg>`;
}
