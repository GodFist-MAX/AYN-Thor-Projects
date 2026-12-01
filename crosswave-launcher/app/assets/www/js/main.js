'use strict';
/* The top page: loads everything, routes the controller to whatever is in front, and keeps the bottom
   screen in step (or, in single-screen mode, shows the details and the quick panel up here). */

const Settings = {
  s: {},
  get(k) { return this.s[k]; },
  async set(patch) {
    Object.assign(this.s, patch);
    try { await Api.post('/api/settings', patch); } catch (e) { Toast.show('Could not save that setting'); }
    Native.settingsChanged();
  },
  single() { return this.s.screenMode === 'single' || !App.hasBottom; },
};

const UI = {
  stack: [],
  top() { return this.stack.length ? this.stack[this.stack.length - 1] : Home; },
  push(v) {
    this.stack.push(v);
    $('#overlays').appendChild(v.el);
    requestAnimationFrame(() => v.el.classList.add('show'));
    document.documentElement.classList.add('ovl');
    this.mark();
    App.changed();
  },
  mark() { document.documentElement.classList.toggle('full', this.stack.some(v => v.el.classList.contains('grid') || v.el.classList.contains('viewer'))); },
  pop(v) {
    const i = this.stack.indexOf(v);
    if (i < 0) return;
    this.stack.splice(i, 1);
    v.el.classList.remove('show');
    setTimeout(() => v.el.remove(), 220);
    document.documentElement.classList.toggle('ovl', this.stack.length > 0);
    this.mark();
    App.changed();
  },
  closeAll() { while (this.stack.length) this.pop(this.stack[this.stack.length - 1]); },
  /* Apps were hidden or shown: open grids rebuild their items. */
  refreshGrids() {
    for (const v of this.stack) if (v instanceof GridView && v.o.title === 'All Apps') v.setItems(Views.appItems());
  },
};

const App = {
  hasBottom: false,
  quickBottom: false,
  timer: 0,
  lastVm: '',

  async boot() {
    Sound.init();
    Home.init();
    window.CW = {
      key: (k, rep) => this.key(k, rep),
      fromBottom: cmd => this.fromBottom(cmd),
      onResume: () => this.onResume(),
      onPause: () => this.onPause(),
      onHome: () => this.onHome(),
      reload: keep => this.reload(keep),
      onNotif: n => this.onNotif(n),
    };
    try { this.hasBottom = !!Native.hasBottomScreen(); } catch (_) {}
    await this.reload(false);
    $('#boot').classList.add('gone');
    setInterval(() => this.tick(), 5000);
    this.tick();
    if (!ON_DEVICE) this.desktopKeys();
  },

  async reload(keep) {
    let d;
    try { d = await Api.get('/api/home'); } catch (e) { Toast.show('Could not load the home screen'); return; }
    Settings.s = d.settings || {};
    Data.set(d);
    if (d.device) this.hasBottom = !!d.device.dualScreen;
    Theme.apply(d.theme);
    Theme.wall($('#wall'), d.theme.wall.main, d.theme.wall.mainType);
    Sound.on = Settings.get('sounds') !== false;
    Sound.userVol = Settings.get('soundVol') || 1;
    Sound.setVol((Sound.themeVol || 0.55) * Sound.userVol);
    Clock.h24 = !!Settings.get('clock24');
    document.documentElement.classList.toggle('single', Settings.single());
    document.documentElement.classList.toggle('square', parseFloat(getComputedStyle(document.documentElement).getPropertyValue('--round')) < 30);
    this.perf();
    Layout.load(Settings.get('home'));
    Home.build();
    this.bottomEvent({ type: 'theme', stamp: Theme.stamp });
    this.changed(true);
    this.tick();
  },
  perf() {
    const p = Settings.get('perfPreset') || 'smooth60';
    document.documentElement.classList.toggle('lite', p.startsWith('battery'));
  },
  dual() { return !Settings.single(); },

  /* The selection changed somewhere: tell the bottom screen (or the single-screen caption) shortly. */
  changed(now) {
    clearTimeout(this.timer);
    const send = () => {
      const v = UI.top().vm ? UI.top().vm() : Home.vm();
      if (Settings.single()) { Single.show(v); return; }
      const j = JSON.stringify(v);
      if (j === this.lastVm) return;
      this.lastVm = j;
      Native.bottom(j);
    };
    if (now) send(); else this.timer = setTimeout(send, 40);
  },
  bottomEvent(o) {
    if (Settings.single()) return;
    try { Native.bottomEvent(JSON.stringify(o)); } catch (_) {}
  },

  key(k, rep) {
    Home.wake();
    if (Single.quickOpen()) { QuickPanel.key(k); return; }
    if (this.quickBottom) {
      this.bottomEvent({ type: 'key', k });
      return;
    }
    // R1 is the quick menu everywhere, as the status pill's hint says.
    if (k === 'r1') { this.quick(); return; }
    const v = UI.top();
    v.key(k, rep);
  },

  quick() {
    if (Settings.single()) { Single.openQuick(); return; }
    this.quickBottom = true;
    this.bottomEvent({ type: 'quick', open: true });
  },

  fromBottom(c) {
    if (!c) return;
    switch (c.cmd) {
      case 'ok': UI.top().key('ok'); break;
      case 'options': UI.top().key('options'); break;
      case 'move': UI.top().key(c.dir); break;
      case 'quickClosed': this.quickBottom = false; break;
      case 'settings': this.quickBottom = false; UI.closeAll(); SettingsView.open(); break;
      case 'mode': this.quickBottom = false; this.setMode(c.mode); break;
      case 'settingsChanged': this.reload(true); break;
      case 'home': this.onHome(); break;
      case 'search': Views.search(); break;
      case 'drawer': Views.drawer(); break;
      case 'need': this.lastVm = ''; this.changed(true); break;
      default:
    }
  },

  async setMode(m) {
    Sound.play('swap');
    await Settings.set({ screenMode: m });
    Native.setScreenMode(m);
    document.documentElement.classList.toggle('single', Settings.single());
    Home.build();
    this.lastVm = '';
    this.changed(true);
    this.tick();
    Toast.show(m === 'single' ? 'Single screen: details and the quick menu are on this screen' : 'Dual screen: the bottom screen follows your selection');
  },

  onResume() {
    this.quickBottom = false;
    this.reload(true);
  },
  onPause() {
    Single.closeQuick(true);
    Native.setTextMode(false);
  },
  /* Home pressed while the home is already up: back to the first row, as Cocoon does. */
  onHome() {
    Single.closeQuick(true);
    if (this.quickBottom) { this.quickBottom = false; this.bottomEvent({ type: 'quick', open: false }); }
    if (UI.stack.length) { UI.closeAll(); Sound.play('back'); return; }
    if (Home.moving) Home.endMove();
    if (Home.rows.length) Home.setFocus(0, Math.min(1, Home.rows[0].list.length - 1));
  },

  async onNotif(n) {
    this.notifs(n);
  },
  async notifs(posted) {
    try {
      const d = await Api.get('/api/notifs');
      Home.badges(d.counts);
      if (posted && posted.fresh && Settings.get('banners') && Settings.single()) Single.banner(posted);
    } catch (_) {}
  },

  tick() {
    if (Settings.single()) Single.status();
  },

  /* Arrow keys and letters stand in for the controller in a desktop browser. */
  desktopKeys() {
    const map = { ArrowUp: 'up', ArrowDown: 'down', ArrowLeft: 'left', ArrowRight: 'right', Enter: 'ok', Escape: 'back',
      Backspace: 'back', y: 'options', x: 'x', s: 'start', r: 'r1', l: 'l1', q: 'l2', e: 'r2' };
    window.addEventListener('keydown', e => {
      if (e.target.tagName === 'INPUT' && !['Escape', 'ArrowDown', 'Enter'].includes(e.key)) return;
      const k = map[e.key];
      if (!k) return;
      e.preventDefault();
      this.key(k, e.repeat);
    });
  },
};

/* Single-screen mode: the selected item's name and details, the status pill, banners and the quick panel, up here. */
const Single = {
  show(v) {
    const c = $('#caption');
    if (!v || v.kind === 'none') { c.innerHTML = ''; return; }
    const chips = (v.chips || []).map(x => `<span class="chip">${glyph(x.glyph)}${esc(x.text)}</span>`).join('');
    c.innerHTML = `<b>${esc(v.title || '')}</b><span>${esc(v.sub || '')}</span>${chips}`;
  },
  async status() {
    try {
      const s = await Api.get('/api/status');
      $('#status').innerHTML = `<span class="hint">R1</span>${s.notifs ? `<span class="bell">${glyph('bell')}<em>${s.notifs}</em></span>` : ''}`
        + `${STATUS.wifi(s.wifiLevel, s.wifiMax, s.wifi && s.wifiConnected)}${STATUS.battery(s.battery || 0, s.charging)}<span class="time">${Clock.text()}</span>`;
    } catch (_) {}
  },
  quickOpen() { return QuickPanel.open && PAGE === 'top'; },
  openQuick() {
    const host = $('#quick');
    QuickPanel.show(host, Native, () => App.changed());
  },
  closeQuick(quiet) { if (QuickPanel.open) QuickPanel.hide(quiet); },
  banner(n) {
    const b = $('#banner');
    b.innerHTML = `<img src="/img/notif?key=${enc(n.key)}" onerror="this.onerror=null;this.src='/img/app?pkg=${enc(n.pkg)}'"><div><em>${esc(n.app)}</em><b>${esc(n.title)}</b><span>${esc(n.text)}</span></div>`;
    b.classList.add('on');
    b.onclick = () => { Native.openNotification(n.key); b.classList.remove('on'); };
    Sound.play('notify');
    clearTimeout(this.bt);
    this.bt = setTimeout(() => b.classList.remove('on'), 5200);
  },
};

window.addEventListener('DOMContentLoaded', () => App.boot());
