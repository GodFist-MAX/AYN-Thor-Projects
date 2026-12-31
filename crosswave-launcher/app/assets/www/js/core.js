'use strict';
/* Shared helpers: DOM, API, native bridge, formatting, UI sounds. */

const $ = (s, root = document) => root.querySelector(s);
const el = (tag, cls, html) => {
  const e = document.createElement(tag);
  if (cls) e.className = cls;
  if (html != null) e.innerHTML = html;
  return e;
};
const esc = s => String(s == null ? '' : s).replace(/[&<>"']/g,
  c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
const clamp = (v, a, b) => Math.max(a, Math.min(b, v));
/* Writing the same text still dirties layout, so skip it when nothing changed. */
const setText = (e, v) => { if (e && e.textContent !== v) e.textContent = v; };
const sleep = ms => new Promise(r => setTimeout(r, ms));
/* Pictures from the SD card at the width they are drawn (see Api.scaled); other URLs pass through. */
const sized = (u, w) => u && u.startsWith('/img/file?') ? u.replace(/&w=\d+/, '') + '&w=' + w : u;

const ON_DEVICE = typeof window.Native !== 'undefined';
const Native = window.Native || new Proxy({}, {
  get: (_, name) => (...args) => { console.log('[native]', name, ...args); return ''; },
});

const Api = {
  async get(path) {
    const r = await fetch(path, { cache: 'no-store' });
    if (!r.ok) throw new Error(path + ': HTTP ' + r.status);
    return r.json();
  },
  async post(path, body) {
    const r = await fetch(path, { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(body) });
    if (!r.ok) throw new Error(path + ': HTTP ' + r.status);
    return r.json();
  },
  log(msg) { fetch('/api/log', { method: 'POST', body: String(msg) }).catch(() => {}); },
};
/* Uncaught errors go to the log and, through Crosswave, to Coronamon's bug log for Grok Build. */
const PAGE = location.pathname.includes('bottom') ? 'bottom' : 'top';
window.addEventListener('error', e => Api.log('error[' + PAGE + ']: ' + e.message + ' @' + e.filename + ':' + e.lineno));
window.addEventListener('unhandledrejection', e => Api.log('rejection[' + PAGE + ']: ' + (e.reason && (e.reason.stack || e.reason))));

/* Settings › Performance. The native side paces both screens to `fps`; the pages scale their own work. */
const PERF_PRESETS = {
  smooth60: { fps: 60, battery: false, label: '60 FPS · Smooth' },
  battery60: { fps: 60, battery: true, label: '60 FPS · Battery Saver' },
  smooth30: { fps: 30, battery: false, label: '30 FPS · Smooth' },
  battery30: { fps: 30, battery: true, label: '30 FPS · Battery Saver' },
};
const Perf = {
  id: 'smooth60', fps: 60, battery: false,
  /* Returns whether the preset changed. */
  set(id) {
    if (!PERF_PRESETS[id]) id = 'smooth60';
    const p = PERF_PRESETS[id];
    const changed = id !== this.id;
    Object.assign(this, { id, fps: p.fps, battery: p.battery });
    document.documentElement.classList.toggle('lite', p.battery);
    document.documentElement.classList.toggle('fps30', p.fps === 30);
    return changed;
  },
};

/* Tiny pre-blurred copies of pictures. A CSS blur on a layer is redone by the GPU on every frame
   that layer is drawn; a 160px picture stretched over the screen looks the same and costs nothing. */
const Blur = {
  cache: new Map(),
  /* o: { w, h (box to draw into; h defaults to the picture's aspect), blur (px at that size), filter, fit ('cover' or a fraction of w) } */
  get(url, o = {}) {
    const key = JSON.stringify([url, o]);
    let p = this.cache.get(key);
    if (p) {
      this.cache.delete(key);
      this.cache.set(key, p);
      return p;
    }
    p = this.make(url, o);
    this.cache.set(key, p);
    p.catch(() => this.cache.delete(key));
    while (this.cache.size > 160) {
      const k = this.cache.keys().next().value;
      this.cache.get(k).then(u => URL.revokeObjectURL(u), () => {});
      this.cache.delete(k);
    }
    return p;
  },
  async make(url, { w = 160, h = 0, blur = 3, filter = '', fit = 'cover' }) {
    const r = await fetch(url);
    if (!r.ok) throw new Error('HTTP ' + r.status);
    const src = await createImageBitmap(await r.blob());
    if (!h) h = Math.max(1, Math.round(w * src.height / src.width));
    const c = new OffscreenCanvas(w, h);
    const g = c.getContext('2d');
    g.filter = `blur(${blur}px) ${filter}`.trim();
    if (fit === 'cover') {
      // Overhang each edge by 3 blur radii so the blur does not fade out at the borders.
      const s = Math.max((w + 6 * blur) / src.width, (h + 6 * blur) / src.height);
      const dw = src.width * s, dh = src.height * s;
      g.drawImage(src, (w - dw) / 2, (h - dh) / 2, dw, dh);
    } else {
      const dw = w * fit, dh = dw * src.height / src.width;
      g.drawImage(src, (w - dw) / 2, (h - dh) / 2, dw, dh);
    }
    src.close();
    return URL.createObjectURL(await c.convertToBlob({ type: 'image/png' }));
  },
};

/* Blurred backdrops behind pictures: any element added with data-blur="url" (and optionally data-look) gets a
   pre-blurred copy. Rasterizing a CSS blur takes the GPU ~10ms a tile, long enough to drop a frame on both screens. */
const BLUR_LOOKS = {
  tile: { w: 96, h: 54, blur: 5.5, filter: 'brightness(.62) saturate(1.3)' },
  cover: { w: 72, h: 72, blur: 6, filter: 'brightness(.6) saturate(1.3)' },
  banner: { w: 176, h: 40, blur: 3.5, filter: 'saturate(1.4) brightness(.72)' },
};
function blurInto(e, url, look) {
  if (!url) return;
  Blur.get(url, BLUR_LOOKS[look] || BLUR_LOOKS.tile).then(u => { e.style.backgroundImage = `url("${u}")`; }, () => {
    e.style.backgroundImage = `url("${url.replace(/["\\]/g, '\\$&')}")`;
    e.classList.add('fx');
  });
}
new MutationObserver(recs => {
  const fill = e => {
    const u = e.dataset.blur;
    e.removeAttribute('data-blur');
    blurInto(e, u, e.dataset.look);
  };
  for (const r of recs) {
    for (const n of r.addedNodes) {
      if (n.nodeType !== 1) continue;
      if (n.hasAttribute('data-blur')) fill(n);
      if (n.firstElementChild) n.querySelectorAll('[data-blur]').forEach(fill);
    }
  }
}).observe(document.documentElement, { childList: true, subtree: true });

const Fmt = {
  dur(ms) {
    const s = Math.max(0, Math.floor((ms || 0) / 1000));
    const h = Math.floor(s / 3600), m = Math.floor(s % 3600 / 60), ss = String(s % 60).padStart(2, '0');
    return h ? `${h}:${String(m).padStart(2, '0')}:${ss}` : `${m}:${ss}`;
  },
  played(ms) {
    if (!ms) return '';
    const h = ms / 3600000;
    if (h >= 1) return (h >= 10 ? Math.round(h) : h.toFixed(1)) + ' hours played';
    const m = Math.round(ms / 60000);
    return m > 0 ? m + (m === 1 ? ' minute played' : ' minutes played') : '';
  },
  ago(ts) {
    if (!ts) return '';
    const d = (Date.now() - ts) / 1000;
    if (d < 60) return 'just now';
    if (d < 3600) return Math.floor(d / 60) + ' min ago';
    if (d < 86400) { const h = Math.floor(d / 3600); return h + (h === 1 ? ' hour ago' : ' hours ago'); }
    const days = Math.floor(d / 86400);
    if (days < 30) return days + (days === 1 ? ' day ago' : ' days ago');
    return new Date(ts).toLocaleDateString();
  },
  size(b) {
    if (!b) return '';
    const u = ['B', 'KB', 'MB', 'GB', 'TB'];
    let i = 0;
    while (b >= 1024 && i < 4) { b /= 1024; i++; }
    return (i >= 3 ? b.toFixed(1) : Math.round(b)) + ' ' + u[i];
  },
  clock(d, h24) {
    const m = String(d.getMinutes()).padStart(2, '0');
    if (h24) return `${String(d.getHours()).padStart(2, '0')}:${m}`;
    const h = d.getHours() % 12 || 12;
    return `${h}:${m} ${d.getHours() >= 12 ? 'PM' : 'AM'}`;
  },
  date(d) { return `${d.getMonth() + 1}/${d.getDate()}`; },
  plural(n, one, many) { return n + ' ' + (n === 1 ? one : (many || one + 's')); },
};

/* What a friend is up to. A Discord activity comes with its verb. */
const STEAM_STATES = ['Offline', 'Online', 'Busy', 'Away', 'Snooze', 'Looking to trade', 'Looking to play'];
function presence(state, game) {
  if (game) return `<span class="dot game"></span>${/^(Playing|Listening to|Watching) /.test(game) ? '' : 'Playing '}${esc(game)}`;
  const on = state === 'online' || state === 1 || state === 5 || state === 6;
  const away = state === 'idle' || state === 'dnd' || state === 2 || state === 3 || state === 4;
  const label = typeof state === 'number' ? STEAM_STATES[state] || 'Online' : ({ online: 'Online', idle: 'Away', dnd: 'Do Not Disturb', offline: 'Offline' }[state] || state);
  return `<span class="dot ${on ? 'on' : away ? 'away' : 'off'}"></span>${esc(label)}`;
}

/* Menu sounds: the theme's own (Cocoon's names, see Theme), else CrossBar's synthesized ones. */
const THEME_SOUND = {
  move: 'navigate', cat: 'navigate', ok: 'select', open: 'folder_open', back: 'back', error: 'error',
  toast: 'notification', launch: 'launch', pop: 'pop', close: 'folder_close',
};
const THEME_SOUND_FALLBACK = { notification: 'pop', folder_close: 'back' };
const Sound = {
  ctx: null, master: null, on: true, urls: {}, bufs: {}, themeGain: null, last: {},
  init() {
    try {
      this.ctx = new (window.AudioContext || window.webkitAudioContext)();
      this.master = this.ctx.createGain();
      this.master.connect(this.ctx.destination);
      this.setVol(0.6);
    } catch (e) { this.ctx = null; }
  },
  setVol(v) { if (this.master) this.master.gain.value = v; },
  /* The theme's sound files (urls by Cocoon name), at the theme's own volume; null for CrossBar's. */
  useTheme(urls, vol) {
    this.urls = urls || {};
    this.bufs = {};
    if (!this.ctx) return;
    if (!this.themeGain) {
      this.themeGain = this.ctx.createGain();
      this.themeGain.connect(this.master);
    }
    this.themeGain.gain.value = typeof vol === 'number' && isFinite(vol) ? clamp(vol * 1.6, 0.05, 1.4) : 0.9;
  },
  buf(name) {
    if (!this.bufs[name]) {
      this.bufs[name] = fetch(this.urls[name]).then(r => r.arrayBuffer()).then(b => this.ctx.decodeAudioData(b)).catch(() => null);
    }
    return this.bufs[name];
  },
  themeName(name) {
    let n = THEME_SOUND[name];
    if (n && !this.urls[n] && THEME_SOUND_FALLBACK[n]) n = THEME_SOUND_FALLBACK[n];
    return n && this.urls[n] ? n : null;
  },
  tone(freq, t0, dur, o = {}) {
    const c = this.ctx, osc = c.createOscillator(), g = c.createGain();
    osc.type = o.type || 'sine';
    osc.frequency.setValueAtTime(freq, t0);
    if (o.slide) osc.frequency.exponentialRampToValueAtTime(freq * o.slide, t0 + dur);
    g.gain.setValueAtTime(0.0001, t0);
    g.gain.exponentialRampToValueAtTime(o.gain || 0.1, t0 + (o.attack || 0.004));
    g.gain.exponentialRampToValueAtTime(0.0001, t0 + dur);
    let node = osc;
    if (o.lp) {
      const f = c.createBiquadFilter();
      f.type = 'lowpass';
      f.frequency.value = o.lp;
      osc.connect(f);
      node = f;
    }
    node.connect(g);
    g.connect(this.master);
    osc.start(t0);
    osc.stop(t0 + dur + 0.05);
  },
  play(name) {
    if (!this.on || !this.ctx) return;
    if (this.ctx.state === 'suspended') this.ctx.resume();
    // A running AudioContext keeps the audio hardware awake even in silence.
    clearTimeout(this.idle);
    this.idle = setTimeout(() => this.ctx.suspend(), name === 'boot' ? 6000 : 4000);
    const tn = this.themeName(name);
    if (tn) {
      const now = performance.now();
      if (this.last[tn] && now - this.last[tn] < 35) return;
      this.last[tn] = now;
      this.buf(tn).then(b => {
        if (!b) return;
        const src = this.ctx.createBufferSource();
        src.buffer = b;
        src.connect(this.themeGain);
        src.start();
      });
      return;
    }
    if (name === 'launch' || name === 'pop') name = 'ok';
    if (name === 'close') name = 'back';
    const t = this.ctx.currentTime + 0.005;
    switch (name) {
      case 'move':
        this.tone(2350, t, 0.05, { gain: 0.045 });
        this.tone(4700, t, 0.03, { gain: 0.012 });
        break;
      case 'cat':
        this.tone(1480, t, 0.09, { gain: 0.055, slide: 1.12 });
        this.tone(2960, t, 0.05, { gain: 0.016 });
        break;
      case 'ok':
        this.tone(1046.5, t, 0.24, { gain: 0.075 });
        this.tone(1568, t + 0.05, 0.3, { gain: 0.065 });
        break;
      case 'open':
        this.tone(880, t, 0.16, { gain: 0.06, slide: 1.5 });
        this.tone(1760, t + 0.03, 0.2, { gain: 0.025 });
        break;
      case 'back':
        this.tone(1250, t, 0.14, { gain: 0.055, slide: 0.6 });
        break;
      case 'bump':
        this.tone(900, t, 0.06, { gain: 0.03, type: 'triangle' });
        break;
      case 'error':
        this.tone(190, t, 0.18, { type: 'triangle', gain: 0.12 });
        this.tone(150, t + 0.09, 0.2, { type: 'triangle', gain: 0.1 });
        break;
      case 'toast':
        this.tone(1318.5, t, 0.26, { gain: 0.05 });
        this.tone(1760, t + 0.08, 0.32, { gain: 0.04 });
        break;
      case 'boot': {
        [261.63, 329.63, 392.0, 493.88, 587.33].forEach((f, i) => {
          this.tone(f, t + i * 0.07, 3.4, { gain: 0.05, attack: 0.9, lp: 2200 });
          this.tone(f * 2, t + i * 0.07, 2.6, { type: 'triangle', gain: 0.01, attack: 1.2, lp: 3200 });
        });
        [1046.5, 1318.5, 1568, 2093].forEach((f, i) => this.tone(f, t + 1.0 + i * 0.13, 1.3, { gain: 0.022 }));
        break;
      }
      default:
        break;
    }
  },
};

/* ---------- themes (Cocoon's format; Themes.java) ---------- */
const enc = encodeURIComponent;
/* CrossBar's symbols as the theme's glass orbs: the theme's own folder or platform art where it has some,
   else Crosswave's matching symbol on its empty orb. Symbols missing here are CrossBar's own, drawn on the orb. */
const ORB_FOR = {
  settings: 'folder:settings', photo: 'folder:photos', image: 'glyph:photos', music: 'folder:music', song: 'glyph:music',
  album: 'glyph:disc', video: 'folder:video', film: 'glyph:video', tv: 'glyph:tv', game: 'folder:game', apps: 'glyph:apps',
  network: 'folder:web', globe: 'folder:web', browser: 'glyph:web', friends: 'glyph:social', folder: 'glyph:files',
  user: 'glyph:person', star: 'glyph:star', clock: 'glyph:clock', search: 'glyph:search', palette: 'glyph:themes',
  sound: 'glyph:volume', display: 'glyph:sun', stick: 'glyph:stick', wifi: 'glyph:wifi', bluetooth: 'glyph:bluetooth',
  battery: 'glyph:bolt', bell: 'glyph:bell', chat: 'glyph:chat', power: 'glyph:power', home: 'glyph:allapps',
  play: 'glyph:media', store: 'glyph:store', download: 'glyph:download', log: 'glyph:log', shots: 'glyph:shots',
  quick: 'glyph:quick', thor: 'glyph:thor', moon: 'glyph:moon', terminal: 'glyph:terminal', plus: 'glyph:plus',
  psp: 'plat:psp', ps2: 'plat:ps2', psx: 'plat:psx', nds: 'plat:nds', n3ds: 'plat:n3ds', switch: 'plat:switch',
  gba: 'plat:gba', gb: 'plat:gb', gbc: 'plat:gbc', retroarch: 'folder:retroarch', joiplay: 'folder:joiplay', android: 'glyph:game',
};
const Theme = {
  t: null,
  s: {},
  stamp: '',
  /* The Digivice's Time Stranger look: every symbol comes from its own set (icons-flat.js), none from the theme. */
  flat: false,
  /* A Cocoon theme is on (CrossBar Classic has no files and keeps CrossBar's look). */
  get on() { return !!(this.t && !this.t.classic); },
  /* System icons as the theme's orbs (Settings › Theme Settings › Theme Icons). */
  get orbs() { return this.on && !this.flat && this.s.themeIcons !== false; },
  /* Apps with a monochrome icon or a known symbol as orbs (Themed App Icons). */
  get appOrbs() { return this.on && !this.flat && !!this.s.themedIcons; },
  /* Which symbols this page draws. True when that changed, and what is on screen has to be drawn again. */
  setFlat(on) {
    if (on === this.flat) return false;
    this.flat = on;
    document.documentElement.classList.toggle('flat', on);
    return true;
  },
  /* t: the resolved theme (/api/theme); settings: the launcher's settings (theme switches). */
  apply(t, settings) {
    this.t = t || null;
    this.s = settings || {};
    this.stamp = t ? t.id + '@' + t.stamp : '';
    const html = document.documentElement, root = html.style, c = (t && t.colors) || {};
    const map = {
      bg0: 'background_gradient_start', bg1: 'background_gradient_end', card0: 'card_gradient_start',
      card1: 'card_gradient_end', text: 'text_primary', text2: 'text_secondary', tile: 'tile_background',
      border: 'tile_border', ok: 'success', warn: 'warning', divider: 'divider', acc0: 'accent_gradient_start',
      acc1: 'accent_gradient_end', glow: 'accent_glow', sel0: 'selection_gradient_start', sel1: 'selection_gradient_end',
      off0: 'toggle_off_gradient_start', off1: 'toggle_off_gradient_end',
    };
    for (const [k, v] of Object.entries(map)) {
      if (this.on && c[v]) root.setProperty('--' + k, c[v]);
      else root.removeProperty('--' + k);
    }
    // Words on the wallpaper have a dark edge, so they can't use a dark secondary color (--sub), and a dark selection
    // color gets white words (--on-sel).
    const set = (k, v) => v ? root.setProperty(k, v) : root.removeProperty(k);
    const sel = this.on ? (this.light(c.selection_gradient_start) + this.light(c.selection_gradient_end)) / 2 : 1;
    set('--sub', this.on && this.light(c.text_secondary) > 0.18 ? c.text_secondary : '');
    set('--on-sel', sel < 0.18 ? '#fff' : sel < 0.2 ? '#000' : '');
    const cards = this.on ? [c.card_gradient_start, c.card_gradient_end] : [], msg = this.messageCards(cards);
    set('--msg0', msg[0]);
    set('--msg1', msg[1]);
    html.classList.toggle('clearcard', msg.length > 0);
    const kind = this.on ? this.cardKind(cards, !msg.length) : '';
    html.classList.toggle('lightcard', kind === 'light');
    html.classList.toggle('mixcard', kind === 'mixed');
    if (kind) {
      const word = (v, dark, light) => kind === 'mixed' ? light : this.readsOn(v, cards) ? v : dark;
      set('--text', word(c.text_primary, '#04101c', '#fff'));
      set('--text2', word(c.text_secondary, 'rgba(4,16,28,.82)', 'rgba(255,255,255,.8)'));
    }
    html.classList.toggle('themed', this.on);
    html.classList.toggle('orbs', this.orbs);
    if (this.orbs && this.orbOf !== this.stamp) this.lookAtOrb();
    this.applyFonts(this.on && t.fonts ? t.fonts : []);
    Sound.useTheme(this.on && this.s.themeSounds !== false ? t.sounds : null, t && t.sfxVolume);
  },
  /* A theme's fonts become one family, CWTheme. For a character in more than one font's range, the font listed
     later wins, so a display face can take the capitals and a text face everything else. */
  applyFonts(fonts) {
    let st = document.getElementById('theme-fonts');
    if (!st) {
      st = document.createElement('style');
      st.id = 'theme-fonts';
      document.head.appendChild(st);
    }
    st.textContent = fonts.map(f => '@font-face{font-family:CWTheme;font-display:block;src:url("' + f.url.replace(/"/g, '%22') + '");'
      + (f.range ? 'unicode-range:' + f.range + ';' : '') + (f.weight ? 'font-weight:' + f.weight + ';' : '') + '}').join('\n');
    document.documentElement.classList.toggle('themefont', fonts.length > 0);
  },
  /* An empty orb too pale for a white symbol: the symbol gets a dark edge (.paleorb), like the ones Themes.compose draws. */
  lookAtOrb() {
    this.orbOf = this.stamp;
    const im = new Image();
    im.onload = () => {
      const cx = document.createElement('canvas').getContext('2d');
      cx.drawImage(im, im.width / 2, im.height / 2, 1, 1, 0, 0, 1, 1);
      document.documentElement.classList.toggle('paleorb', this.light(cx.getImageData(0, 0, 1, 1).data.slice(0, 3)) > 0.3);
    };
    im.src = this.orb('base', 64);
  },
  /* How light a color of the theme, 'rgba(r,g,b,a)', is on black: 0 to 1 (WCAG's relative luminance). */
  light(v) {
    const [r, g, b, a = 1] = (String(v).match(/[\d.]+/g) || [255, 255, 255]).map(Number);
    return [0.2126 * r ** 2.2, 0.7152 * g ** 2.2, 0.0722 * b ** 2.2].reduce((s, x) => s + x) * (a / 255) ** 2.2;
  },
  /* What a message lies on: the theme's two card colors, or none when they do as they are. A card that lets more than a fifth
     of the wallpaper through is too clear for light words over a bright one, so there it is 90% solid, on a dark base. A dark
     card keeps its color, a pale one only a hint of it. */
  messageCards(cards) {
    const rgba = cards.map(v => (String(v).match(/[\d.]+/g) || [0, 0, 0]).map(Number));
    if (!rgba.some(([, , , a]) => a < 0.79)) return [];
    return rgba.map(([r, g, b, a = 1]) => {
      const own = Math.min(a, (0.05 / this.light([r, g, b])) ** 0.45);
      return `rgba(${[[r, 8], [g, 12], [b, 24]].map(([x, base]) => Math.round(x * own + base * (1 - own)))},.9)`;
    });
  },
  /* A color of the theme on top of another one, as [r, g, b]. */
  over(v, under) {
    const [r, g, b, a = 1] = (String(v).match(/[\d.]+/g) || [0, 0, 0]).map(Number);
    return [r, g, b].map((x, i) => x * a + under[i] * (1 - a));
  },
  /* Which words can be read on both of the theme's card colors, over any wallpaper: '' for white ones, 'light' for dark ones.
     'mixed' for neither, as on a card that runs from light to dark: white ones with a dark edge. */
  cardKind(cards, solid) {
    const on = (...u) => cards.map(v => this.light(this.over(v, u)));
    if (solid && Math.min(...on(0, 0, 0)) > 0.45) return 'light';
    return Math.max(...(solid ? on(255, 255, 255) : on(0, 0, 0))) > (solid ? 0.125 : 0.05) ? 'mixed' : '';
  },
  readsOn(word, cards) {
    return cards.map(v => this.over(v, [0, 0, 0])).every(u => (this.light(u) + 0.05) / (this.light(this.over(word, u)) + 0.05) >= 4.5);
  },
  /* The theme's accent as #rrggbb, for the wave and the avatar. */
  accent() {
    const v = this.t && this.t.colors && this.t.colors.accent_gradient_start;
    const m = v && v.match(/rgba?\((\d+),\s*(\d+),\s*(\d+)/);
    return m ? '#' + [m[1], m[2], m[3]].map(x => (+x).toString(16).padStart(2, '0')).join('') : null;
  },
  /* e=1: art that is dark or light all over gets a thin outline (Themes.standOut). A live background's look and the wheel
     have their own. */
  orb(key, size = 256) {
    const own = document.documentElement.classList.contains('pioneer') || document.getElementById('stage').classList.contains('digivice');
    return `/img/orb?t=${enc(this.t ? this.t.id : '')}&k=${enc(key)}&s=${size}&v=${enc(this.stamp)}${own ? '' : '&e=1'}`;
  },
  appOrb(a, size = 256) {
    return `/img/apporb?t=${enc(this.t ? this.t.id : '')}&pkg=${enc(a.pkg)}&cls=${enc(a.cls || '')}&s=${size}&v=${a.updated || 0}${enc(this.stamp)}`;
  },
  /* An app with a themed icon: its own monochrome icon, or a symbol Crosswave knows for it. */
  appThemed(a) { return this.appOrbs && !!(a.mono || a.glyph); },
  /* 'main' (top screen) or 'external' (bottom screen): { url, type }. */
  wall(which) {
    const w = this.on && this.t.wall;
    return w && w[which] ? { url: w[which], type: w[which + 'Type'] || 'image' } : null;
  },
  /* The theme's own animated backgrounds are in use (Theme Background Animation). */
  get animated() { return this.on && this.s.themeAnim !== false; },
  /* The background sets the theme offers (theme.json wallpaper_sets): [{ id, name, walls }]. */
  get sets() { return (this.on && this.t.wallSets) || []; },
  /* The theme's pictures for the first of these wallpaper keys it has some for, else its "all" ones; null for none.
     They come from the set Theme Backgrounds picks (themeWallSet), or from every set taking turns ('all'). */
  walls(keys) {
    if (!this.animated) return null;
    const sets = this.sets.length ? this.sets : [{ walls: this.t.walls || {} }];
    const id = this.s.themeWallSet;
    const use = id === 'all' ? sets : [sets.find(x => x.id === id) || sets[0]];
    const lists = use.map(x => {
      const w = x.walls || {};
      for (const k of keys) if (k && w[k] && w[k].length) return w[k];
      return w.all || [];
    }).filter(l => l.length);
    const out = [];
    for (let i = 0; lists.some(l => i < l.length); i++) for (const l of lists) if (i < l.length) out.push(l[i]);
    return out.length ? out : null;
  },
  /* The video Theme Settings › Live Wallpaper picked (themeLive): { id, name, url }, or null. */
  get live() {
    const id = this.on && this.s.themeLive;
    return (id && id !== 'off' && (this.t.lives || []).find(x => x.id === id)) || null;
  },
  /* The moving light the theme draws over its pictures ('ribbon', 'vibranium'), or '' for none. */
  get wave() { return (this.animated && this.t.wave) || ''; },
};

/* A theme's moving wallpaper (a video or GIF file in a Cocoon theme) is drawn natively behind the page, which leaves
   its own background transparent meanwhile: decoded in both screens' WebViews, these kept the graphics threads the
   screens share busy, and a stalled frame froze the bottom screen. set(url) says whether the native layer took it;
   '' takes it away. */
const NativeWall = {
  on: false,
  set(url) {
    const bridge = window.NativeB || window.Native;
    let ok = false;
    if (url && bridge && bridge.wall) {
      try {
        const u = new URL(url, location.href);
        if (u.pathname === '/theme/file') ok = !!bridge.wall(u.searchParams.get('id') || '', u.searchParams.get('p') || '');
      } catch (e) { ok = false; }
    } else if (this.on && bridge && bridge.wall) {
      bridge.wall('', '');
    }
    this.on = ok;
    document.documentElement.classList.toggle('nativewall', ok);
    return ok;
  },
  /* Whether a wallpaper is one the native layer draws: a video, or a GIF. */
  moving(url, type) {
    if (!url) return false;
    if (type === 'video') return true;
    try { return /\.gif$/i.test(new URL(url, location.href).searchParams.get('p') || ''); } catch (e) { return false; }
  },
};
// A page that loads again (a renderer restart) starts without the layer its last load set up.
try {
  const b = window.NativeB || window.Native;
  if (b && b.wall) b.wall('', '');
} catch (e) { /* not on the Thor */ }

/* A system symbol for the menus: the theme's glass orb, or CrossBar's white symbol. */
function iconGlyph(name, size = 256) {
  if (!Theme.orbs) return glyph(name);
  const k = ORB_FOR[name];
  if (k) return `<img class="orb" decoding="async" src="${Theme.orb(k, size)}">`;
  return `<span class="orbx"><img class="orb" decoding="async" src="${Theme.orb('base', size)}">${glyph(name)}</span>`;
}
