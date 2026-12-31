'use strict';
/* Builds the category tree (XMB columns) from the device data. */

let WALLS = {};
const CAT_ACCENT = {
  settings: '#7d8ea8', photo: '#e0a03a', music: '#e0408a', video: '#d23a48', tv: '#8a52e6',
  game: '#2f6bff', apps: '#1fb5a5', network: '#22b8e0', friends: '#ff8a3d',
};
const KIND_LABEL = { game: 'Android Game', emulator: 'Emulator', video: 'Video', music: 'Music', social: 'Social', network: 'Internet', photo: 'Photos', app: 'App' };
const APP_GLYPH = {
  'com.google.android.youtube': 'youtube', 'com.google.android.videos': 'googletv', 'com.google.android.apps.youtube.music': 'ytmusic',
  'com.twitter.android': 'x', 'com.discord': 'discord', 'com.valvesoftware.android.steam.community': 'steam',
  'com.tiktok.lite.go': 'tiktok', 'com.tubitv': 'tubi', 'com.opera.browser': 'browser', 'com.android.chrome': 'browser',
  'com.google.android.apps.docs': 'drive', 'com.google.android.apps.chromecast.app': 'cast', 'com.android.vending': 'store',
  'dev.imranr.obtainium': 'refresh', 'james.dsp': 'sound',
};
const STEAM_PKG = 'com.valvesoftware.android.steam.community';
const GTV_PKG = 'com.google.android.videos';
const YT_PKG = 'com.google.android.youtube';
const X_PKG = 'com.twitter.android';
const DISCORD_PKG = 'com.discord';

const Model = {
  H: null,
  social: null,
  cache: {},
  appByPkg: {},
  /* Categories whose apps changed inside one of their folders; rebuilt when the folder closes (XMB.back). */
  dirty: new Set(),

  setHome(H) {
    this.H = H;
    this.appByPkg = {};
    for (const a of H.apps) this.appByPkg[a.pkg] = a;
  },
  app(pkg) { return this.appByPkg[pkg]; },
  platform(id) { return (this.H.platforms || []).find(p => p.id === id); },
  settings() { return this.H.settings || {}; },

  async songs() { return this.cache.songs || (this.cache.songs = await Api.get('/api/music')); },
  async videos() { return this.cache.videos || (this.cache.videos = await Api.get('/api/videos')); },
  async photos() { return this.cache.photos || (this.cache.photos = await Api.get('/api/photos')); },

  build() {
    return [settingsCat(), photoCat(), musicCat(), videoCat(), tvCat(), gameCat(), appsCat(), networkCat(), friendsCat()];
  },

  /* Digivice is a top-screen layout. The XMB category list is unchanged unless it is on. */
  digiviceOn() { return this.settings().topLayout === 'digivice'; },
  categories() { return this.digiviceOn() ? digiviceCategories() : this.build(); },
};

// ---------- item helpers ----------
/* Like Object.assign, but keeps getters (live subtitles) instead of freezing their current value. */
function props(target, ...sources) {
  for (const src of sources) if (src) Object.defineProperties(target, Object.getOwnPropertyDescriptors(src));
  return target;
}
function mk(o) { return props({ kind: 'item', label: '', sub: '', icon: { glyph: 'folder' } }, o); }
function folderItem(label, g, o = {}) { return mk(props({ kind: 'folder', label, icon: { glyph: g } }, o)); }
function infoItem(label, sub, g = 'info', o = {}) { return mk(props({ kind: 'info', label, sub, icon: { glyph: g } }, o)); }
function actionItem(label, g, run, o = {}) { return mk(props({ kind: 'action', label, icon: { glyph: g }, run }, o)); }
function wallsFor(key) {
  const custom = Model.H && Model.H.wallpapers && Model.H.wallpapers[key];
  return custom && custom.length ? custom : (WALLS[key] || []);
}
/* The version (last update time) makes an updated app's icon a new URL, so neither cache keeps the old one. */
function appIconUrl(a) { return `/img/app?pkg=${encodeURIComponent(a.pkg)}&cls=${encodeURIComponent(a.cls || '')}&v=${a.updated || 0}`; }
function wide(u) { return u ? u + (u.includes('?') ? '&' : '?') + 'w=1920' : null; }

function report(err) { if (err) Panels.error(err); }
function launchApp(a) { Sound.play('ok'); Companion.launched(XMB.current()); XMB.launchFx(() => report(Native.launchApp(a.pkg))); }
function openUrl(url, pkg) { Sound.play('ok'); Companion.launched(XMB.current()); report(Native.openUrl(url, pkg || '')); }
function startShortcut(pkg, id) { Sound.play('ok'); Companion.launched(XMB.current()); report(Native.startShortcut(pkg, id)); }
function launchGame(g, player = '') {
  Sound.play('ok');
  Companion.launched(XMB.current());
  XMB.launchFx(() => report(Native.launchGame(g.id, player)));
}
function openOnBottom(a) { Sound.play('ok'); report(Native.launchAppOnBottom(a.pkg)); }
function rescan() {
  Panels.toast('Scanning for games…', 'refresh');
  Native.rescan();
  if (!ON_DEVICE) Api.get('/api/rescan').then(() => CB.reload());
}

function appMeta(a) {
  return [KIND_LABEL[a.kind] || 'App', Fmt.played(a.fgTime), a.lastUsed ? 'Used ' + Fmt.ago(a.lastUsed) : ''].filter(Boolean);
}
function appOptions(a) {
  const opts = [{ label: 'Open', run: () => launchApp(a) }];
  if ((Model.H.device || {}).dualScreen && Model.H.perms.bottomScreen !== false) opts.push({ label: 'Open on Bottom Screen', run: () => openOnBottom(a) });
  const sc = (Model.H.shortcuts || {})[a.pkg] || [];
  sc.slice(0, 5).forEach(s => opts.push({ label: s.label, run: () => startShortcut(a.pkg, s.id) }));
  opts.push({ label: 'Add to Category…', run: () => chooseCategories(a) });
  opts.push({ label: 'Close App', run: () => { Native.closeApp(a.pkg); Panels.toast(`Closed ${a.label} if it was running in the background`, 'power'); } });
  opts.push({ label: 'Hide App', run: () => Panels.confirm('Hide ' + a.label + '?', 'It leaves every category. Settings › System Settings › Hidden Apps brings it back.', () => setHidden(a.pkg, true), 'Hide') });
  opts.push({ label: 'App Info', run: () => Native.appInfo(a.pkg) });
  if (!a.system) opts.push({ label: 'Uninstall', run: () => Native.uninstall(a.pkg) });
  return opts;
}

// ---------- categories you add apps to, hidden apps ----------
const ADD_CATS = [['game', 'Game'], ['apps', 'Apps'], ['network', 'Network'], ['tv', 'TV & Video'], ['music', 'Music'],
  ['photo', 'Photo'], ['friends', 'Friends']];
const catLabel = id => (ADD_CATS.find(c => c[0] === id) || [id, id])[1];
function catApps(cat) { return (Model.settings().catApps || {})[cat] || []; }
function isHidden(pkg) { return (Model.settings().hidden || []).includes(pkg); }
function visibleApps() { return Model.H.apps.filter(a => !isHidden(a.pkg)); }
/* Apps the user added to a category, in the order they were added. */
function addedApps(cat, o = {}) {
  return catApps(cat).map(p => Model.app(p)).filter(a => a && !isHidden(a.pkg))
    .map(a => appItem(a, Object.assign({ id: 'added:' + cat + ':' + a.pkg, sub: 'Added · ' + (KIND_LABEL[a.kind] || 'App') }, o)));
}
/* The apps of a kind that a category lists by itself. One that was added there by hand shows once, as the added one, and
   one that only its name tells (AppsRepo) stays where it was put by hand. A pin in Apps isn't such a place. */
function appsOfKind(kind, cat) {
  const byHand = a => ADD_CATS.some(([id]) => id !== 'apps' && (id === cat || a.byName) && catApps(id).includes(a.pkg));
  return visibleApps().filter(a => a.kind === kind && !byHand(a));
}
async function toggleCatApp(cat, pkg) {
  const all = Object.assign({}, Model.settings().catApps || {});
  const list = (all[cat] || []).filter(p => p !== pkg);
  const on = list.length === (all[cat] || []).length;
  if (on) list.push(pkg);
  all[cat] = list;
  await saveSetting('catApps', all);
  return on;
}
/* Options › Add to Category: rebuilt now at the top level, once the folder closes inside one. */
function chooseCategories(a) {
  Panels.choose('Add ' + a.label + ' to', ADD_CATS.map(([id, label]) => ({ label, value: id, checked: catApps(id).includes(a.pkg) })), async cat => {
    const on = await toggleCatApp(cat, a.pkg);
    Panels.toast(on ? `Added ${a.label} to ${catLabel(cat)}` : `Removed ${a.label} from ${catLabel(cat)}`, on ? 'plus' : 'trash');
    if (XMB.stack.length) Model.dirty.add(cat);
    else XMB.setCategories(Model.categories());
  });
}
/* A category's "Add Apps" folder: every app, each switched in or out with A. */
function addAppsFolder(cat) {
  const name = catLabel(cat);
  return folderItem('Add Apps', 'plus', {
    id: 'add:' + cat, sub: cat === 'apps' ? 'Pin apps to the top of Apps' : `Choose the apps that show in ${name}`,
    detail: { title: 'Add Apps', meta: [name, Fmt.plural(catApps(cat).length, 'app') + ' added'], desc: 'Press A on an app to add it here or take it out again.' },
    load: async () => visibleApps().map(a => mk({
      kind: 'setting', id: 'addapp:' + cat + ':' + a.pkg, label: a.label, icon: appIcon(a),
      get sub() { return catApps(cat).includes(a.pkg) ? (cat === 'apps' ? 'Pinned ✓' : `In ${name} ✓`) : (cat === 'apps' ? 'Not pinned' : `Not in ${name}`); },
      run: async () => {
        const on = await toggleCatApp(cat, a.pkg);
        Model.dirty.add(cat);
        Sound.play(on ? 'ok' : 'back');
        XMB.refresh();
      },
    })),
  });
}
async function setHidden(pkg, on) {
  const list = (Model.settings().hidden || []).filter(p => p !== pkg);
  if (on) list.push(pkg);
  await saveSetting('hidden', list);
  if (XMB.stack.length) { Model.dirty.add('apps'); return; }
  XMB.setCategories(Model.categories());
}
/* The app's icon, or its glass orb with Themed App Icons on. */
function appImg(a) { return a.mono ? flatIcon(appIconUrl(a)) : appIconUrl(a); }
function appIcon(a) {
  return Theme.appThemed(a) ? { img: Theme.appOrb(a), shape: 'sq', style: 'app orbapp' } : { img: appImg(a), shape: 'sq', style: 'app' };
}
function appItem(a, o = {}) {
  const g = o.glyph;
  delete o.glyph;
  return mk(props({
    kind: 'app', id: 'app:' + a.pkg, label: a.label, sub: KIND_LABEL[a.kind] || 'App', app: a,
    icon: g && !Theme.flat && !Theme.appThemed(a) ? { glyph: g } : appIcon(a),
    detail: { title: a.label, meta: appMeta(a), action: 'Open' },
    run: () => launchApp(a),
    options: () => appOptions(a),
  }, o));
}

// ---------- Game ----------
function gameIcon(g, p) {
  const a = g.art || {};
  const tile = (img, style, blur) => ({ img: sized(img, 256), shape: 'wide', style, blur: sized(blur, 128) });
  if (a.icon0) return tile(a.icon0, 'tile');
  if (a.cocoon_icon) return tile(a.cocoon_icon, 'tile contain', a.cocoon_hero || a.cocoon_icon);
  if (a.boxart || a.cocoon_boxart) return tile(a.boxart || a.cocoon_boxart, 'tile contain', a.snap || a.boxart);
  if (a.sqicon) return tile(a.sqicon, 'tile contain', a.sqicon);
  if (a.pixelicon) return { img: a.pixelicon, shape: 'wide', style: 'tile pixel', blur: a.pixelicon };
  return { glyph: p.glyph };
}

function gameItem(g, o = {}) {
  const p = Model.platform(g.platform) || { short: g.platform, name: g.platform, glyph: 'game', accent: CAT_ACCENT.game, players: [] };
  const a = g.art || {};
  const meta = g.meta || {};
  const h = (Model.H.history || {})['game:' + g.id] || {};
  const tags = (g.tags || '').split(' · ').filter(Boolean);
  const heroes = [a.pic1, a.cocoon_hero, a.cocoon_screenshot_gameplay, a.snap, a.cocoon_screenshot_title, a.titlescreen]
    .filter(Boolean).map(wide);
  const cards = [a.snap, a.cocoon_screenshot_gameplay, a.titlescreen, a.cocoon_screenshot_title, a.boxart]
    .filter(Boolean).slice(0, 3).map(u => ({ img: sized(u, 320) }));
  const title = meta.longTitle && meta.longTitle.length <= 48 ? meta.longTitle : g.title;
  return mk({
    kind: 'game', id: (o.recent ? 'recent:' : 'game:') + g.id, game: g,
    label: g.title,
    sub: o.recent ? `${p.short} · Played ${Fmt.ago(h.last)}` : [p.short, tags[0]].filter(Boolean).join(' · '),
    icon: gameIcon(g, p), heroes, accent: p.accent, wallKey: p.id,
    detail: {
      title, logo: sized(a.cocoon_logo, 560),
      meta: [p.name, tags[0], Fmt.size(g.size), h.last ? 'Played ' + Fmt.ago(h.last) : 'Not played yet', Fmt.played(h.time)].filter(Boolean),
      desc: [meta.publisher, meta.serial].filter(Boolean).join(' · '),
      action: 'Play', cards,
    },
    run: () => launchGame(g),
    options: () => {
      const opts = [{ label: 'Play', run: () => launchGame(g) }];
      if ((p.players || []).length > 1) p.players.forEach(pl => opts.push({ label: 'Play with ' + pl.name, run: () => launchGame(g, pl.key) }));
      opts.push({ label: 'Information', run: () => Panels.alert(title, [p.name, g.file, Fmt.size(g.size), tags.join(', '), meta.publisher, meta.serial, h.last ? 'Last played ' + Fmt.ago(h.last) : '', Fmt.played(h.time)].filter(Boolean).join('\n')) });
      opts.push({ label: 'Rescan Games', run: rescan });
      return opts;
    },
  });
}

function androidGameItem(a, o = {}) {
  const h = (Model.H.history || {})['app:' + a.pkg] || {};
  const last = Math.max(h.last || 0, a.lastUsed || 0);
  return appItem(a, {
    kind: 'app', id: (o.recent ? 'recent:' : '') + 'app:' + a.pkg,
    sub: o.recent ? `Android · Played ${Fmt.ago(last)}` : (Fmt.played(a.fgTime) || 'Android game'),
    wallKey: 'android', accent: '#3ddc84', heroes: [appIconUrl(a)], iconBlur: true,
    detail: { title: a.label, meta: ['Android', Fmt.played(a.fgTime), last ? 'Played ' + Fmt.ago(last) : ''].filter(Boolean), action: 'Play' },
  });
}

function chooseEmulator(p) {
  const cur = (Model.settings().players || {})[p.id] || '';
  Panels.choose('Default Emulator', p.players.map(pl => ({ label: pl.name, value: pl.key, checked: pl.key === cur || (!cur && pl.name === p.emulator) })), v => {
    const players = Object.assign({}, Model.settings().players || {}, { [p.id]: v });
    saveSetting('players', players).then(() => CB.reload());
  });
}

function platformFolder(p, games) {
  const emuApp = p.emulatorPkg && Model.app(p.emulatorPkg);
  const emuName = emuApp ? emuApp.label : (p.emulator || 'No emulator installed');
  const children = games.map(g => gameItem(g));
  if (!games.length) children.push(infoItem('No games yet', `Copy ${p.short} games into the Roms folder on the Thor`, 'info'));
  if (emuApp) {
    children.push(appItem(emuApp, {
      id: 'emu:' + p.id, label: 'Open ' + emuApp.label, sub: 'Emulator settings and library', glyph: p.glyph,
      wallKey: p.id, accent: p.accent, heroes: null, iconBlur: false,
    }));
  }
  const cards = games.map(g => {
    const a = g.art || {};
    return { img: sized(a.icon0 || a.boxart || a.cocoon_hero || a.snap || a.sqicon || a.pixelicon, 320) };
  }).filter(c => c.img).slice(0, 3);
  const opts = [];
  if (emuApp) opts.push({ label: 'Open ' + emuName, run: () => launchApp(emuApp) });
  if ((p.players || []).length > 1) opts.push({ label: 'Default Emulator…', run: () => chooseEmulator(p) });
  opts.push({ label: 'Rescan Games', run: rescan });
  const hist = Model.H.history || {};
  const played = games.reduce((n, g) => n + ((hist['game:' + g.id] || {}).time || 0), 0);
  return folderItem(p.name, p.glyph, {
    id: 'plat:' + p.id, sub: `${emuName} · ${Fmt.plural(games.length, 'game')}`,
    platform: { id: p.id, name: p.name, short: p.short, glyph: p.glyph, emulator: emuName, emuIcon: emuApp ? appImg(emuApp) : '',
      emuPkg: emuApp ? p.emulatorPkg : '',
      games: games.length, size: games.reduce((n, g) => n + (g.size || 0), 0), played },
    wallKey: p.id, accent: p.accent, children,
    detail: { title: p.name, meta: [emuName, Fmt.plural(games.length, 'game')], cards },
    options: () => opts,
  });
}

function gameCat() {
  const H = Model.H;
  const items = [];
  const hist = H.history || {};
  const recent = [];
  for (const g of H.games) {
    const h = hist['game:' + g.id];
    if (h && h.last) recent.push([h.last, () => gameItem(g, { recent: true })]);
  }
  for (const a of H.apps) {
    if (a.kind !== 'game') continue;
    const h = hist['app:' + a.pkg];
    const t = Math.max(h ? h.last : 0, a.lastUsed || 0);
    if (t && Date.now() - t < 21 * 864e5) recent.push([t, () => androidGameItem(a, { recent: true })]);
  }
  recent.sort((x, y) => y[0] - x[0]);
  recent.slice(0, 3).forEach(r => items.push(r[1]()));

  const dedicated = ['psp', 'ps2', 'nds', 'n3ds', 'switch'];
  for (const p of H.platforms) {
    if (p.id === 'retroarch' || p.id === 'rpgmaker') continue;
    const games = H.games.filter(g => g.platform === p.id);
    const hasEmu = dedicated.includes(p.id) && p.emulatorPkg && Model.app(p.emulatorPkg);
    if (games.length || hasEmu) items.push(platformFolder(p, games));
  }
  const ra = Model.platform('retroarch');
  const raApp = ra && Model.app(ra.appPkg);
  if (raApp) {
    items.push(appItem(raApp, {
      id: 'emu:retroarch', label: 'RetroArch', sub: 'Classic consoles · cores and playlists', glyph: 'retroarch',
      wallKey: 'retroarch', accent: ra.accent,
      detail: { title: 'RetroArch', meta: ['Multi-system emulator', Fmt.played(raApp.fgTime)].filter(Boolean), action: 'Open' },
    }));
  }
  const rpg = Model.platform('rpgmaker');
  const joi = rpg && Model.app(rpg.appPkg);
  if (joi) {
    items.push(appItem(joi, {
      id: 'emu:joiplay', label: 'RPG Maker', sub: 'JoiPlay · RPG Maker and Ren\'Py games', glyph: 'joiplay',
      wallKey: 'rpgmaker', accent: rpg.accent,
      detail: { title: 'RPG Maker', meta: ['JoiPlay', Fmt.played(joi.fgTime)].filter(Boolean), action: 'Open' },
    }));
  }
  items.push(...addedApps('game', { wallKey: 'android', accent: '#3ddc84' }));
  const ag = H.apps.filter(a => a.kind === 'game' && !isHidden(a.pkg));
  if (ag.length) {
    items.push(folderItem('Android Games', 'android', {
      id: 'folder:android', sub: Fmt.plural(ag.length, 'game'), wallKey: 'android', accent: '#3ddc84',
      children: ag.map(a => androidGameItem(a)),
      detail: { title: 'Android Games', meta: [Fmt.plural(ag.length, 'game')], cards: [] },
    }));
  }
  items.push(playLogFolder());
  items.push(addAppsFolder('game'));
  return { id: 'game', label: 'Game', glyph: 'game', accent: CAT_ACCENT.game, wallKey: 'game', items };
}

/* Cocoon's Log: every app and game by time played (Android's usage stats, and the games Crosswave started). */
function playLogFolder() {
  return folderItem('Play Log', 'log', {
    id: 'game:playlog', sub: 'Play time for every app and game',
    load: async () => {
      const list = await Api.get('/api/playlog');
      if (!list.length) return [infoItem('Nothing played yet', 'Turn on Usage Access in Settings › System Settings › Apps', 'info')];
      return list.slice(0, 80).map((x, i) => {
        const sub = `#${i + 1} · ${Fmt.played(x.time) || 'Under a minute'}${x.count ? ' · ' + Fmt.plural(x.count, 'launch', 'launches') : ''}`;
        if (x.game) {
          const g = Model.H.games.find(y => y.id === x.game);
          return g ? props(gameItem(g), { id: 'log:' + x.id, sub }) : infoItem(x.label, sub, 'game', { id: 'log:' + x.id });
        }
        const a = Model.app(x.pkg);
        return a ? appItem(a, { id: 'log:' + x.id, sub }) : infoItem(x.label, sub, 'apps', { id: 'log:' + x.id });
      });
    },
  });
}

// ---------- TV & Video ----------
function googleTvFolder(app) {
  const movies = Model.H.googleTv || [];
  const movieItems = movies.map(m => mk({
    kind: 'movie', id: 'gtv:' + m.id, label: m.title || 'Downloaded movie', sub: 'Downloaded · plays offline', movie: m,
    icon: m.portrait ? { img: m.poster, shape: 'wide', style: 'tile contain', blur: m.poster, fallback: 'film' } : { img: m.poster, shape: 'wide', style: 'tile', fallback: 'film' },
    heroes: [m.hero], iconBlur: !!m.portrait, accent: CAT_ACCENT.tv, wallKey: 'tv',
    detail: { title: m.title || 'Downloaded movie', meta: ['Google TV', 'Downloaded'], desc: 'Opens in Google TV, where the download plays offline.', action: 'Watch' },
    run: () => openUrl(m.url, GTV_PKG),
  }));
  if (!movieItems.length) movieItems.push(infoItem('No downloads found', 'Download movies in Google TV, then run the sync script on the Mac', 'info'));
  const children = [folderItem('Downloaded Movies', 'film', {
    id: 'gtv:downloads', sub: Fmt.plural(movies.length, 'movie'), children: movieItems, wallKey: 'tv',
    detail: movies.length ? { title: 'Downloaded Movies', meta: [Fmt.plural(movies.length, 'movie'), 'Google TV'], cards: movies.slice(0, 3).map(m => ({ img: m.poster })) } : null,
  })];
  const sc = (Model.H.shortcuts || {})[GTV_PKG] || [];
  sc.forEach(s => children.push(actionItem(s.label, 'googletv', () => startShortcut(GTV_PKG, s.id), { id: 'gtvsc:' + s.id, sub: s.long || 'Google TV' })));
  children.push(appItem(app, { id: 'open:gtv', label: 'Open Google TV', sub: 'Library, store and watchlist', glyph: 'googletv', wallKey: 'tv' }));
  return folderItem('Google TV', 'googletv', {
    id: 'folder:gtv', sub: movies.length ? Fmt.plural(movies.length, 'downloaded movie') : 'Movies and shows', children, wallKey: 'tv',
    detail: { title: 'Google TV', meta: movies.length ? [Fmt.plural(movies.length, 'downloaded movie')] : ['Movies and shows'], cards: movies.slice(0, 3).map(m => ({ img: m.poster })) },
  });
}

function ytVideoItem(v, prefix) {
  return mk({
    kind: 'video', id: prefix + v.id, label: v.title, sub: `${v.channel} · ${Fmt.ago(Date.parse(v.published))}`, yt: v,
    icon: { img: v.thumb, shape: 'wide', style: 'tile' }, heroes: [`https://i.ytimg.com/vi/${v.id}/maxresdefault.jpg`, v.thumb],
    detail: { title: v.title, meta: [v.channel, Fmt.ago(Date.parse(v.published))], action: 'Watch' },
    run: () => openUrl('https://www.youtube.com/watch?v=' + v.id, YT_PKG),
  });
}

function youtubeFolder(app) {
  const links = [['Home', 'https://www.youtube.com/', 'youtube'], ['Subscriptions', 'https://www.youtube.com/feed/subscriptions', 'youtube'],
    ['Shorts', 'https://www.youtube.com/shorts', 'youtube'], ['Watch Later', 'https://www.youtube.com/playlist?list=WL', 'clock'],
    ['History', 'https://www.youtube.com/feed/history', 'refresh']];
  const children = [];
  const vids = (Model.social && Model.social.youtube && Model.social.youtube.videos) || [];
  if (vids.length) {
    children.push(folderItem('Latest From Your Channels', 'youtube', { id: 'yt:latest', sub: Fmt.plural(vids.length, 'video'), children: vids.map(v => ytVideoItem(v, 'ytv:')) }));
  }
  links.forEach(([label, url, g]) => children.push(actionItem(label, g, () => openUrl(url, YT_PKG), { id: 'yt:' + label, sub: 'YouTube' })));
  children.push(appItem(app, { id: 'open:yt', label: 'Open YouTube', glyph: 'youtube' }));
  return folderItem('YouTube', 'youtube', { id: 'folder:yt', sub: 'Subscriptions, Shorts, Watch Later', children, wallKey: 'tv' });
}

function tvCat() {
  const items = [];
  const gtv = Model.app(GTV_PKG);
  if (gtv) items.push(googleTvFolder(gtv));
  const yt = Model.app(YT_PKG);
  if (yt) items.push(youtubeFolder(yt));
  appsOfKind('video', 'tv').filter(a => a.pkg !== GTV_PKG && a.pkg !== YT_PKG)
    .forEach(a => items.push(appItem(a, { glyph: APP_GLYPH[a.pkg], sub: 'Watch', wallKey: 'tv' })));
  items.push(...addedApps('tv', { wallKey: 'tv' }));
  if (!items.length) items.push(infoItem('No TV apps installed', 'Install Google TV or YouTube to see them here', 'tv'));
  items.push(addAppsFolder('tv'));
  return { id: 'tv', label: 'TV & Video', glyph: 'tv', accent: CAT_ACCENT.tv, wallKey: 'tv', items };
}

// ---------- Music ----------
function playSongs(list, index, shuffle) {
  Sound.play('ok');
  Native.music('play', JSON.stringify({ ids: list.map(s => s.id), index, shuffle: !!shuffle }));
  setTimeout(() => Media.openMusic(), 350);
}
function songItem(s, list, i) {
  return mk({
    kind: 'song', id: 'song:' + s.id, label: s.title, sub: `${s.artist} · ${Fmt.dur(s.duration)}`, song: s,
    icon: { img: `/img/thumb?type=audio&id=${s.id}&s=256`, shape: 'sq', style: 'photo', fallback: 'song' },
    run: () => playSongs(list, i),
    options: () => [{ label: 'Play', run: () => playSongs(list, i) }, { label: 'Shuffle From Here', run: () => playSongs(list, i, true) }],
  });
}
function groupBy(list, key) {
  const m = new Map();
  for (const s of list) {
    const k = s[key] || 'Unknown';
    if (!m.has(k)) m.set(k, []);
    m.get(k).push(s);
  }
  return [...m.entries()].sort((a, b) => a[0].localeCompare(b[0]));
}
function albumFolders(songs) {
  return groupBy(songs, 'album').map(([album, list]) => {
    list.sort((a, b) => (a.track || 0) - (b.track || 0));
    return folderItem(album, 'album', {
      id: 'album:' + album, sub: `${list[0].artist} · ${Fmt.plural(list.length, 'song')}`,
      icon: { img: `/img/thumb?type=audio&id=${list[0].id}&s=256`, shape: 'sq', style: 'photo', fallback: 'album' },
      children: list.map((s, i) => songItem(s, list, i)),
    });
  });
}
function artistFolders(songs) {
  return groupBy(songs, 'artist').map(([artist, list]) => folderItem(artist, 'artist', {
    id: 'artist:' + artist, sub: Fmt.plural(list.length, 'song'), children: list.map((s, i) => songItem(s, list, i)),
  }));
}
function nowPlayingItem() {
  return actionItem('Now Playing', 'music', () => Media.openMusic(), {
    id: 'music:np', get sub() { return Media.npText() || 'Nothing playing'; },
  });
}
function musicCat() {
  const H = Model.H;
  const n = (H.media || {}).music || 0;
  const items = [nowPlayingItem()];
  if (n) {
    items.push(folderItem('All Songs', 'song', { id: 'music:all', sub: Fmt.plural(n, 'song'), load: async () => { const s = await Model.songs(); return s.map((x, i) => songItem(x, s, i)); } }));
    items.push(actionItem('Shuffle All', 'shuffle', async () => playSongs(await Model.songs(), 0, true), { id: 'music:shuffle', sub: 'Play every song in random order' }));
    items.push(folderItem('Albums', 'album', { id: 'music:albums', load: async () => albumFolders(await Model.songs()) }));
    items.push(folderItem('Artists', 'artist', { id: 'music:artists', load: async () => artistFolders(await Model.songs()) }));
  } else {
    items.push(infoItem('No music on this device', 'Copy songs into the Music folder on the Thor', 'music'));
  }
  items.push(...Tunes.rows());
  H.apps.filter(a => a.kind === 'music').forEach(a => items.push(appItem(a, { glyph: APP_GLYPH[a.pkg], sub: 'Music app', wallKey: 'music' })));
  items.push(...addedApps('music', { wallKey: 'music' }));
  items.push(addAppsFolder('music'));
  return { id: 'music', label: 'Music', glyph: 'music', accent: CAT_ACCENT.music, wallKey: 'music', items };
}

// ---------- Video ----------
const VIDEO_TAGS = '2160p|1080p|720p|576p|480p|4k|uhd|x26[45]|h\\.?26[45]|hevc|avc|blu-?ray|bdrip|brrip|web-?dl|web-?rip|hdtv|dvdrip|remux|10bit|aac|e?ac-?3|dts|ddp|atmos';
// The first bracket holding release details, and everything after it: "Title [WEBDL-1080p][AC3 2.0]-group".
const VIDEO_TAG_TAIL = new RegExp(`\\s*[\\[(][^\\])]*\\b(${VIDEO_TAGS})\\b[^\\])]*[\\])].*$`, 'i');
// The same for dotted scene names once the dots are spaces: "Show S01E01 Title 1080p WEB-DL x264-GROUP".
const VIDEO_TAG_WORDS = new RegExp(`\\s+(${VIDEO_TAGS})\\b.*$`, 'i');
const SEASON_DIR = /^(season|series|specials?|extras?|featurettes?|bonus|disc|volume)\b/i;
const naturalOrder = new Intl.Collator(undefined, { numeric: true, sensitivity: 'base' }).compare;

/* A folder name without release details: "Batman Beyond (1999) Season 1-3 (1080p BluRay x265 Ghost)" -> "Batman Beyond (1999) Season 1-3". */
function videoDirName(name) {
  return name.replace(VIDEO_TAG_TAIL, '').trim() || name;
}
/* A file's title without release details, episodes as "S01E07 · Title". */
function videoTitle(v) {
  // A file named with its episode ("Show - S01E02 - Title.mkv") wins over the stored title, which can be the
  // release's own tag or the name from before the download was organized ("[Group] Show E02 [1080p]").
  const file = String(v.file || '').replace(/\.[A-Za-z0-9]{2,4}$/, '');
  const raw = String((/\bS\d{1,2}[ ._-]?E\d{1,3}\b/i.test(file) && file) || v.title || file || 'Video').trim();
  let t = raw;
  const dotted = !/\s/.test(t) && /[._]/.test(t);
  if (dotted) t = t.replace(/[._]+/g, ' ');
  t = t.replace(VIDEO_TAG_TAIL, '');
  if (dotted) t = t.replace(VIDEO_TAG_WORDS, '');
  t = t.trim() || raw;
  const m = t.match(/\bS(\d{1,2})[ ._-]?E(\d{1,3})\b/i);
  if (!m) return t;
  const ep = `S${m[1].padStart(2, '0')}E${m[2].padStart(2, '0')}`;
  const name = t.slice(m.index + m[0].length).replace(/^[\s\-–—:·.]+/, '').trim();
  const show = t.slice(0, m.index).replace(/[\s\-–—:·.]+$/, '').trim();
  return name ? `${ep} · ${name}` : [show, ep].filter(Boolean).join(' ');
}
/* Where a video sits, for its subtitle: the show and season for season folders, else the folder. */
function videoPlace(v) {
  const dirs = String(v.path || '').split('/').filter(Boolean).map(videoDirName);
  const n = dirs.length;
  if (!n) return v.folder || 'Videos';
  return n > 1 && SEASON_DIR.test(dirs[n - 1]) ? `${dirs[n - 2]} · ${dirs[n - 1]}` : dirs[n - 1];
}
function videoPlaylist(list, i) {
  return JSON.stringify({ i, items: list.map(v => ({ id: v.id, title: videoTitle(v), sub: videoPlace(v) })) });
}
/* Crosswave's own player: plays what the Thor's decoders and FFmpeg can (E-AC3 and DTS sound too), with picture-in-picture. */
function playVideos(list, i) {
  Sound.play('ok');
  Companion.launched(XMB.current());
  Native.playVideoNative(videoPlaylist(list, i));
}
/* Where the native player stopped in this video (ms), from the play history; 0 if finished or unwatched. */
function videoResume(v) {
  return ((Model.H.history || {})['video:' + v.id] || {}).pos || 0;
}
function videoItem(v, list, i) {
  const thumb = `/img/thumb?type=video&id=${v.id}&s=480`;
  const label = videoTitle(v), place = videoPlace(v);
  return mk({
    kind: 'video', id: 'video:' + v.id, label, video: v,
    get sub() {
      const r = videoResume(v);
      return [r ? `Resume at ${Fmt.dur(r)} of ${Fmt.dur(v.duration)}` : Fmt.dur(v.duration), place, v.sd ? 'SD card' : ''].filter(Boolean).join(' · ');
    },
    icon: { img: thumb, shape: 'wide', style: 'tile', fallback: 'film' },
    heroes: [`/img/thumb?type=video&id=${v.id}&s=1280`],
    get detail() {
      return { title: label, meta: [Fmt.dur(v.duration), v.width ? `${v.width}×${v.height}` : '', Fmt.size(v.size), place, v.sd ? 'SD card' : 'Internal storage'].filter(Boolean), desc: v.file, action: videoResume(v) ? 'Resume' : 'Play' };
    },
    run: () => playVideos(list, i),
    options: () => [
      { label: videoResume(v) ? 'Resume' : 'Play', run: () => playVideos(list, i) },
      { label: 'Play in Menu Player', run: () => Media.playVideo(list, i) },
    ],
  });
}
/* The videos as the folders they're in. Internal storage and the SD card merge: Movies/<Show> on either is one folder. */
function videoTree(videos) {
  const root = { name: '', dirs: new Map(), files: [] };
  for (const v of videos) {
    let node = root;
    for (const seg of String(v.path || '').split('/').filter(Boolean)) {
      const k = seg.toLowerCase();
      if (!node.dirs.has(k)) node.dirs.set(k, { name: seg, dirs: new Map(), files: [] });
      node = node.dirs.get(k);
    }
    node.files.push(v);
  }
  return root;
}
function videoTreeStats(node) {
  let n = node.files.length, sd = node.files.filter(v => v.sd).length;
  for (const d of node.dirs.values()) {
    const s = videoTreeStats(d);
    n += s.n;
    sd += s.sd;
  }
  return { n, sd };
}
function videoFolderItems(node, path) {
  const dirs = [...node.dirs.values()].sort((a, b) => naturalOrder(a.name, b.name));
  const files = node.files.slice().sort((a, b) => naturalOrder(a.file || a.title, b.file || b.title));
  return [
    ...dirs.map(d => {
      const p = path + d.name + '/';
      const s = videoTreeStats(d);
      const where = s.sd === s.n ? 'SD card' : s.sd ? 'Internal storage + SD card' : '';
      return folderItem(videoDirName(d.name), 'folder', {
        id: 'vdir:' + p, sub: [d.dirs.size ? Fmt.plural(d.dirs.size, 'folder') : '', Fmt.plural(s.n, 'video'), where].filter(Boolean).join(' · '),
        detail: { title: videoDirName(d.name), meta: [Fmt.plural(s.n, 'video'), where].filter(Boolean) },
        load: async () => videoFolderItems(d, p),
      });
    }),
    ...files.map((v, i) => videoItem(v, files, i)),
  ];
}
function videoCat() {
  const H = Model.H;
  const n = (H.media || {}).videos || 0;
  const items = [];
  if (n) {
    items.push(folderItem('All Videos', 'video', { id: 'video:all', sub: Fmt.plural(n, 'video'), load: async () => { const v = await Model.videos(); return v.map((x, i) => videoItem(x, v, i)); } }));
    items.push(folderItem('Folders', 'folder', {
      id: 'video:folders', sub: 'Internal storage and SD card, folder by folder',
      load: async () => videoFolderItems(videoTree(await Model.videos()), ''),
    }));
  } else {
    items.push(infoItem('No videos on this device', 'Copy videos into the Movies folder on the Thor', 'video'));
  }
  const gtv = Model.app(GTV_PKG);
  if (gtv) items.push(googleTvFolder(gtv));
  return { id: 'video', label: 'Video', glyph: 'video', accent: CAT_ACCENT.video, wallKey: 'video', items };
}

/* Digivice's Video & TV wheel slot: TV and Video stay their own menus, opened from here. */
function videoTvCat() {
  const tv = tvCat();
  const video = videoCat();
  return {
    id: 'videotv', label: 'Video & TV', glyph: 'tv', accent: CAT_ACCENT.tv, wallKey: 'tv',
    items: [
      folderItem('TV', 'tv', { id: 'videotv:tv', sub: 'Apps and channels', children: tv.items, wallKey: 'tv' }),
      folderItem('Video', 'video', { id: 'videotv:video', sub: 'Movies and files', children: video.items, wallKey: 'video' }),
    ],
  };
}
function digiviceCategories() {
  const game = gameCat();
  game.label = 'Games';
  const photo = photoCat();
  photo.label = 'Photos';
  return [game, videoTvCat(), appsCat(), settingsCat(), musicCat(), photo];
}

// ---------- Photo ----------
function photoItem(p, list, i) {
  return mk({
    kind: 'photo', id: 'photo:' + p.id, label: p.title, sub: `${p.folder || 'Photos'} · ${new Date(p.added * 1000).toLocaleDateString()}`, photo: p,
    icon: { img: `/img/thumb?type=image&id=${p.id}&s=320`, shape: 'sq', style: 'photo', fallback: 'image' },
    run: () => Media.viewPhotos(list, i),
    options: () => [{ label: 'View', run: () => Media.viewPhotos(list, i) }, { label: 'Slideshow', run: () => Media.viewPhotos(list, i, true) },
      { label: 'Set as Background', run: () => setCustomBackground(`/img/thumb?type=image&id=${p.id}&s=1920`) }],
  });
}
function photoCat() {
  const n = (Model.H.media || {}).photos || 0;
  const items = [];
  if (n) {
    items.push(folderItem('All Photos', 'image', { id: 'photo:all', sub: Fmt.plural(n, 'photo'), load: async () => { const p = await Model.photos(); return p.map((x, i) => photoItem(x, p, i)); } }));
    items.push(folderItem('Albums', 'folder', {
      id: 'photo:albums', sub: 'Screenshots, camera and more',
      load: async () => groupBy(await Model.photos(), 'folder').map(([f, list]) => folderItem(f, 'folder', {
        id: 'palbum:' + f, sub: Fmt.plural(list.length, 'photo'),
        icon: { img: `/img/thumb?type=image&id=${list[0].id}&s=320`, shape: 'sq', style: 'photo', fallback: 'folder' },
        children: list.map((x, i) => photoItem(x, list, i)),
      })),
    }));
    items.push(screenshotsFolder());
    items.push(actionItem('Slideshow', 'play', async () => { const p = await Model.photos(); Media.viewPhotos(p, 0, true); }, { id: 'photo:slideshow', sub: 'Play every photo full screen' }));
  } else {
    items.push(infoItem('No photos on this device', 'Screenshots and pictures appear here', 'photo'));
  }
  appsOfKind('photo', 'photo').forEach(a => items.push(appItem(a, { sub: 'Photo app', wallKey: 'photo' })));
  items.push(...addedApps('photo', { wallKey: 'photo' }));
  items.push(addAppsFolder('photo'));
  return { id: 'photo', label: 'Photo', glyph: 'photo', accent: CAT_ACCENT.photo, wallKey: 'photo', items };
}

/* Cocoon's Picnic: screenshots grouped by the app or game they were taken in. */
function screenshotsFolder() {
  return folderItem('Screenshots by Game', 'shots', {
    id: 'photo:shots', sub: 'Grouped by the app or game they were taken in',
    load: async () => {
      const groups = await Api.get('/api/shots');
      if (!groups.length) return [infoItem('No screenshots yet', 'Screenshots you take show up here', 'image')];
      return groups.map(g => {
        const list = g.items.map(x => ({ id: x.id, title: g.app, folder: g.app, added: Math.round(x.time / 1000) }));
        const a = g.pkg && Model.app(g.pkg);
        return folderItem(g.app, 'image', {
          id: 'shots:' + g.app, sub: `${Fmt.plural(g.count, 'screenshot')} · latest ${Fmt.ago(g.latest)}`,
          icon: { img: `/img/thumb?type=image&id=${list[0].id}&s=320`, shape: 'sq', style: 'photo', fallback: 'image' },
          detail: { title: g.app, meta: [Fmt.plural(g.count, 'screenshot'), a ? a.label : ''], cards: list.slice(0, 3).map(x => ({ img: `/img/thumb?type=image&id=${x.id}&s=320` })) },
          children: list.map((x, i) => photoItem(x, list, i)),
        });
      });
    },
  });
}

// ---------- Apps / Network ----------
function appsCat() {
  const pinned = catApps('apps');
  const items = addedApps('apps', { wallKey: 'apps', sub: 'Pinned' });
  visibleApps().filter(a => !pinned.includes(a.pkg)).forEach(a => items.push(appItem(a, { wallKey: 'apps' })));
  items.push(addAppsFolder('apps'));
  return { id: 'apps', label: 'Apps', glyph: 'apps', accent: CAT_ACCENT.apps, wallKey: 'apps', items };
}
function networkCat() {
  const items = [actionItem('Internet Search', 'search', () => openUrl('https://www.google.com/', ''), { id: 'net:search', sub: 'Open the web browser' })];
  appsOfKind('network', 'network').forEach(a => items.push(appItem(a, { wallKey: 'network' })));
  items.push(...addedApps('network', { wallKey: 'network' }));
  items.push(notifControls('net:notifctl', 'Notification Controls', true));
  items.push(actionItem('Wi-Fi Settings', 'wifi', () => Native.openSettings('wifi'), { id: 'net:wifi' }));
  items.push(actionItem('Bluetooth Settings', 'bluetooth', () => Native.openSettings('bluetooth'), { id: 'net:bt' }));
  items.push(addAppsFolder('network'));
  return { id: 'network', label: 'Network', glyph: 'network', accent: CAT_ACCENT.network, wallKey: 'network', items };
}

// ---------- notification controls ----------
function notifAllowed(pkg) { return ((Model.settings().notifApps || {})[pkg]) !== false; }
async function setNotifAllowed(pkg, on) {
  const n = Object.assign({}, Model.settings().notifApps || {}, { [pkg]: on });
  await saveSetting('notifApps', n);
  loadSocial(true);
}
/* Which apps may notify you: the social apps (X, YouTube, Discord…) or every app that has posted something. */
function notifControls(id, label, socialOnly) {
  return folderItem(label, socialOnly ? 'friends' : 'bell', {
    id, sub: socialOnly ? 'Choose which social apps, like X and YouTube, can notify you' : 'Every app that has notified you',
    detail: { title: label, meta: [socialOnly ? 'Social apps' : 'All apps'], desc: 'Apps that are off don\u2019t show in Friends, Alerts or pop-up banners. Press A to switch one.' },
    load: async () => {
      const apps = (await Api.get('/api/notifapps')).filter(a => !socialOnly || a.social)
        .sort((a, b) => a.label.localeCompare(b.label, undefined, { sensitivity: 'base' }));
      if (!apps.length) return [infoItem('No apps yet', 'Apps show up here once they notify you', 'bell')];
      return apps.map(n => {
        const a = Model.app(n.pkg);
        return mk({
          kind: 'setting', id: id + ':' + n.pkg, label: n.label,
          icon: a ? appIcon(a) : { img: flatIcon(appIconUrl({ pkg: n.pkg, cls: '', updated: n.updated })), shape: 'sq', style: 'app', fallback: 'bell' },
          get sub() { return notifAllowed(n.pkg) ? 'Notifications On' : 'Notifications Off'; },
          run: async () => {
            const on = !notifAllowed(n.pkg);
            await setNotifAllowed(n.pkg, on);
            Sound.play(on ? 'ok' : 'back');
            XMB.refresh();
          },
        });
      });
    },
  });
}

// ---------- Friends ----------
function goAccounts() { XMB.goto('settings', ['set:accounts']); }
function setupItem(label, sub) { return actionItem(label, 'key', goAccounts, { sub, id: 'setup:' + label }); }

function steamFolder(st) {
  let children = [];
  if (!st.configured) {
    children.push(setupItem('Connect Steam', 'Add a Steam Web API key and your SteamID in Settings › Accounts'));
  } else {
    if (st.me) children.push(mk({ kind: 'friend', id: 'steam:me', label: st.me.name + ' (You)', subHtml: presence(st.me.state, st.me.game), icon: { img: st.me.avatar, shape: 'sq', style: 'photo round', fallback: 'user' }, friend: { src: 'Steam', avatar: st.me.avatar, game: st.me.game || '' }, run: () => openUrl(st.me.profile, STEAM_PKG) }));
    const friends = st.friends || [];
    const on = friends.filter(f => f.state > 0 || f.game);
    const off = friends.filter(f => !(f.state > 0 || f.game));
    const fi = f => mk({
      kind: 'friend', id: 'steam:' + f.id, label: f.name, subHtml: presence(f.state, f.game) + (f.state === 0 && f.lastOnline ? ' · ' + esc(Fmt.ago(f.lastOnline)) : ''),
      icon: { img: f.avatar, shape: 'sq', style: 'photo round', fallback: 'user' },
      friend: { src: 'Steam', avatar: f.avatar, game: f.game || '', lastOnline: f.lastOnline || 0 },
      detail: { title: f.name, meta: [f.game ? 'Playing ' + f.game : STEAM_STATES[f.state] || 'Offline', 'Steam'], action: 'Profile' },
      run: () => openUrl(f.profile, STEAM_PKG),
    });
    children.push(...on.map(fi));
    if (off.length) children.push(folderItem('Offline', 'user', { id: 'steam:offline', sub: Fmt.plural(off.length, 'friend'), children: off.map(fi) }));
    if (st.error) children.push(infoItem('Steam', st.error, 'warn'));
    if (!friends.length && !st.error) children.push(infoItem('No friends found', 'Your Steam friends list may be private', 'info'));
  }
  return folderItem('Steam', 'steam', {
    id: 'friends:steam', sub: st.configured ? `${st.online || 0} online · ${st.inGame || 0} in game` : 'Not connected',
    children, wallKey: 'friends',
    detail: st.configured ? { title: 'Steam', meta: [`${st.online || 0} friends online`, `${st.inGame || 0} in game`], cards: [] } : null,
  });
}

function discordFolder(d) {
  const children = [];
  if (!d.configured) {
    children.push(setupItem('Connect Discord', 'Add server IDs (Server Widget on) or Lanyard user IDs in Settings › Accounts'));
  }
  for (const f of d.friends || []) {
    children.push(mk({ kind: 'friend', id: 'dfriend:' + f.id, label: f.name, subHtml: presence(f.status, f.game),
      icon: f.avatar ? { img: f.avatar, shape: 'sq', style: 'photo round', fallback: 'user' } : { glyph: 'user' },
      friend: { src: 'Discord', avatar: f.avatar || '', game: f.game || '' } }));
  }
  for (const s of d.servers || []) {
    const sc = [];
    if (s.error) sc.push(infoItem(s.name, s.error, 'warn'));
    for (const v of s.voice || []) sc.push(infoItem(v.channel, `In voice: ${v.members.join(', ')}`, 'sound', { id: 'voice:' + s.id + v.channel }));
    for (const m of s.members || []) {
      sc.push(mk({ kind: 'friend', id: 'dmember:' + s.id + m.name, label: m.name,
        subHtml: presence(m.status, m.game) + (m.channel ? ` · in ${esc(m.channel)}` : ''),
        icon: m.avatar ? { img: m.avatar, shape: 'sq', style: 'photo round', fallback: 'user' } : { glyph: 'user' },
        friend: { src: s.name, avatar: m.avatar || '', game: m.game || '', channel: m.channel || '' } }));
    }
    if (s.invite) sc.push(actionItem('Open Server', 'discord', () => openUrl(s.invite, DISCORD_PKG), { id: 'dinv:' + s.id }));
    const inVoice = (s.voice || []).reduce((n, v) => n + v.members.length, 0);
    children.push(folderItem(s.name, 'discord', { id: 'dserver:' + s.id, sub: s.error ? 'Widget unavailable' : `${s.online || 0} online · ${inVoice} in voice`, children: sc }));
  }
  const app = Model.app(DISCORD_PKG);
  if (app) children.push(appItem(app, { id: 'open:discord', label: 'Open Discord', glyph: 'discord' }));
  const online = (d.friendsOnline || 0) + (d.servers || []).reduce((n, s) => n + (s.online || 0), 0);
  return folderItem('Discord', 'discord', { id: 'friends:discord', sub: d.configured ? `${online} online` : 'Not connected', children, wallKey: 'friends' });
}

function notifItem(n) {
  const a = Model.app(n.pkg);
  return mk({
    kind: 'notif', id: 'notif:' + n.key, label: n.title || n.app, sub: `${n.app} · ${Fmt.ago(n.time)}${n.text ? ' · ' + n.text : ''}`, notif: n,
    icon: a ? appIcon(a) : { glyph: APP_GLYPH[n.pkg] || 'bell' },
    detail: { title: n.title || n.app, meta: [n.app, Fmt.ago(n.time)], desc: n.text },
    run: () => report(Native.openNotification(n.key)),
  });
}

function xFolder(S) {
  const app = Model.app(X_PKG);
  const children = [];
  const links = [['Home', 'https://x.com/home'], ['Notifications', 'https://x.com/notifications'], ['Messages', 'https://x.com/messages'], ['Post', 'https://x.com/compose/post'], ['Explore', 'https://x.com/explore']];
  const notifs = (S.notifications || []).filter(n => n.pkg === X_PKG);
  notifs.slice(0, 15).forEach(n => children.push(notifItem(n)));
  links.forEach(([l, u]) => children.push(actionItem(l, l === 'Messages' ? 'chat' : l === 'Notifications' ? 'bell' : 'x', () => openUrl(u, X_PKG), { id: 'x:' + l, sub: 'X' })));
  if (app) children.push(appItem(app, { id: 'open:x', label: 'Open X', glyph: 'x' }));
  return folderItem('X', 'x', { id: 'friends:x', sub: notifs.length ? Fmt.plural(notifs.length, 'recent notification') : 'Posts, messages, notifications', children, wallKey: 'friends' });
}

function friendsCat() {
  const S = Model.social;
  const items = [];
  if (!S) {
    items.push(infoItem('Loading friends…', 'Checking Steam, Discord and notifications', 'friends'));
  } else {
    items.push(steamFolder(S.steam || {}));
    items.push(discordFolder(S.discord || {}));
    if (Model.app(X_PKG)) items.push(xFolder(S));
    const yt = Model.app(YT_PKG);
    if (yt) {
      const vids = (S.youtube && S.youtube.videos) || [];
      const ytn = (S.notifications || []).filter(n => n.pkg === YT_PKG);
      const children = [...ytn.slice(0, 10).map(notifItem), ...vids.map(v => ytVideoItem(v, 'fyt:'))];
      children.push(actionItem('Subscriptions', 'youtube', () => openUrl('https://www.youtube.com/feed/subscriptions', YT_PKG), { id: 'fyt:subs' }));
      if (!(S.youtube && S.youtube.configured)) children.push(setupItem('Follow Channels', 'Add YouTube channel IDs in Settings › Accounts'));
      items.push(folderItem('YouTube', 'youtube', { id: 'friends:youtube', sub: vids.length ? Fmt.plural(vids.length, 'new video') : 'Channels and notifications', children, wallKey: 'friends' }));
    }
    const notes = S.notifications || [];
    items.push(folderItem('Notifications', 'bell', {
      id: 'friends:notifs', sub: S.listener ? Fmt.plural(notes.length, 'notification') : 'Notification access is off',
      children: notes.length ? notes.map(notifItem) : [infoItem('No notifications', S.listener ? 'Messages from social apps show up here' : 'Turn on Notification Access in Settings › System Settings', 'bell')],
      wallKey: 'friends',
    }));
  }
  items.push(...addedApps('friends', { wallKey: 'friends' }));
  items.push(notifControls('friends:notifctl', 'Notification Controls', true));
  items.push(setupItem('Set Up Accounts', 'Steam, Discord and YouTube'));
  items.push(addAppsFolder('friends'));
  return { id: 'friends', label: 'Friends', glyph: 'friends', accent: CAT_ACCENT.friends, wallKey: 'friends', items };
}

// ---------- Settings ----------
async function saveSetting(key, value) {
  Model.H.settings[key] = value;
  applySettings(Model.H.settings);
  // Icons are drawn when items are made: new ones need the categories rebuilt.
  if (key === 'themeIcons' || key === 'themedIcons' || key === 'topLayout' || key === 'digiviceSkin') XMB.setCategories(Model.categories());
  XMB.refresh();
  try { await Api.post('/api/settings', { [key]: value }); } catch (e) { Panels.error('Could not save the setting'); }
}
function setCustomBackground(url) {
  Model.H.settings.customBg = url;
  Model.H.settings.bgMode = 'custom';
  applySettings(Model.H.settings);
  Api.post('/api/settings', { customBg: url, bgMode: 'custom' });
  Panels.toast('Background changed', 'image');
}
const ONOFF = [[true, 'On'], [false, 'Off']];
/* A setting's sub is its value, which the Digivice's list shows too. Other items whose sub is one say so with value: true. */
function setting(label, key, choices, g, o = {}) {
  const cur = () => Model.settings()[key];
  const labelOf = v => { const c = choices.find(x => x[0] === v); return c ? c[1] : String(v); };
  return mk(props({
    kind: 'setting', id: 'set:' + key, label, icon: { glyph: g },
    get sub() { return labelOf(cur()); },
    run: () => Panels.choose(label, choices.map(c => ({ label: c[1], value: c[0], checked: c[0] === cur() })), v => saveSetting(key, v)),
  }, o));
}
/* A setting whose choices come from the current theme: a value this theme doesn't offer counts as its first choice. */
function themeOption(label, key, choices, g, desc) {
  const cur = () => { const v = Model.settings()[key]; return choices.some(c => c[0] === v) ? v : choices[0][0]; };
  return mk({
    kind: 'setting', id: 'set:' + key, label, icon: { glyph: g }, detail: { title: label, desc },
    get sub() { return choices.find(c => c[0] === cur())[1]; },
    run: () => Panels.choose(label, choices.map(c => ({ label: c[1], value: c[0], checked: c[0] === cur() })), v => saveSetting(key, v)),
  });
}
function textSetting(label, key, g, o = {}) {
  const cur = () => String(Model.settings()[key] || '');
  return mk({
    kind: 'setting', id: 'set:' + key, label, icon: { glyph: g },
    get sub() { const v = cur(); if (!v) return 'Not set'; return o.secret ? '••••••••' + v.slice(-4) : v; },
    run: () => Panels.input(label, o.hint || '', cur(), v => { saveSetting(key, v.trim()).then(() => Native.refreshSocial()); }, o.secret),
  });
}
async function customBgChoices() {
  const out = [];
  const custom = (Model.H.wallpapers || {}).custom || [];
  custom.forEach((u, i) => out.push(mk({ kind: 'photo', id: 'cbg:' + i, label: 'Wallpaper ' + (i + 1), sub: 'From Crosswave/wallpapers/custom', icon: { img: u.replace('w=1920', 'w=480'), shape: 'sq', style: 'photo' }, run: () => setCustomBackground(u) })));
  Object.entries(WALLS).forEach(([k, list]) => list.forEach((u, i) => out.push(mk({ kind: 'photo', id: 'wbg:' + k + i, label: `${k.toUpperCase()} ${i + 1}`, sub: 'Built-in wallpaper', icon: { img: u, shape: 'sq', style: 'photo' }, run: () => setCustomBackground(u) }))));
  try {
    const photos = await Model.photos();
    photos.slice(0, 60).forEach(p => out.push(mk({ kind: 'photo', id: 'pbg:' + p.id, label: p.title, sub: p.folder, icon: { img: `/img/thumb?type=image&id=${p.id}&s=320`, shape: 'sq', style: 'photo' }, run: () => setCustomBackground(`/img/thumb?type=image&id=${p.id}&s=1920`) })));
  } catch (e) { /* no photo access */ }
  return out;
}
function reloadConfig() {
  const changed = Native.reloadConfig();
  Panels.toast(changed ? 'Loaded Crosswave/config.json' : 'No changes in Crosswave/config.json', 'refresh');
  setTimeout(() => CB.reload(), 600);
}
function explainSocial() {
  Panels.alert('How Friends Work',
    'Steam: friends online and the games they are playing, using your Steam Web API key and SteamID (your profile and friends list must be visible).\n' +
    'Discord: who is online, in voice channels or playing, for servers that turn on Server Widget. Friends who join the Lanyard server can also share their status.\n' +
    'YouTube and X: new videos from channels you follow, and notifications from the apps.\n\n' +
    'Tip: put these values in Crosswave/config.json from the Mac, then choose "Load /Crosswave/config.json".');
}

/* Stored by Android (whether Crosswave's bottom-screen activity is enabled), not in settings.json.
   One screen: the bottom screen goes back to Android's launcher, and the quick menu and banners show up top. */
function bottomScreenSetting() {
  const on = () => (Model.H.perms || {}).bottomScreen !== false;
  return mk({
    kind: 'setting', id: 'set:bottomScreen', label: 'Screens', icon: { glyph: 'nds' },
    get sub() { return on() ? 'Two screens · Crosswave on both' : 'One screen · Crosswave on top only'; },
    detail: { title: 'Screens', desc: 'Two Screens puts Crosswave\u2019s companion on the bottom screen. One Screen is for playing on the top screen alone: the bottom screen goes back to Android\u2019s launcher, and the quick settings, notifications and pop-up banners show on the top screen.' },
    run: () => Panels.choose('Screens', [[true, 'Two Screens'], [false, 'One Screen']].map(([v, l]) => ({ label: l, value: v, checked: v === on() })), v => {
      Model.H.perms.bottomScreen = v;
      Native.setBottomScreen(v);
      Quick.close();
      XMB.refresh();
    }),
  });
}

/* Android gives its permission only on a page of its own, which Crosswave can open. */
function edgeBarSetting() {
  const perms = () => Model.H.perms || {};
  const on = () => !!Model.settings().edgeBar;
  return setting('Swipe-Up Tabs', 'edgeBar', ONOFF, 'nds', {
    get sub() { return !on() ? 'Off' : !perms().bottomScreen ? 'On · needs Two Screens' : perms().overlay ? 'On' : 'On · needs Display over other apps'; },
    detail: { title: 'Swipe-Up Tabs', desc: 'Swipe up from the bottom edge of the bottom screen, over any app, for Music, Friends and Home. A swipe down or a tap elsewhere hides them. Needs Android\u2019s \u201cDisplay over other apps\u201d.' },
    run: () => Panels.choose('Swipe-Up Tabs', ONOFF.map(([v, l]) => ({ label: l, value: v, checked: v === on() })), async v => {
      await saveSetting('edgeBar', v);
      if (v && !perms().overlay) {
        Panels.confirm('Display over other apps', 'Android has to allow the tabs over other apps. On the next page, choose Crosswave and turn on \u201cAllow display over other apps\u201d.',
          () => Native.openSettings('overlay'), 'Open Settings');
      }
    }),
  });
}

/* Settings › Theme Settings › Theme: Crosswave, every theme Cocoon downloaded, your own, and CrossBar Classic. */
async function themeItems() {
  const list = await Api.get('/api/themes');
  return list.map(t => {
    const classic = t.id === 'classic';
    const prev = classic ? (wallsFor('game')[0] || '') : t.preview;
    return mk({
      kind: 'theme', id: 'theme:' + t.id, label: t.name, themeInfo: t,
      get sub() { return Model.settings().theme === t.id ? 'Current theme' : t.source === 'Cocoon' ? 'From Cocoon' : t.source === 'built-in' ? 'Built in' : 'Your theme'; },
      icon: prev ? { img: prev, shape: 'wide', style: 'tile', fallback: 'palette' } : { glyph: 'palette' },
      detail: { title: t.name, meta: [t.source === 'Cocoon' ? 'From Cocoon' : t.source === 'built-in' ? 'Built in' : 'Your theme', t.author ? 'By ' + t.author : ''], desc: t.description, action: 'Apply' },
      run: () => applyTheme(t),
    });
  });
}
async function applyTheme(t) {
  if (Model.settings().theme === t.id) return Panels.toast(t.name + ' is already on', 'palette');
  Sound.play('ok');
  await saveSetting('theme', t.id);
  await CB.reload(true);
  Panels.toast('Theme: ' + t.name, 'palette');
}

/* A clip of the live background, or Off, in the words of its rows and of the list under Animation. */
function clipName(id) {
  if (!id || id === 'off') return 'Off';
  const name = id === 'preview' ? 'Preview' : id.replace(/\.lkd$/i, '').replace(/_/g, ' ');
  return id === Pioneer.missing ? 'Can\u2019t read ' + name : name;
}
/* The list opens with what's in the folder right then. The chosen clip stays in it while its file is gone. */
async function chooseClip(row) {
  let files = [];
  try { files = await Api.get('/api/lkd'); } catch (e) { /* Off and the chosen clip are still there */ }
  if ((XMB.current() || {}).id !== row.id || Overlay.top()) return;
  const cur = Model.settings().pioneerAnim || 'off';
  Panels.choose(row.label, [...new Set(['off', ...files, cur])].map(id => ({ label: clipName(id), value: id, checked: id === cur })), v => saveSetting('pioneerAnim', v));
}
function pioneerItems() {
  return [
    mk({
      kind: 'setting', id: 'set:pioneerAnim', label: 'Animation', icon: { glyph: 'display' },
      detail: { title: 'Animation', desc: 'An .lkd animation behind the whole menu. Off uses the theme. It ignores the wheel, widgets and touch, and it pauses while an app is open or the screen is off.' },
      get sub() { return clipName(Model.settings().pioneerAnim); },
      run: chooseClip,
    }),
    setting('Playback Speed', 'pioneerSpeed', [[0.5, 'Half'], [1, 'Normal'], [1.5, 'Fast'], [2, 'Double']], 'refresh', { detail: { title: 'Playback Speed', desc: 'Normal is one frame every 60 ms, the pace of the old Pioneer clips. Drawing still stops at the 30 or 60 FPS preset.' } }),
    setting('Brightness', 'pioneerDim', [[0.35, 'Dim'], [0.7, 'Medium'], [1, 'Bright']], 'display', { detail: { title: 'Brightness', desc: 'How bright the animation is behind the menu.' } }),
    setting('Scale', 'pioneerScale', [['stretch', 'Stretch to fill'], ['crop', 'Crop/zoom to fill']], 'display', { detail: { title: 'Scale', desc: 'Both fill the whole screen. Stretch to fill shows all of the clip in the screen\u2019s shape. Crop/zoom to fill keeps the clip\u2019s own shape and trims the edges.' } }),
    setting('Bottom Screen', 'pioneerSpan', [[false, 'Top only'], [true, 'Span both screens']], 'nds', { detail: { title: 'Bottom Screen', desc: 'Span both screens shares one picture. The top screen shows the upper 1920×1080. The bottom screen shows a centered 1240-wide band of the lower half. Top only leaves the bottom screen on the theme.' } }),
    actionItem('Import from Storage', 'folder', () => Native.pickLkd(), { id: 'set:pioneerImport', sub: 'Copy an .lkd file into Crosswave/lkd' }),
    actionItem('Import from a Link', 'link', () => Panels.input('Import from a Link', 'An https link to an .lkd file. It is copied onto this Thor.', '', v => {
      if (v && String(v).trim() && Native.importLkdUrl) Native.importLkdUrl(String(v).trim());
    }), { id: 'set:pioneerUrl', sub: 'https only' }),
  ];
}

function settingsCat() {
  const H = Model.H;
  const perms = H.perms || {};
  const lightsOn = (H.device || {}).joystickLights;
  const wallSets = (H.theme && H.theme.wallSets) || [], lives = (H.theme && H.theme.lives) || [];
  const theme = folderItem('Theme Settings', 'palette', {
    id: 'set:theme', get sub() { return ((Model.H.theme || {}).name || 'Crosswave') + ' · icons, wallpaper, sounds, music and lights'; }, children: [
      folderItem('Theme', 'palette', { id: 'set:themes', value: true, get sub() { return (Model.H.theme || {}).name || 'Crosswave'; }, load: themeItems }),
      setting('Top Screen', 'topLayout', [['xmb', 'Crosswave XMB'], ['digivice', 'Digivice']], 'display', {
        detail: { title: 'Top Screen', desc: 'Crosswave XMB is the horizontal menu. Digivice is a circular side wheel, with widgets and pinned apps on the rest of the screen.' },
      }),
      setting('Digivice Look', 'digiviceSkin', [['stranger', 'Time Stranger'], ['sleuth', 'Cyber Sleuth']], 'palette', {
        detail: { title: 'Digivice Look', desc: 'Time Stranger is an amber glass crescent. Cyber Sleuth is a cobalt ring.' },
      }),
      setting('Digivice Dock', 'digiviceDock', [['left', 'Left'], ['right', 'Right']], 'display'),
      setting('Digivice Size', 'digiviceSize', [['standard', 'Standard'], ['compact', 'Compact']], 'display', {
        detail: { title: 'Digivice Size', desc: 'Standard gives the wheel about half the screen width. Compact leaves more room for widgets.' },
      }),
      setting('Theme Icons', 'themeIcons', ONOFF, 'apps', { detail: { title: 'Theme Icons', desc: 'Draws the menu\u2019s own icons (categories, folders and settings) as the theme\u2019s glass orbs.' } }),
      setting('Themed App Icons', 'themedIcons', ONOFF, 'apps', { detail: { title: 'Themed App Icons', desc: 'Apps with an Android 13 themed icon, and apps Crosswave has a symbol for (emulators, browsers, Settings, Files and others), get the theme\u2019s orb too.' } }),
      setting('Theme Sounds', 'themeSounds', ONOFF, 'sound'),
      setting('Theme Music', 'themeMusic', ONOFF, 'music', { detail: { title: 'Theme Music', desc: 'Plays the theme\u2019s background music while the menu is on screen. It steps aside when other music or videos play.' } }),
      ...(lightsOn ? [setting('Stick Lights', 'stickLights', [['theme', 'Theme Colors'], ['media', 'Match Media'], ['off', 'My Own Colors']], 'stick', {
        detail: { title: 'Stick Lights', desc: 'Theme Colors lights the joysticks in the theme\u2019s colors. Match Media follows the artwork of what\u2019s playing. My Own Colors keeps the colors from the Thor\u2019s settings. Crosswave only sets them while it\u2019s the home screen.' } })] : []),
      setting('Background', 'bgMode', [['theme', 'Theme Wallpaper'], ['wallpapers', 'CrossBar Wallpapers and Wave'], ['wave', 'Wave Only'], ['custom', 'Custom Image']], 'image'),
      setting('Theme Background Animation', 'themeAnim', ONOFF, 'display', { detail: { title: 'Theme Background Animation', desc: 'For themes with their own backgrounds: a picture for each category that changes like CrossBar\u2019s wallpapers, with the theme\u2019s moving light over it. Off keeps the theme\u2019s one wallpaper.' } }),
      ...(wallSets.length > 1 ? [themeOption('Theme Backgrounds', 'themeWallSet', [...wallSets.map(x => [x.id, x.name]), ['all', 'All of Them']], 'image',
        'Which of the theme\u2019s sets of category backgrounds to show. All of Them takes turns between every set.')] : []),
      ...(lives.length ? [themeOption('Live Wallpaper', 'themeLive', [['off', 'Off'], ...lives.map(x => [x.id, x.name])], 'display',
        'An animated wallpaper from the theme that plays behind every category in place of the backgrounds. It pauses while a game or app covers the menu.')] : []),
      folderItem('Live Background', 'display', {
        id: 'set:pioneer', value: true,
        get sub() {
          return clipName(Model.settings().pioneerAnim);
        },
        children: pioneerItems(),
      }),
      setting('Wave Color', 'waveColor', [['auto', 'Match Selection'], ['month', 'Change Every Month'], ['blue', 'Blue'], ['purple', 'Purple'], ['red', 'Red'], ['green', 'Green'], ['gold', 'Gold'], ['pink', 'Pink'], ['teal', 'Teal'], ['orange', 'Orange'], ['silver', 'Silver']], 'palette'),
      setting('Light Wave Over Theme Wallpaper', 'themeWave', ONOFF, 'display', { detail: { title: 'Light Wave Over Theme Wallpaper', desc: 'Draws CrossBar\u2019s moving light wave over the theme\u2019s wallpaper too.' } }),
      setting('Wave Over Wallpapers', 'waveOverlay', ONOFF, 'display'),
      setting('Rotate Wallpapers', 'rotateSec', [[8, 'Every 8 Seconds'], [15, 'Every 15 Seconds'], [30, 'Every 30 Seconds'], [60, 'Every Minute'], [0, 'Off']], 'refresh'),
      setting('Game Art Backgrounds', 'heroArt', ONOFF, 'image'),
      folderItem('Custom Background', 'image', { id: 'set:custombg', sub: 'Pick a photo or wallpaper', load: customBgChoices }),
    ],
  });
  const perf = folderItem('Performance Settings', 'battery', {
    id: 'set:perf', get sub() { return (PERF_PRESETS[Model.settings().perfPreset] || PERF_PRESETS.smooth60).label; }, children: [
      setting('Frame Rate and Battery', 'perfPreset', Object.entries(PERF_PRESETS).map(([k, p]) => [k, p.label]), 'battery'),
    ],
  });
  const sound = folderItem('Sound Settings', 'sound', {
    id: 'set:sound', sub: 'Menu sounds', children: [
      setting('Menu Sounds', 'sounds', ONOFF, 'sound'),
      setting('Menu Sound Volume', 'soundVol', [[0.3, 'Low'], [0.6, 'Medium'], [1, 'High']], 'sound'),
    ],
  });
  const dt = folderItem('Date and Time Settings', 'clock', {
    id: 'set:time', sub: 'Clock format', children: [
      setting('Clock Format', 'clock24', [[false, '12-Hour'], [true, '24-Hour']], 'clock'),
      setting('Show Date', 'showDate', ONOFF, 'clock'),
      actionItem('System Date and Time', 'clock', () => Native.openSettings('date'), { id: 'set:sysdate' }),
    ],
  });
  const multi = (H.platforms || []).filter(p => (p.players || []).length > 1);
  const games = folderItem('Game Settings', 'game', {
    id: 'set:games', sub: 'ROM folder, artwork and emulators', children: [
      infoItem('ROM Folder', (H.settings || {}).romRoot || '', 'folder', { id: 'set:romroot', value: true }),
      actionItem('Grant ROM Folder Access', 'key', () => Native.requestRomAccess(), { id: 'set:romtree', get sub() { return (Model.H.perms || {}).romTree ? 'Granted' : 'Lets emulators open games directly from the folder'; } }),
      actionItem('Rescan Games', 'refresh', rescan, { id: 'set:rescan', sub: Fmt.plural(H.games.length, 'game') + ' found' }),
      setting('Download Game Artwork', 'downloadArt', ONOFF, 'image'),
      setting('Game Descriptions from Wikipedia', 'onlineGameInfo', ONOFF, 'info'),
      folderItem('Default Emulators', 'game', {
        id: 'set:emus', sub: 'Choose which emulator runs each system',
        children: multi.length ? multi.map(p => actionItem(p.name, p.glyph, () => chooseEmulator(p), { id: 'set:emu:' + p.id, value: true, sub: p.emulator || '' })) : [infoItem('Only one emulator per system', '', 'info')],
      }),
    ],
  });
  const accounts = folderItem('Accounts', 'key', {
    id: 'set:accounts', sub: 'Steam, Discord and YouTube', children: [
      textSetting('Steam Web API Key', 'steamApiKey', 'steam', { secret: true, hint: 'Create one at steamcommunity.com/dev/apikey' }),
      textSetting('Steam ID', 'steamId', 'steam', { hint: 'Your 17-digit SteamID64 or custom profile name' }),
      textSetting('Discord Server IDs', 'discordServers', 'discord', { hint: 'Comma-separated IDs of servers with Server Widget turned on' }),
      textSetting('Discord Friends (Lanyard IDs)', 'discordUserIds', 'discord', { hint: 'User IDs of friends who joined the Lanyard server' }),
      textSetting('YouTube Channel IDs', 'youtubeChannels', 'youtube', { hint: 'Comma-separated channel IDs that start with UC' }),
      actionItem('Load /Crosswave/config.json', 'refresh', reloadConfig, { id: 'set:config', sub: 'Enter keys from the Mac instead of the Thor' }),
      actionItem('How Friends Work', 'info', explainSocial, { id: 'set:explain' }),
    ],
  });
  const lights = (H.device || {}).joystickLights;
  const music = folderItem('Media Settings', 'music', {
    id: 'set:music', sub: 'Music folders, music during games, downloads', children: [
      setting('Include All Audio Folders', 'musicAllFolders', ONOFF, 'music'),
      setting('Music During Games', 'musicDuringGames', ONOFF, 'game'),
      setting('Organize Downloaded Episodes', 'organizeEpisodes', ONOFF, 'video'),
      actionItem('Clear Recently Played Media', 'trash', () => { Native.clearMediaHistory(); Panels.toast('Cleared what media apps played', 'trash'); },
        { id: 'set:mediahist', sub: 'Shown on media apps\' pages on the bottom screen' }),
    ],
  });
  const sys = (label, g, which, o = {}) => actionItem(label, g, () => report(Native.openSettings(which)), props({ id: 'sys:' + which }, o));
  const notifs = folderItem('Notification Settings', 'bell', {
    id: 'set:notifs', sub: 'Pop-up banners, and which apps can notify you', children: [
      setting('Pop-up Banners', 'banners', ONOFF, 'bell', { detail: { title: 'Pop-up Banners', desc: 'New notifications slide in on the bottom screen (or the top screen with One Screen).' } }),
      notifControls('set:notifsocial', 'Social Apps', true),
      notifControls('set:notifall', 'All Apps', false),
      sys('Notification Access', 'bell', 'notifications', { value: true, get sub() { return (Model.H.perms || {}).listener ? 'On' : 'Off · needed for Friends, Alerts and Now Playing'; } }),
    ],
  });
  const hidden = folderItem('Hidden Apps', 'apps', {
    id: 'set:hidden', get sub() { const n = (Model.settings().hidden || []).length; return n ? Fmt.plural(n, 'hidden app') : 'No hidden apps'; },
    load: async () => {
      const list = (Model.settings().hidden || []).map(p => Model.app(p)).filter(Boolean);
      if (!list.length) return [infoItem('No hidden apps', 'Options › Hide App on any app hides it from every category', 'info')];
      return list.map(a => mk({ kind: 'setting', id: 'hidden:' + a.pkg, label: a.label, icon: appIcon(a),
        get sub() { return isHidden(a.pkg) ? 'Hidden · press A to show it again' : 'Shown again'; },
        run: async () => { await setHidden(a.pkg, !isHidden(a.pkg)); Sound.play('ok'); XMB.refresh(); } }));
    },
  });
  const system = folderItem('System Settings', 'settings', {
    id: 'set:system', sub: 'Wi-Fi, display, permissions, home screen', children: [
      sys('Wi-Fi', 'wifi', 'wifi'), sys('Bluetooth', 'bluetooth', 'bluetooth'), sys('Display', 'display', 'display'),
      sys('Sound', 'sound', 'sound'), sys('Battery', 'battery', 'battery'), sys('Storage', 'storage', 'storage'), sys('Apps', 'apps', 'apps'),
      hidden,
      actionItem('Shizuku', 'key', () => { Native.quick('shizuku', ''); Panels.toast('Say yes in Shizuku so the quick settings can switch Wi-Fi and Bluetooth', 'key'); }, {
        id: 'sys:shizuku', value: true, get sub() { return ({ granted: 'Allowed · the quick settings switch Wi-Fi and Bluetooth', running: 'Not allowed yet · press A to ask', stopped: 'Not running', missing: 'Not installed' })[(Model.H.perms || {}).shizuku] || ''; } }),
      actionItem('Default Home App', 'home', () => Native.requestDefaultHome(), { id: 'sys:home', get sub() { return (Model.H.perms || {}).home ? 'Crosswave is the home screen' : 'Make Crosswave the home screen'; } }),
      ...((H.device || {}).dualScreen ? [bottomScreenSetting(), edgeBarSetting()] : []),
      sys('Android Settings', 'settings', 'all'),
      setting('Theme Development Mode', 'devMode', ONOFF, 'palette', {
        detail: { title: 'Theme Development Mode', desc: 'Loads the menu from /Crosswave/dev-www and allows USB debugging of the menu. Leave this off unless you are editing the theme.' },
        run: () => Panels.choose('Theme Development Mode', ONOFF.map(([v, l]) => ({ label: l, value: v, checked: v === !!Model.settings().devMode })),
          v => saveSetting('devMode', v).then(() => Panels.toast('Restart Crosswave to apply', 'refresh'))),
      }),
    ],
  });
  const dev = H.device || {};
  const about = infoItem('About Crosswave', `Version ${dev.version || ''} · ${dev.model || ''} · Android ${dev.android || ''}`, 'info', { id: 'set:about' });
  return {
    id: 'settings', label: 'Settings', glyph: 'settings', accent: CAT_ACCENT.settings, wallKey: 'settings',
    items: [theme, perf, sound, dt, games, notifs, accounts, music, system, about],
  };
}
