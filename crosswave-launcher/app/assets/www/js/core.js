'use strict';
/* Shared by both screens: DOM and API helpers, the theme (colors, wallpapers, orbs, sounds) and touch gestures. */

const $ = (s, root = document) => root.querySelector(s);
const $$ = (s, root = document) => Array.from(root.querySelectorAll(s));
const el = (tag, cls, html) => {
  const e = document.createElement(tag);
  if (cls) e.className = cls;
  if (html != null) e.innerHTML = html;
  return e;
};
const esc = s => String(s == null ? '' : s).replace(/[&<>"']/g,
  c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
const clamp = (v, a, b) => Math.max(a, Math.min(b, v));
const setText = (e, v) => { if (e && e.textContent !== v) e.textContent = v; };
const sleep = ms => new Promise(r => setTimeout(r, ms));
const enc = encodeURIComponent;

const PAGE = location.pathname.includes('bottom') ? 'bottom' : 'top';
const ON_DEVICE = typeof window.Native !== 'undefined' || typeof window.NativeB !== 'undefined';
const stub = name => new Proxy({}, {
  get: (_, fn) => (...args) => { console.log('[' + name + ']', fn, ...args); return fn === 'quick' ? '{}' : fn === 'shortcuts' ? '[]' : ''; },
});
const Native = window.Native || stub('native');
const NativeB = window.NativeB || stub('nativeB');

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
window.addEventListener('error', e => Api.log('error[' + PAGE + ']: ' + e.message + ' @' + e.filename + ':' + e.lineno));
window.addEventListener('unhandledrejection', e => Api.log('rejection[' + PAGE + ']: ' + (e.reason && (e.reason.stack || e.reason))));

const Fmt = {
  played(ms) {
    if (!ms || ms < 60000) return '';
    const h = ms / 3600000;
    if (h >= 1) return (h >= 10 ? Math.round(h) : h.toFixed(1)).toString().replace(/\.0$/, '') + 'h';
    return Math.round(ms / 60000) + 'm';
  },
  playedLong(ms) {
    if (!ms || ms < 60000) return 'Not played yet';
    const h = Math.floor(ms / 3600000), m = Math.round(ms % 3600000 / 60000);
    return h ? `${h} hr ${m} min` : `${m} min`;
  },
  ago(ts) {
    if (!ts) return '';
    const d = (Date.now() - ts) / 1000;
    if (d < 60) return 'now';
    if (d < 3600) return Math.floor(d / 60) + 'm';
    if (d < 86400) return Math.floor(d / 3600) + 'h';
    if (d < 86400 * 7) return Math.floor(d / 86400) + 'd';
    return Math.floor(d / (86400 * 7)) + 'w';
  },
  agoLong(ts) {
    if (!ts) return '';
    const d = (Date.now() - ts) / 1000;
    if (d < 60) return 'just now';
    if (d < 3600) return Math.floor(d / 60) + ' min ago';
    if (d < 86400) { const h = Math.floor(d / 3600); return h + (h === 1 ? ' hour ago' : ' hours ago'); }
    const days = Math.floor(d / 86400);
    if (days < 30) return days + (days === 1 ? ' day ago' : ' days ago');
    return new Date(ts).toLocaleDateString();
  },
  clock(d, h24) {
    const m = String(d.getMinutes()).padStart(2, '0');
    if (h24) return `${String(d.getHours()).padStart(2, '0')}:${m}`;
    const h = d.getHours() % 12 || 12;
    return `${h}:${m} ${d.getHours() >= 12 ? 'PM' : 'AM'}`;
  },
  plural(n, one, many) { return n + ' ' + (n === 1 ? one : (many || one + 's')); },
};

/* A white symbol from www/glyphs, drawn with CSS so it takes the text color. */
const glyph = (name, cls = '') => `<i class="gl ${cls}" style="-webkit-mask-image:url(glyphs/${name}.png)"></i>`;

/* ---------- theme ---------- */
const Theme = {
  t: null,
  stamp: '',
  /* Cocoon colors arrive as rgba() strings; CSS custom properties carry them to every rule. */
  apply(t) {
    this.t = t;
    this.stamp = t.id + '@' + t.stamp;
    const c = t.colors || {}, s = t.settings || {}, root = document.documentElement.style;
    const map = {
      bg0: 'background_gradient_start', bg1: 'background_gradient_end', card0: 'card_gradient_start',
      card1: 'card_gradient_end', text: 'text_primary', text2: 'text_secondary', tint: 'icon_tint',
      tile: 'tile_background', border: 'tile_border', off0: 'toggle_off_gradient_start', off1: 'toggle_off_gradient_end',
      thumb0: 'toggle_thumb_gradient_start', thumb1: 'toggle_thumb_gradient_end', shadow: 'drop_shadow',
      ok: 'success', warn: 'warning', divider: 'divider', acc0: 'accent_gradient_start', acc1: 'accent_gradient_end',
      glow: 'accent_glow', sel0: 'selection_gradient_start', sel1: 'selection_gradient_end',
    };
    for (const [k, v] of Object.entries(map)) if (c[v]) root.setProperty('--' + k, c[v]);
    const num = (v, d) => typeof v === 'number' && isFinite(v) ? v : d;
    root.setProperty('--round', (num(s.icon_roundness, 0.5) * 100) + '%');
    root.setProperty('--iscale', num(s.icon_scale, 0.96));
    root.setProperty('--hscale', clamp(num(s.hover_scale, 0.9), 0.75, 1.1));
    root.setProperty('--hl', (5 + 7 * num(s.highlight_thickness, 0.7)).toFixed(1) + 'px');
    document.documentElement.dataset.mode = (t.mode || 'OLED').toLowerCase();
    document.documentElement.classList.toggle('glass', s.glass_on_tiles !== false && s.surface_material !== 'SOLID');
    document.documentElement.classList.toggle('dock-top', !!s.dock_on_top);
    Sound.load(t);
  },
  orb(key, size = 256) { return `/img/orb?t=${enc(this.t ? this.t.id : '')}&k=${enc(key)}&s=${size}&v=${enc(this.stamp)}`; },
  appOrb(a, size = 256) {
    return `/img/apporb?t=${enc(this.t ? this.t.id : '')}&pkg=${enc(a.pkg)}&cls=${enc(a.cls || '')}&s=${size}&v=${a.updated || 0}${enc(this.stamp)}`;
  },
  /* A wallpaper into a host element: an image, or a muted looping video. */
  wall(host, url, type) {
    if (!host) return;
    if (host.dataset.src === url) return;
    host.dataset.src = url || '';
    host.innerHTML = '';
    if (!url) return;
    let m;
    if (type === 'video') {
      m = el('video');
      Object.assign(m, { muted: true, loop: true, autoplay: true, playsInline: true });
      m.setAttribute('muted', '');
      m.src = url;
      m.play().catch(() => {});
    } else {
      m = el('img');
      m.decoding = 'async';
      m.src = url;
    }
    host.appendChild(m);
  },
  /* The hero for a folder or symbol: the theme's own picture, else null (the page composes one). */
  hero(name) {
    const t = this.t;
    if (!t) return null;
    if (t.heroes && t.heroes[name]) return t.heroes[name];
    if (t.smart && t.smart[name] && t.smart[name].hero) return t.smart[name].hero;
    return null;
  },
};

/* ---------- sounds ---------- */
/* The theme's interface sounds (Cocoon's names), decoded once; a missing one falls back to Crosswave's,
   then to a soft synthesized blip. */
const SOUND_FOR = {
  move: 'navigate', ok: 'select', open: 'folder_open', close: 'folder_close', back: 'back', launch: 'launch',
  error: 'error', pop: 'pop', notify: 'notification', up: 'slider_increase', down: 'slider_decrease',
  pick: 'reorder_pickup', place: 'reorder_place', edit: 'open_edit', swap: 'screen_swap',
};
const SOUND_FALLBACK = { notification: 'pop', slider_increase: 'navigate', slider_decrease: 'navigate',
  reorder_pickup: 'select', reorder_place: 'select', open_edit: 'pop', screen_swap: 'folder_open' };
const Sound = {
  ctx: null, gain: null, on: true, vol: 0.55, bufs: {}, urls: {}, base: {}, idle: 0, last: {},
  init() {
    try {
      this.ctx = new (window.AudioContext || window.webkitAudioContext)();
      this.gain = this.ctx.createGain();
      this.gain.connect(this.ctx.destination);
    } catch (e) { this.ctx = null; }
  },
  setVol(v) { this.vol = v; if (this.gain) this.gain.gain.value = v; },
  async load(t) {
    if (!this.ctx) return;
    this.urls = Object.assign({}, this.base, (t && t.sounds) || {});
    this.bufs = {};
    const v = (t && typeof t.sfxVolume === 'number' ? t.sfxVolume : 0.55);
    this.themeVol = v;
    this.setVol(v * this.userVol);
  },
  userVol: 1,
  async buf(name) {
    if (this.bufs[name]) return this.bufs[name];
    const u = this.urls[name];
    if (!u) return null;
    const p = fetch(u).then(r => r.arrayBuffer()).then(b => this.ctx.decodeAudioData(b)).catch(() => null);
    this.bufs[name] = p;
    return p;
  },
  async play(what) {
    if (!this.on || !this.ctx) return;
    const now = performance.now();
    if (this.last[what] && now - this.last[what] < 35) return;
    this.last[what] = now;
    if (this.ctx.state === 'suspended') this.ctx.resume();
    // A running AudioContext keeps the audio hardware awake even in silence.
    clearTimeout(this.idle);
    this.idle = setTimeout(() => this.ctx.suspend(), 4000);
    let name = SOUND_FOR[what] || what;
    if (!this.urls[name] && SOUND_FALLBACK[name]) name = SOUND_FALLBACK[name];
    const b = await this.buf(name);
    if (b) {
      const s = this.ctx.createBufferSource();
      s.buffer = b;
      s.connect(this.gain);
      s.start();
      return;
    }
    this.blip(what === 'error' ? 220 : what === 'back' || what === 'close' ? 900 : 1600);
  },
  blip(freq) {
    const c = this.ctx, o = c.createOscillator(), g = c.createGain(), t = c.currentTime + 0.005;
    o.frequency.setValueAtTime(freq, t);
    g.gain.setValueAtTime(0.0001, t);
    g.gain.exponentialRampToValueAtTime(0.05, t + 0.005);
    g.gain.exponentialRampToValueAtTime(0.0001, t + 0.09);
    o.connect(g);
    g.connect(this.gain);
    o.start(t);
    o.stop(t + 0.12);
  },
};

/* ---------- touch ---------- */
/* One finger on an element: tap, long press, or a drag that picks its axis after 12 px. Mouse works too,
   for testing on a desktop. Handlers get (e, info) with the start point, offsets and release velocity. */
function gesture(target, h) {
  let st = null;
  const LONG = 520, SLOP = 12;
  const down = e => {
    // Nested handlers (the quick panel inside the bottom page): the innermost owns the touch; capturing it again
    // further out would take the release away from it.
    if (st || e.button > 0 || e.cwClaimed) return;
    e.cwClaimed = true;
    st = { x: e.clientX, y: e.clientY, t: performance.now(), id: e.pointerId, axis: null, long: false, moved: false,
      pts: [[e.clientX, e.clientY, performance.now()]], target: e.target };
    try { target.setPointerCapture(e.pointerId); } catch (_) {}
    if (h.down) h.down(e, st);
    st.timer = setTimeout(() => {
      if (!st || st.axis) return;
      st.long = true;
      if (h.long) h.long(e, st);
    }, LONG);
  };
  const move = e => {
    if (!st || e.pointerId !== st.id) return;
    const dx = e.clientX - st.x, dy = e.clientY - st.y;
    st.pts.push([e.clientX, e.clientY, performance.now()]);
    if (st.pts.length > 8) st.pts.shift();
    if (!st.axis && (Math.abs(dx) > SLOP || Math.abs(dy) > SLOP)) {
      st.axis = Math.abs(dx) >= Math.abs(dy) ? 'x' : 'y';
      clearTimeout(st.timer);
      if (st.long) st.axis = 'long-' + st.axis;
      if (h.start) h.start(e, st);
    }
    if (st.axis && h.drag) h.drag(e, Object.assign(st, { dx, dy }));
  };
  const up = e => {
    if (!st || e.pointerId !== st.id) return;
    clearTimeout(st.timer);
    const s = st;
    st = null;
    const p = s.pts, a = p[0], b = p[p.length - 1], dt = Math.max(1, b[2] - a[2]);
    s.vx = (b[0] - a[0]) / dt;
    s.vy = (b[1] - a[1]) / dt;
    s.dx = e.clientX - s.x;
    s.dy = e.clientY - s.y;
    // With the pointer captured, the release is reported on the captured element; handlers want what was touched.
    const ev = { clientX: e.clientX, clientY: e.clientY, pointerId: e.pointerId, type: e.type, target: s.target };
    if (e.type === 'pointercancel') { if (h.cancel) h.cancel(ev, s); return; }
    if (!s.axis && !s.long) { if (h.tap) h.tap(ev, s); }
    else if (s.axis && h.end) h.end(ev, s);
    else if (s.long && h.longUp) h.longUp(ev, s);
  };
  target.addEventListener('pointerdown', down);
  target.addEventListener('pointermove', move);
  target.addEventListener('pointerup', up);
  target.addEventListener('pointercancel', up);
}

/* Clock text for both screens, honoring the 24-hour setting. */
const Clock = { h24: false, text() { return Fmt.clock(new Date(), this.h24); } };

/* Status icons as small inline symbols. */
const STATUS = {
  wifi(level, max, on) {
    const n = !on ? -1 : max ? Math.round(clamp(level / max, 0, 1) * 3) : 3;
    const arc = (r, i) => `<path d="M${12 - r} ${17 - r * 0.15}a${r} ${r} 0 0 1 ${2 * r} 0" fill="none" stroke-width="2.4" stroke-linecap="round" stroke="currentColor" opacity="${i <= n ? 1 : 0.28}"/>`;
    return `<svg viewBox="0 0 24 24" class="si">${arc(9, 3)}${arc(6, 2)}${arc(3, 1)}<circle cx="12" cy="18.5" r="1.7" fill="currentColor" opacity="${n >= 0 ? 1 : 0.28}"/>${on ? '' : '<path d="M4 4l16 16" stroke="currentColor" stroke-width="2.2" stroke-linecap="round"/>'}</svg>`;
  },
  battery(pct, charging) {
    const w = Math.round(clamp(pct, 0, 100) / 100 * 13);
    const col = pct <= 15 && !charging ? '#ff6b6b' : charging ? 'var(--ok)' : 'currentColor';
    return `<svg viewBox="0 0 26 24" class="si bat"><rect x="1.5" y="6" width="19" height="12" rx="3.2" fill="none" stroke="currentColor" stroke-width="2"/><rect x="21.5" y="9.5" width="2.6" height="5" rx="1" fill="currentColor"/><rect x="4" y="8.5" width="${w}" height="7" rx="1.6" fill="${col}"/>${charging ? '<path d="M12.2 7.4l-3.4 5.4h3l-1.2 4 3.6-5.6h-3z" fill="#fff" stroke="#000" stroke-width=".6"/>' : ''}</svg>`;
  },
};
