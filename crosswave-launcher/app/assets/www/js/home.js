'use strict';
/* The top screen's home: rows of glass icons (Game, Apps, Network, Media and the user's own), and the dock.
   The selection moves the same way by d-pad, stick, tap and swipe; the bottom screen follows it. */

const G = { TILE: 216, PITCH: 278, X0: 72, TOP: 58, LABEL: 44, ROW_H: 282, ROWS: 3, COLS: 6, ANCHOR: 3, DOCK: 84, DOCK_GAP: 26 };
const ROW_TYPES = {
  game: { name: 'Game', key: 'folder:game', kinds: ['game'] },
  apps: { name: 'Apps', key: 'glyph:apps', kinds: ['app'] },
  network: { name: 'Network', key: 'folder:web', kinds: ['network', 'social'] },
  media: { name: 'Media', key: 'folder:video', kinds: ['video', 'music', 'photo'] },
};
const ROW_GLYPHS = ['game', 'apps', 'web', 'social', 'video', 'music', 'photos', 'star', 'settings', 'tv', 'chat', 'files'];
const SYS = {
  'sys:allapps': { title: 'All Apps', key: 'glyph:allapps', sub: 'Every app on this device' },
  'sys:search': { title: 'Search', key: 'glyph:search', sub: 'Apps, games and settings' },
  'sys:settings': { title: 'Crosswave Settings', key: 'folder:settings', sub: 'Themes, rows, screens and notifications' },
  'sys:emulators': { title: 'Emulators', key: 'smart:emulators', sub: 'Emulator apps' },
  'sys:log': { title: 'Play Log', key: 'glyph:log', sub: 'Playtime and launches for every app and game' },
  'sys:shots': { title: 'Screenshots', key: 'glyph:shots', sub: 'Your screenshots, by game' },
  'sys:themes': { title: 'Themes', key: 'glyph:themes', sub: 'Wallpapers, icons, sounds and stick lights' },
  'sys:quick': { title: 'Quick Menu', key: 'glyph:quick', sub: 'Wi-Fi, Bluetooth, brightness and notifications' },
};
const DOCK_DEFAULT = ['com.google.android.youtube', 'com.android.chrome', 'dev.anideck.app', 'com.android.vending',
  'com.android.settings', 'org.mozilla.firefox', 'com.opera.browser'];
const KIND_LABEL = { game: 'Android Game', emulator: 'Emulator', video: 'Video App', music: 'Music App', photo: 'Photos App',
  social: 'Social App', network: 'Network App', app: 'Android App' };

const Data = {
  d: null, apps: {}, games: {}, plats: {}, byPlat: {}, hidden: new Set(), labels: {}, badges: {},
  set(d) {
    this.d = d;
    this.apps = {};
    for (const a of d.apps || []) this.apps[a.pkg] = a;
    this.games = {};
    this.byPlat = {};
    for (const g of d.games || []) {
      this.games[g.id] = g;
      (this.byPlat[g.platform] = this.byPlat[g.platform] || []).push(g);
    }
    this.plats = {};
    for (const p of d.platforms || []) this.plats[p.id] = p;
    const s = d.settings || {};
    this.hidden = new Set(s.hidden || []);
    this.labels = s.labels || {};
    this.badges = d.badges || {};
  },
  label(a) { return this.labels[a.pkg] || a.label; },
  emulators() { return Object.values(this.apps).filter(a => a.kind === 'emulator' && !this.hidden.has(a.pkg)); },
  history(key) { return (this.d && this.d.history && this.d.history[key]) || {}; },
};

/* ---------- items ---------- */
function appIcon(a, size = 192) {
  if (Settings.get('themedIcons') && (a.mono || a.glyph)) return { icon: Theme.appOrb(a), orb: true };
  return { icon: `/img/app?pkg=${enc(a.pkg)}&cls=${enc(a.cls || '')}&v=${a.updated || 0}`, orb: false };
}

function gameArt(g) {
  const a = g.art || {};
  const sized = (u, w) => u ? u + '&w=' + w : null;
  return {
    icon: sized(a.cocoon_icon || a.icon || a.cocoon_boxart || a.boxart || a.cocoon_cover || a.titlescreen || a.snap, 320),
    hero: sized(a.cocoon_hero || a.cocoon_fanart || a.hero || a.cocoon_screenshot_title || a.snap || a.titlescreen || a.cocoon_screenshot_gameplay, 1280),
    logo: sized(a.cocoon_logo, 900),
    boxart: sized(a.cocoon_boxart || a.boxart || a.cocoon_cover, 600),
  };
}

const Items = {
  get(id) {
    if (!id) return null;
    if (id.startsWith('app:')) {
      const a = Data.apps[id.slice(4)];
      if (!a || Data.hidden.has(a.pkg)) return null;
      const ic = appIcon(a);
      const h = Data.history('app:' + a.pkg);
      return { id, type: 'app', pkg: a.pkg, cls: a.cls, app: a, title: Data.label(a), sub: KIND_LABEL[a.kind] || 'Android App',
        icon: ic.icon, orb: ic.orb, badge: Settings.get('badges') ? Data.badges[a.pkg] || 0 : 0,
        played: Math.max(a.fgTime || 0, h.time || 0), last: Math.max(a.lastUsed || 0, h.last || 0), system: a.system };
    }
    if (id.startsWith('plat:')) {
      const p = Data.plats[id.slice(5)], list = Data.byPlat[id.slice(5)] || [];
      if (!p || !list.length) return null;
      return { id, type: 'folder', folder: 'plat', plat: p.id, title: p.name, sub: Fmt.plural(list.length, 'game')
        + (p.emulator ? ' · ' + p.emulator : ''), icon: Theme.orb('plat:' + p.id), orb: true, heroName: p.id };
    }
    if (id.startsWith('game:')) {
      const g = Data.games[id.slice(5)];
      if (!g) return null;
      const p = Data.plats[g.platform] || {}, art = gameArt(g), h = Data.history(id);
      return { id, type: 'game', game: g, title: g.title, sub: p.name || g.platform, icon: art.icon || Theme.orb('plat:' + g.platform),
        orb: !art.icon, art, played: h.time || 0, last: h.last || 0, plat: g.platform };
    }
    if (id === 'sys:emulators') {
      const n = Data.emulators().length;
      if (!n) return null;
      return { id, type: 'sys', title: 'Emulators', sub: Fmt.plural(n, 'emulator'), icon: Theme.orb('smart:emulators'), orb: true, heroName: 'emulators' };
    }
    if (SYS[id]) {
      const s = SYS[id];
      return { id, type: 'sys', title: s.title, sub: s.sub, icon: Theme.orb(s.key), orb: true, heroName: s.key.split(':')[1] };
    }
    return null;
  },
  header(row) {
    const n = row.items.map(i => Items.get(i)).filter(Boolean).length;
    return { id: 'row:' + row.id, type: 'row', row, title: row.name, sub: Fmt.plural(n, 'item'), icon: Theme.orb(row.key), orb: true,
      heroName: row.key.split(':')[1] };
  },
};

/* ---------- layout (kept in settings.home) ---------- */
const Layout = {
  L: null,
  load(saved) {
    this.L = saved && saved.v === 1 && Array.isArray(saved.rows) ? saved : this.fresh();
    for (const r of this.L.rows) {
      r.items = r.items || [];
      if (!r.key) r.key = (ROW_TYPES[r.type] || {}).key || 'glyph:star';
      if (!r.sort) r.sort = 'manual';
    }
    if (!Array.isArray(this.L.dock)) this.L.dock = [];
    if (!Array.isArray(this.L.known)) this.L.known = [];
    this.place();
  },
  fresh() {
    // Apps stays alphabetical as apps come and go; the others keep the order they're given.
    return { v: 1, rows: Object.entries(ROW_TYPES).map(([id, t]) => ({ id, type: id, name: t.name, key: t.key, items: [], sort: id === 'apps' ? 'name' : 'manual' })),
      dock: [], known: [] };
  },
  row(id) { return this.L.rows.find(r => r.id === id); },
  rowFor(kind) {
    for (const r of this.L.rows) if (r.type && ROW_TYPES[r.type] && ROW_TYPES[r.type].kinds.includes(kind)) return r;
    return this.row('apps') || this.L.rows[0];
  },
  /* New apps, platforms that now have games, and Crosswave's own items go to their rows once; after that
     the user's arrangement stands. Uninstalled apps leave the rows and the dock. */
  place() {
    const L = this.L, known = new Set(L.known);
    let changed = false;
    const fresh = known.size === 0;
    const game = this.row('game');
    const insertGame = id => {
      if (!game) return;
      const sysAt = game.items.findIndex(i => i.startsWith('sys:'));
      if (id.startsWith('plat:')) {
        const lastPlat = game.items.reduce((at, i, k) => i.startsWith('plat:') ? k : at, -1);
        game.items.splice(lastPlat + 1, 0, id);
      } else if (sysAt >= 0 && !id.startsWith('sys:')) game.items.splice(sysAt, 0, id);
      else game.items.push(id);
    };
    const plats = Object.keys(Data.byPlat).filter(p => Data.plats[p]);
    const order = (Data.d.platforms || []).map(p => p.id);
    plats.sort((a, b) => order.indexOf(a) - order.indexOf(b));
    for (const p of plats) {
      if (known.has('plat:' + p)) continue;
      known.add('plat:' + p);
      insertGame('plat:' + p);
      changed = true;
    }
    const apps = Object.values(Data.apps);
    if (fresh) apps.sort((a, b) => a.kind === 'game' && b.kind === 'game' ? (b.lastUsed || 0) - (a.lastUsed || 0) : 0);
    for (const a of apps) {
      if (known.has(a.pkg)) continue;
      known.add(a.pkg);
      changed = true;
      if (Data.hidden.has(a.pkg) || a.kind === 'emulator') continue;
      const r = this.rowFor(a.kind);
      if (r === game) insertGame('app:' + a.pkg);
      else if (r) r.items.push('app:' + a.pkg);
    }
    for (const s of ['sys:emulators', 'sys:log', 'sys:shots']) {
      if (known.has(s)) continue;
      known.add(s);
      if (game) game.items.push(s);
      changed = true;
    }
    if (!known.has('dock')) {
      known.add('dock');
      L.dock = DOCK_DEFAULT.filter(p => Data.apps[p]).slice(0, 5).map(p => 'app:' + p);
      changed = true;
    }
    const gone = id => id.startsWith('app:') && !Data.apps[id.slice(4)];
    for (const r of L.rows) {
      const before = r.items.length;
      r.items = r.items.filter(i => !gone(i));
      if (r.items.length !== before) changed = true;
    }
    const db = L.dock.length;
    L.dock = L.dock.filter(i => !gone(i));
    if (L.dock.length !== db) changed = true;
    for (const p of [...known]) if (!p.includes(':') && p !== 'dock' && !Data.apps[p]) { known.delete(p); changed = true; }
    L.known = [...known];
    if (changed) this.save();
  },
  save() {
    clearTimeout(this.timer);
    this.timer = setTimeout(() => Settings.set({ home: this.L }), 300);
  },
  /* A row's items in display order (its sort), without missing or hidden ones. */
  items(row) {
    let list = row.items.map(i => Items.get(i)).filter(Boolean);
    const by = {
      recent: (a, b) => (b.last || 0) - (a.last || 0),
      name: (a, b) => a.title.localeCompare(b.title, undefined, { sensitivity: 'base' }),
      played: (a, b) => (b.played || 0) - (a.played || 0),
    }[row.sort];
    if (by) list = list.slice().sort(by);
    return list;
  },
  moveTo(id, rowId, at) {
    for (const r of this.L.rows) r.items = r.items.filter(i => i !== id);
    const r = this.row(rowId);
    if (!r) return;
    if (at == null || at > r.items.length) r.items.push(id);
    else r.items.splice(Math.max(0, at), 0, id);
    this.save();
  },
  removeFromRows(id) {
    for (const r of this.L.rows) r.items = r.items.filter(i => i !== id);
    this.save();
  },
  rowsOf(id) { return this.L.rows.filter(r => r.items.includes(id)).map(r => r.id); },
  addRow(name, key) {
    const id = 'u' + Date.now().toString(36);
    this.L.rows.push({ id, name, key: key || 'glyph:star', items: [], sort: 'manual' });
    this.save();
    return id;
  },
};

/* ---------- the home view ---------- */
const Home = {
  el: null, rowsEl: null, dockEl: null, cursor: null,
  rows: [],       // visible rows: { row, list: [header, ...items], el, strip, px }
  dock: [],       // dock items
  r: 0, c: {}, v: 0, d: 0,
  moving: null,   // { id, rowId } while an item is being moved
  idleTimer: 0,

  init() {
    this.el = $('#home');
    this.rowsEl = $('#rows');
    this.dockEl = $('#dock');
    this.cursor = $('#cursor');
    gesture(this.el, {
      down: (e, s) => this.touchDown(e, s),
      tap: (e, s) => this.touchTap(e, s),
      long: (e, s) => this.touchLong(e, s),
      start: (e, s) => this.touchStart(e, s),
      drag: (e, s) => this.touchDrag(e, s),
      end: (e, s) => this.touchEnd(e, s),
      cancel: (e, s) => this.touchEnd(e, s),
    });
  },

  /* Rebuilds the rows from the layout, keeping the selection on the same item. */
  build() {
    const keep = this.focused();
    const keepId = keep && keep.id;
    this.rows = [];
    this.rowsEl.innerHTML = '';
    const visible = Layout.L.rows.filter(r => !r.hidden);
    visible.forEach((row, k) => {
      const list = [Items.header(row), ...Layout.items(row)];
      const e = el('div', 'row');
      e.style.top = (G.TOP + k * G.ROW_H) + 'px';
      const label = el('div', 'label');
      label.textContent = row.name;
      if (!Settings.get('rowLabels')) label.style.display = 'none';
      const strip = el('div', 'strip');
      list.forEach((it, i) => strip.appendChild(this.tile(it, i)));
      e.append(label, strip);
      this.rowsEl.appendChild(e);
      const R = { row, list, el: e, strip, px: 0 };
      this.rows.push(R);
    });
    this.dock = ['sys:allapps', ...Layout.L.dock, 'sys:search', ...(Settings.single() ? ['sys:quick'] : []), 'sys:settings']
      .map(i => Items.get(i)).filter(Boolean);
    this.dockEl.innerHTML = '';
    this.dock.forEach((it, i) => {
      const t = this.tile(it, i, true);
      this.dockEl.appendChild(t);
    });
    this.dockEl.style.width = (this.dock.length * G.DOCK + (this.dock.length - 1) * G.DOCK_GAP) + 'px';
    // Put the selection back where it was.
    let found = false;
    if (keepId) {
      if (this.r < this.rows.length) {
        const i = this.rows[this.r].list.findIndex(x => x.id === keepId);
        if (i >= 0) { this.c[this.r] = i; found = true; }
      }
      if (!found) {
        for (let k = 0; k < this.rows.length && !found; k++) {
          const i = this.rows[k].list.findIndex(x => x.id === keepId);
          if (i >= 0) { this.r = k; this.c[k] = i; found = true; }
        }
      }
      if (!found && this.r >= this.rows.length) {
        const i = this.dock.findIndex(x => x.id === keepId);
        if (i >= 0) { this.d = i; found = true; }
      }
    }
    if (!found && keep == null) {
      // First open: the first item of the first row, as Cocoon starts on its first tile.
      this.r = 0;
      this.c = { 0: this.rows[0] && this.rows[0].list.length > 1 ? 1 : 0 };
    }
    this.r = clamp(this.r, 0, this.rows.length);
    if (this.r === this.rows.length && !this.dock.length) this.r = Math.max(0, this.rows.length - 1);
    this.d = clamp(this.d, 0, Math.max(0, this.dock.length - 1));
    for (let k = 0; k < this.rows.length; k++) {
      this.c[k] = clamp(this.c[k] || 0, 0, this.rows[k].list.length - 1);
      this.scrollRow(k, false);
    }
    this.layoutRows(false);
    this.paint(false);
  },

  tile(it, i, dock) {
    const t = el('div', 'tile' + (it.orb ? ' orb' : '') + (dock ? ' dk' : ''));
    t.dataset.i = i;
    t.style.left = (dock ? i * (G.DOCK + G.DOCK_GAP) : G.X0 + i * G.PITCH) + 'px';
    const ic = el('div', 'ic');
    const img = el('img');
    img.loading = 'lazy';
    img.decoding = 'async';
    img.draggable = false;
    img.src = it.icon;
    img.onerror = () => { img.onerror = null; if (it.type === 'app') img.src = `/img/app?pkg=${enc(it.pkg)}&cls=${enc(it.cls || '')}`; };
    ic.appendChild(img);
    t.appendChild(ic);
    if (it.badge) {
      const b = el('div', 'badge');
      b.textContent = it.badge > 99 ? '99+' : it.badge;
      t.appendChild(b);
    }
    if (it.plat && Theme.t && Theme.t.overlays && Theme.t.overlays[it.plat] && it.type === 'game' && !it.orb) {
      const ov = el('img', 'overlay');
      ov.src = Theme.t.overlays[it.plat].overlay;
      t.appendChild(ov);
    }
    return t;
  },

  /* Badge counts changed (a notification came or went). */
  badges(counts) {
    Data.badges = counts || {};
    const paintRow = (list, container) => list.forEach((it, i) => {
      if (it.type !== 'app') return;
      const n = Settings.get('badges') ? Data.badges[it.pkg] || 0 : 0;
      it.badge = n;
      const t = container.children[i];
      if (!t) return;
      let b = t.querySelector('.badge');
      if (!n) { if (b) b.remove(); return; }
      if (!b) { b = el('div', 'badge'); t.appendChild(b); }
      b.textContent = n > 99 ? '99+' : n;
    });
    this.rows.forEach(R => paintRow(R.list, R.strip));
    paintRow(this.dock, this.dockEl);
  },

  focused() {
    if (this.r < this.rows.length) {
      const R = this.rows[this.r];
      return R ? R.list[this.c[this.r] || 0] : null;
    }
    return this.dock[this.d] || null;
  },

  /* Cocoon keeps the selection within the first four columns while more items follow it. After a swipe
     the ring may sit further right; then the row scrolls one step at a time and the ring stays put. */
  scrollRow(k, animate = true, prevCol = null) {
    const R = this.rows[k];
    if (!R) return;
    const n = R.list.length, c = this.c[k] || 0;
    const maxSc = Math.max(0, n - G.COLS);
    let sc = Math.round(R.px / G.PITCH);
    const hi = clamp(Math.max(G.ANCHOR, prevCol == null ? G.ANCHOR : prevCol), G.ANCHOR, G.COLS - 1);
    const lo = clamp(Math.min(1, prevCol == null ? 1 : prevCol), 0, 1);
    if (c - sc > hi) sc = c - hi;
    if (c - sc < lo) sc = c - lo;
    sc = clamp(sc, 0, maxSc);
    this.setPx(k, sc * G.PITCH, animate);
  },
  setPx(k, px, animate) {
    const R = this.rows[k];
    R.px = px;
    R.strip.style.transition = animate ? '' : 'none';
    R.strip.style.transform = `translate3d(${-px}px,0,0)`;
    if (!animate) void R.strip.offsetWidth;
  },
  maxPx(k) { return Math.max(0, this.rows[k].list.length - G.COLS) * G.PITCH; },

  /* Three rows fit above the dock; the focused row stays in view. */
  layoutRows(animate = true) {
    if (this.r < this.rows.length) {
      if (this.r < this.v) this.v = this.r;
      if (this.r > this.v + G.ROWS - 1) this.v = this.r - G.ROWS + 1;
    }
    this.v = clamp(this.v, 0, Math.max(0, this.rows.length - G.ROWS));
    this.rowsEl.style.transition = animate ? '' : 'none';
    this.rowsEl.style.transform = `translate3d(0,${-this.v * G.ROW_H}px,0)`;
    this.rows.forEach((R, k) => R.el.classList.toggle('off', k < this.v || k >= this.v + G.ROWS));
  },

  /* Moves the ring to the focused tile and tells the bottom screen. */
  paint(animate = true) {
    $$('.tile.focus', this.el).forEach(t => t.classList.remove('focus'));
    this.rows.forEach((R, k) => R.el.classList.toggle('cur', k === this.r));
    const t = this.focusedTile();
    if (t) t.classList.add('focus');
    this.placeCursor(animate);
    App.changed();
  },
  focusedTile() {
    if (this.r < this.rows.length) {
      const R = this.rows[this.r];
      return R && R.strip.children[this.c[this.r] || 0];
    }
    return this.dockEl.children[this.d];
  },
  /* Where the focused tile sits on screen. */
  focusRect() {
    if (this.r < this.rows.length) {
      const R = this.rows[this.r];
      const x = G.X0 + (this.c[this.r] || 0) * G.PITCH - R.px;
      const y = G.TOP + (this.r - this.v) * G.ROW_H + G.LABEL;
      return { x, y, w: G.TILE, h: G.TILE };
    }
    const rect = this.dockEl.getBoundingClientRect();
    return { x: rect.left + this.d * (G.DOCK + G.DOCK_GAP), y: rect.top, w: G.DOCK, h: G.DOCK };
  },
  placeCursor(animate) {
    const f = this.focusRect();
    const c = this.cursor;
    c.style.transition = animate ? '' : 'none';
    c.style.transform = `translate3d(${f.x}px,${f.y}px,0)`;
    c.style.width = f.w + 'px';
    c.style.height = f.h + 'px';
    c.classList.toggle('small', f.w < 120);
    c.classList.toggle('hide', !this.focused());
    if (!animate) void c.offsetWidth;
    this.wake();
  },
  /* The ring's shimmer and pulse rest after a while without input. */
  wake() {
    document.documentElement.classList.remove('idle');
    clearTimeout(this.idleTimer);
    this.idleTimer = setTimeout(() => document.documentElement.classList.add('idle'), 25000);
  },

  /* fromTouch: the icon was tapped where it is, so the row only scrolls if that icon is cut off at the edge. */
  setFocus(r, c, sound = true, fromTouch = false) {
    const changed = r !== this.r || (r < this.rows.length ? c !== this.c[r] : c !== this.d);
    if (r < this.rows.length) {
      const sc = Math.round(this.rows[r].px / G.PITCH);
      const prevCol = fromTouch ? c - sc : r === this.r ? (this.c[r] || 0) - sc : null;
      this.r = r;
      this.c[r] = clamp(c, 0, this.rows[r].list.length - 1);
      this.scrollRow(r, true, prevCol);
    } else {
      this.r = this.rows.length;
      this.d = clamp(c, 0, this.dock.length - 1);
    }
    this.layoutRows();
    this.paint();
    if (changed && sound) Sound.play('move');
    return changed;
  },

  /* The column in another row nearest on screen to the current selection. */
  nearest(k) {
    const f = this.focusRect();
    const R = this.rows[k];
    const cx = f.x + f.w / 2 + R.px - G.X0 - G.TILE / 2;
    return clamp(Math.round(cx / G.PITCH), 0, R.list.length - 1);
  },

  key(k, repeat) {
    if (this.moving) return this.moveKey(k);
    const inDock = this.r >= this.rows.length;
    switch (k) {
      case 'left':
      case 'right': {
        const d = k === 'left' ? -1 : 1;
        if (inDock) {
          if (!this.setFocus(this.rows.length, this.d + d)) Sound.play('move');
        } else if (!this.setFocus(this.r, (this.c[this.r] || 0) + d) && !repeat) Sound.play('move');
        return true;
      }
      case 'up':
        if (inDock) {
          if (!this.rows.length) return true;
          const k = this.lastRowInView();
          this.setFocus(k, this.nearest(k));
        } else if (this.r > 0) this.setFocus(this.r - 1, this.nearest(this.r - 1));
        return true;
      case 'down':
        if (inDock) return true;
        if (this.r < this.rows.length - 1) this.setFocus(this.r + 1, this.nearest(this.r + 1));
        else if (this.dock.length) this.setFocus(this.rows.length, this.nearestDock());
        return true;
      case 'ok': this.activate(this.focused()); return true;
      case 'options': Actions.options(this.focused(), this.r < this.rows.length ? this.rows[this.r].row : null); return true;
      case 'x': Views.search(); return true;
      case 'start': Actions.startMenu(); return true;
      case 'r1': App.quick(); return true;
      case 'l1':
        if (!inDock && this.c[this.r] > 0) this.setFocus(this.r, 0);
        return true;
      case 'l2': if (!inDock && this.r > 0) this.setFocus(0, this.nearest(0)); return true;
      case 'r2': if (!inDock && this.r < this.rows.length - 1) this.setFocus(this.rows.length - 1, this.nearest(this.rows.length - 1)); return true;
      case 'back':
        if (!inDock && (this.c[this.r] || 0) > 1) this.setFocus(this.r, 1);
        else if (inDock) this.setFocus(this.lastRowInView(), 1);
        return true;
      default: return false;
    }
  },
  lastRowInView() { return clamp(Math.min(this.v + G.ROWS, this.rows.length) - 1, 0, this.rows.length - 1); },
  nearestDock() {
    const f = this.focusRect(), rect = this.dockEl.getBoundingClientRect();
    return clamp(Math.round((f.x + f.w / 2 - rect.left - G.DOCK / 2) / (G.DOCK + G.DOCK_GAP)), 0, this.dock.length - 1);
  },

  activate(it) {
    if (!it) return;
    Actions.open(it, this.r < this.rows.length ? this.rows[this.r].row : null);
  },

  /* ---------- touch ---------- */
  /* Which tile is under a point: { k (row, or rows.length for the dock), i } or null. */
  hit(x, y) {
    const rect = this.dockEl.getBoundingClientRect();
    if (y >= rect.top - 12 && y <= rect.bottom + 12 && x >= rect.left - 12 && x <= rect.right + 12) {
      const i = Math.floor((x - rect.left + G.DOCK_GAP / 2) / (G.DOCK + G.DOCK_GAP));
      if (i >= 0 && i < this.dock.length) return { k: this.rows.length, i };
      return null;
    }
    const k = this.v + Math.floor((y - G.TOP) / G.ROW_H);
    if (k < this.v || k >= this.rows.length || k >= this.v + G.ROWS) return null;
    const ty = y - (G.TOP + (k - this.v) * G.ROW_H + G.LABEL);
    const R = this.rows[k];
    const i = Math.floor((x - G.X0 + R.px + (G.PITCH - G.TILE) / 2) / G.PITCH);
    if (i < 0 || i >= R.list.length) return { k, i: null, ty };
    const left = G.X0 + i * G.PITCH - R.px;
    const inTile = x >= left - 10 && x <= left + G.TILE + 10 && ty >= -14 && ty <= G.TILE + 14;
    return { k, i: inTile ? i : null, ty, near: i };
  },
  touchDown(e, s) {
    s.hit = this.hit(e.clientX, e.clientY);
    s.anim = null;
    if (s.hit && s.hit.k < this.rows.length) this.stopMomentum(s.hit.k);
  },
  touchTap(e, s) {
    const h = s.hit;
    if (!h || h.i == null) return;
    if (this.moving) { this.moveDrop(h); return; }
    const already = h.k === this.r && (h.k < this.rows.length ? h.i === this.c[h.k] : h.i === this.d);
    if (already || Settings.get('oneTap')) {
      if (!already) this.setFocus(h.k, h.i, false, true);
      this.activate(this.focused());
    } else {
      this.setFocus(h.k, h.i, true, true);
    }
  },
  touchLong(e, s) {
    const h = s.hit;
    if (!h || h.i == null || this.moving) return;
    this.setFocus(h.k, h.i, false, true);
    Sound.play('pop');
    Native.haptic(18);
    Actions.options(this.focused(), h.k < this.rows.length ? this.rows[h.k].row : null);
  },
  touchStart(e, s) {
    const h = s.hit;
    if (s.axis === 'x' && h && h.k < this.rows.length) {
      // Swiping a row moves the selection through it: the ring stays where it is and the icons pass under it.
      // In another row, the icon under the finger is selected first.
      if (h.k !== this.r) {
        const R = this.rows[h.k];
        this.r = h.k;
        this.c[h.k] = clamp(h.near != null ? h.near : this.c[h.k] || 0, 0, R.list.length - 1);
        this.layoutRows();
        this.paint();
        Sound.play('move');
      }
      s.row = h.k;
      s.px0 = this.rows[h.k].px;
      s.fx = G.X0 + (this.c[h.k] || 0) * G.PITCH - s.px0;
    }
  },
  touchDrag(e, s) {
    if (s.axis !== 'x' || s.row == null) return;
    const k = s.row, max = this.maxPx(k);
    let px = s.px0 - s.dx;
    if (px < 0) px = px / 3;
    if (px > max) px = max + (px - max) / 3;
    this.setPx(k, px, false);
    this.followSwipe(k, s.fx);
  },
  followSwipe(k, fx) {
    const R = this.rows[k];
    const i = clamp(Math.round((fx + R.px - G.X0) / G.PITCH), 0, R.list.length - 1);
    if (i !== this.c[k]) {
      this.c[k] = i;
      this.paintFocusOnly();
      Sound.play('move');
    }
  },
  /* During a swipe only the focused tile and the bottom screen change; the ring holds still. */
  paintFocusOnly() {
    $$('.tile.focus', this.el).forEach(t => t.classList.remove('focus'));
    const t = this.focusedTile();
    if (t) t.classList.add('focus');
    App.changed();
  },
  touchEnd(e, s) {
    if (s.axis === 'y' && !this.moving) {
      const steps = Math.abs(s.dy) > 60 ? Math.max(1, Math.round(Math.abs(s.dy) / 200)) : 0;
      if (!steps) return;
      const dir = s.dy < 0 ? 1 : -1;
      let r = this.r;
      for (let n = 0; n < steps; n++) {
        if (dir > 0 && r < this.rows.length - 1) r++;
        else if (dir < 0 && r > 0) r = Math.min(r, this.rows.length) - 1;
      }
      if (r !== this.r) this.setFocus(r, this.nearest(r));
      return;
    }
    if (s.axis !== 'x' || s.row == null) return;
    // Let the row glide on with the swipe's speed, then settle on a column; the selection keeps following.
    const k = s.row, max = this.maxPx(k);
    const target = clamp(Math.round((this.rows[k].px - s.vx * 260) / G.PITCH) * G.PITCH, 0, max);
    this.glide(k, target, s.fx);
  },
  glide(k, target, fx) {
    const R = this.rows[k];
    const start = R.px, t0 = performance.now(), dur = clamp(Math.abs(target - start) * 0.9, 180, 520);
    const ease = t => 1 - Math.pow(1 - t, 3);
    this.stopMomentum(k);
    const step = now => {
      const t = clamp((now - t0) / dur, 0, 1);
      this.setPx(k, start + (target - start) * ease(t), false);
      this.followSwipe(k, fx);
      if (t < 1) R.anim = requestAnimationFrame(step);
      else {
        R.anim = null;
        this.c[k] = clamp(Math.round((fx + R.px - G.X0) / G.PITCH), 0, R.list.length - 1);
        this.paint(false);
      }
    };
    R.anim = requestAnimationFrame(step);
  },
  stopMomentum(k) {
    const R = this.rows[k];
    if (R && R.anim) { cancelAnimationFrame(R.anim); R.anim = null; }
  },

  /* ---------- moving an item (Options › Move) ---------- */
  startMove() {
    const it = this.focused();
    if (!it || this.r >= this.rows.length || it.type === 'row') return;
    const R = this.rows[this.r];
    if (R.row.sort !== 'manual') {
      R.row.sort = 'manual';
      Layout.save();
    }
    this.moving = { id: it.id };
    document.documentElement.classList.add('moving');
    Sound.play('pick');
    this.build();
    Toast.show('Move with the d-pad or tap where it goes · A or B to drop');
  },
  moveKey(k) {
    const it = this.focused();
    if (!it) return true;
    const R = this.rows[this.r];
    const row = R.row;
    const idx = row.items.indexOf(this.moving.id);
    switch (k) {
      case 'left':
      case 'right': {
        const d = k === 'left' ? -1 : 1;
        const j = idx + d;
        if (idx < 0 || j < 0 || j >= row.items.length) { Sound.play('move'); return true; }
        row.items.splice(idx, 1);
        row.items.splice(j, 0, this.moving.id);
        this.c[this.r] = clamp((this.c[this.r] || 0) + d, 1, R.list.length - 1);
        Sound.play('move');
        this.build();
        return true;
      }
      case 'up':
      case 'down': {
        const k2 = this.r + (k === 'up' ? -1 : 1);
        if (k2 < 0 || k2 >= this.rows.length) return true;
        const to = this.rows[k2].row;
        const at = Math.max(0, this.nearest(k2) - 1);
        Layout.moveTo(this.moving.id, to.id, at);
        this.r = k2;
        this.c[k2] = at + 1;
        Sound.play('move');
        this.build();
        return true;
      }
      case 'ok':
      case 'back':
        this.endMove();
        return true;
      default: return true;
    }
  },
  moveDrop(h) {
    if (h.k >= this.rows.length) { this.endMove(); return; }
    const to = this.rows[h.k].row;
    Layout.moveTo(this.moving.id, to.id, Math.max(0, h.i - 1));
    this.r = h.k;
    this.c[h.k] = Math.max(1, h.i);
    this.endMove();
  },
  endMove() {
    this.moving = null;
    document.documentElement.classList.remove('moving');
    Layout.save();
    Sound.play('place');
    this.build();
  },

  /* What the bottom screen shows for the selection. */
  vm() {
    const it = this.focused();
    return it ? VM.item(it, this.r < this.rows.length ? this.rows[this.r].row : null) : { type: 'vm', kind: 'none' };
  },
};

/* View models for the bottom screen. */
const VM = {
  item(it, row) {
    const v = { type: 'vm', kind: it.type, id: it.id, title: it.title, sub: it.sub, icon: it.icon, orb: !!it.orb, theme: Theme.stamp,
      chips: [], openLabel: 'Open', row: row ? row.name : '' };
    if (it.type === 'app') {
      v.pkg = it.pkg;
      v.openLabel = 'Open';
      if (Fmt.played(it.played)) v.chips.push({ glyph: 'log', text: Fmt.played(it.played) });
      if (it.badge) v.chips.push({ glyph: 'bell', text: String(it.badge) });
      v.notifs = true;
      v.canBottom = App.dual();
    } else if (it.type === 'game') {
      v.openLabel = 'Play';
      v.hero = it.art.hero;
      v.logo = it.art.logo;
      v.boxart = it.art.boxart;
      v.gameId = it.game.id;
      if (Fmt.played(it.played)) v.chips.push({ glyph: 'log', text: Fmt.played(it.played) });
    } else {
      v.hero = Theme.hero(it.heroName);
      v.heroOrb = Theme.orb(it.type === 'row' ? it.row.key : (it.type === 'folder' ? 'plat:' + it.plat : SYS[it.id] ? SYS[it.id].key : 'glyph:apps'), 512);
      if (it.type === 'row') {
        v.openLabel = 'Open Row';
        if (it.row.type === 'network' || /social|network/i.test(it.row.name)) v.feed = true;
      }
    }
    return v;
  },
};
