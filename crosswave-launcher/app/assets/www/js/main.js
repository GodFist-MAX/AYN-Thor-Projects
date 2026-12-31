'use strict';
/* Boot sequence, key routing, status bar and background polling. */

const Stage = {
  scale: 1,
  /* The stage clips with overflow:hidden, which still lets focus and scrollIntoView shift it. */
  pin() {
    const st = $('#stage');
    st.addEventListener('scroll', () => { if (st.scrollLeft || st.scrollTop) st.scrollTo(0, 0); });
    addEventListener('scroll', () => { if (scrollX || scrollY) scrollTo(0, 0); });
  },
  fit() {
    const s = Math.min(innerWidth / 1920, innerHeight / 1080);
    this.scale = s;
    $('#stage').style.transform = `translate(${(innerWidth - 1920 * s) / 2}px,${(innerHeight - 1080 * s) / 2}px) scale(${s})`;
  },
};

function batterySvg(level, charging) {
  if (Theme.flat) return flatBattery(level, charging);
  const w = Math.round(38 * clamp(level, 0, 100) / 100);
  const low = level <= 15 && !charging;
  return `<svg viewBox="0 0 64 64"><rect x="4" y="19" width="51" height="27" rx="6" fill="none" stroke="#fff" stroke-width="4"/>` +
    `<rect x="57" y="27" width="5" height="11" rx="2" fill="#fff"/><rect x="10" y="25" width="${w}" height="15" rx="2" fill="${low ? '#ff5a5a' : '#fff'}"/>` +
    (charging ? '<path d="M34 9 20 35h11l-4 20 17-28H33z" fill="#ffd34d" stroke="#000" stroke-opacity=".6" stroke-width="2"/>' : '') + '</svg>';
}

function wifiSvg(on, level, max) {
  if (Theme.flat) return flatWifi(on, level, max);
  const n = on ? Math.max(1, Math.round(3 * (level + 1) / Math.max(1, max + 1))) : 0;
  const a = i => (!on ? 0.5 : i <= n ? 1 : 0.28);
  return `<svg viewBox="0 0 64 64" fill="none" stroke="#fff" stroke-width="6" stroke-linecap="round">` +
    `<path d="M8 25a34 34 0 0 1 48 0" opacity="${a(3)}"/><path d="M17 35a21 21 0 0 1 30 0" opacity="${a(2)}"/>` +
    `<path d="M26 45a8.5 8.5 0 0 1 12 0" opacity="${a(1)}"/><circle cx="32" cy="53" r="3" fill="#fff" stroke="none" opacity="${a(0)}"/>` +
    (on ? '' : '<path d="M12 12 52 56" stroke="#ff6b6b"/>') + '</svg>';
}

const Status = {
  h24: false,
  showDate: true,
  init() {
    this.np = $('#st-np');
    this.npText = $('#np-mini');
    this.friends = $('#st-friends');
    this.notifs = $('#st-notif');
    this.wifi = $('#st-wifi');
    this.bat = $('#st-bat');
    this.clock = $('#clock');
    this.draw();
    this.tick();
  },
  /* The symbols, again when Theme.setFlat changed them. */
  draw() {
    $('.sti', this.np).innerHTML = miniGlyph('music');
    $('.sti', this.friends).innerHTML = miniGlyph('friends');
    $('.sti', this.notifs).innerHTML = miniGlyph('bell');
    if (this.last) this.update(this.last);
  },
  /* Redraws the clock and sleeps until the next minute starts. */
  tick() {
    clearTimeout(this.tt);
    const d = new Date();
    setText(this.clock, (this.showDate ? Fmt.date(d) + '  ' : '') + Fmt.clock(d, this.h24));
    this.tt = setTimeout(() => this.tick(), 60500 - d.getSeconds() * 1000 - d.getMilliseconds());
  },
  update(s) {
    this.last = s;
    const bat = `<span class="sti">${batterySvg(s.battery, s.charging)}</span><span class="n">${s.battery}%</span>`;
    if (bat !== this.batHtml) this.bat.innerHTML = this.batHtml = bat;
    const wifi = `<span class="sti">${wifiSvg(s.wifi, s.wifiLevel || 0, s.wifiMax || 4)}</span>`;
    if (wifi !== this.wifiHtml) this.wifi.innerHTML = this.wifiHtml = wifi;
    this.wifi.classList.toggle('dim', !s.online);
    this.setCount(this.friends, s.friends);
    this.setCount(this.notifs, s.notifs);
    if (s.np) Media.setNp(s.np);
  },
  setCount(e, n) {
    e.classList.toggle('hide', !n);
    setText($('.n', e), String(n || ''));
  },
  setNp(text, src) {
    this.np.classList.toggle('hide', !text || !(src && src.playing));
    setText(this.npText, text);
  },
};

function applySettings(s) {
  if (Theme.setFlat(s.topLayout === 'digivice' && s.digiviceSkin !== 'sleuth')) {
    Status.draw();
    MusicOv.draw();
    if (QuickPanel.open) QuickPanel.render();
  }
  Theme.apply(Model.H && Model.H.theme, s);
  if (Perf.set(s.perfPreset)) startPolling();
  Sound.on = s.sounds !== false;
  Sound.setVol(Number(s.soundVol) || 0.6);
  Bg.configure(s);
  if (typeof Pioneer !== 'undefined') Pioneer.apply(s);
  Status.h24 = !!s.clock24;
  Status.showDate = s.showDate !== false;
  Status.tick();
  $('#avatar').textContent = ((s.userName || '').trim().charAt(0) || 'P').toUpperCase();
  if (typeof Digivice !== 'undefined') Digivice.apply(s);
  if (XMB.cats.length) XMB.focusChanged(true);
}

async function pollStatus() {
  if (CB.paused) return;
  try {
    Status.update(await Api.get('/api/status'));
  } catch (e) { /* server restarting */ }
}

let pollTimer = 0;
function startPolling() {
  clearInterval(pollTimer);
  if (CB.ready) pollTimer = setInterval(pollStatus, Perf.battery ? 15000 : 5000);
}

let socialKey = '';
async function loadSocial(force) {
  if (CB.paused && !force) return;
  try {
    const S = await Api.get('/api/social' + (force ? '?refresh=1' : ''));
    const key = JSON.stringify(S);
    if (key === socialKey) return;
    socialKey = key;
    Model.social = S;
    if (Model.digiviceOn()) XMB.replaceCategory(videoTvCat());
    else {
      XMB.replaceCategory(friendsCat());
      XMB.replaceCategory(tvCat());
    }
    Companion.sync();
  } catch (e) { /* offline */ }
}

/* The quick menu, opened at the quick settings: on the bottom screen with two screens (the controller still drives it
   from up here), on the top screen with one. */
const Quick = {
  bottom: false,
  isOpen() { return this.bottom || QuickPanel.open; },
  dual() { return !!(Model.H && (Model.H.device || {}).dualScreen && (Model.H.perms || {}).bottomScreen !== false); },
  open() {
    if (this.isOpen()) return this.close(true);
    Overlay.closeAll();
    if (this.dual() && Native.bottomEvent(JSON.stringify({ type: 'quick', open: true })) !== false) {
      this.bottom = true;
      Sound.play('open');
      return;
    }
    QuickPanel.show($('#quick'), Native, 'settings', () => { Overlay.syncWidgets(); Companion.sync(); });
    Overlay.syncWidgets();
  },
  close(sound) {
    if (this.bottom) {
      this.bottom = false;
      Native.bottomEvent(JSON.stringify({ type: 'quick', open: false }));
      if (sound) Sound.play('back');
    }
    if (QuickPanel.open) QuickPanel.hide(!sound);
  },
  key(k) {
    if (this.bottom) {
      if (k === 'home') return this.close(true), true;
      this.bottom = Native.bottomEvent(JSON.stringify({ type: 'key', k })) !== false;
      return true;
    }
    if (QuickPanel.open) return QuickPanel.key(k), true;
    return false;
  },
};

const CB = window.CB = {
  ready: false,
  paused: false,
  settingsKey: '',

  key(k, rep) {
    if (!this.ready) return;
    Bg.poke();
    if (Quick.key(k)) return;
    if (k === 'select' && !Overlay.top()) return this.quickMenu();
    const ov = Overlay.top();
    if (ov) return ov.key(k, rep);
    if (typeof Digivice !== 'undefined' && Digivice.key(k)) return;
    XMB.key(k, rep);
  },

  quickMenu() { Quick.open(); },

  /* A switch in the quick menu needs the top screen: settings it changed, the screens, or a place to go. */
  fromQuick(c) {
    switch (c.cmd) {
      case 'opened': Quick.bottom = true; break;
      case 'closed': Quick.bottom = false; break;
      case 'settingsChanged': this.reload(true); break;
      case 'screens':
        Model.H.perms.bottomScreen = !!c.on;
        Native.setBottomScreen(!!c.on);
        Quick.bottom = false;
        XMB.refresh();
        Panels.toast(c.on ? 'Two screens: Crosswave is on the bottom screen too' : 'One screen: quick settings, notifications and banners show up here', 'nds');
        break;
      case 'goto': Quick.close(); XMB.goto(c.cat); break;
      case 'music': Media.control(c.what); break;
      default:
    }
  },

  /* A new notification (n), or the list changed (null): banners up here with one screen, and fresh counts. */
  onNotif(n) {
    if (!this.ready) return;
    if (QuickPanel.open) QuickPanel.refresh(true);
    if (n && !Quick.dual() && Model.settings().banners !== false && !this.paused) {
      Panels.toast(`${n.app}: ${n.title || n.text || 'New notification'}`, 'bell');
    }
    clearTimeout(this.notifT);
    this.notifT = setTimeout(() => { pollStatus(); loadSocial(true); }, 600);
  },

  onResume() {
    this.paused = false;
    Bg.resume();
    if (typeof Pioneer !== 'undefined') Pioneer.resume();
    Status.tick();
    $('#stage').classList.remove('launching');
    if (!this.ready) return;
    Companion.launched(null);
    pollStatus();
    this.reloading = this.reload(true);
  },

  onPause() {
    this.paused = true;
    Bg.pause();
    if (typeof Pioneer !== 'undefined') Pioneer.pause();
    VideoOv.pause();
  },

  async pioneerImported(name) {
    Panels.toast('Imported ' + name, 'display');
    // Coming back from the file picker loads the menu again, with the settings from before the import.
    await this.reloading;
    saveSetting('pioneerAnim', name);
  },

  onHome() {
    if (!this.ready) return;
    Quick.close();
    XMB.home();
  },

  fromBottom(c) {
    if (!this.ready || !c) return;
    Bg.poke();
    if (c.t === 'quick') return this.fromQuick(c);
    Companion.command(c);
  },

  async reload(quiet) {
    try {
      const H = await Api.get('/api/home');
      Model.setHome(H);
      Model.cache = {};
      const sk = JSON.stringify(H.settings);
      if (sk !== this.settingsKey) {
        this.settingsKey = sk;
        applySettings(H.settings);
      }
      XMB.setCategories(Model.categories());
      return H;
    } catch (e) {
      if (!quiet) Panels.error('Crosswave could not reload: ' + e.message);
    }
  },

  toast(msg, g) { Panels.toast(msg, g); },
};

/* Keyboard controls for testing in a desktop browser; on the Thor the native layer sends keys. */
function initKeyboard() {
  if (ON_DEVICE) return;
  const map = {
    ArrowUp: 'up', ArrowDown: 'down', ArrowLeft: 'left', ArrowRight: 'right', Enter: 'ok', ' ': 'ok',
    Escape: 'back', Backspace: 'back', y: 'options', t: 'options', x: 'x', q: 'l1', e: 'r1', '1': 'l2', '3': 'r2',
    m: 'start', Tab: 'select',
  };
  addEventListener('keydown', ev => {
    const typing = ev.target && ev.target.tagName === 'INPUT';
    if (typing && ev.key !== 'Escape') return;
    const k = map[ev.key];
    if (!k) return;
    ev.preventDefault();
    CB.key(k, ev.repeat);
  });
}

/* Google TV titles are looked up in the background on first sight, so refresh until they arrive. */
function awaitMovieTitles(H, tries) {
  if (tries > 0 && H && (H.googleTv || []).some(m => !m.title))
    setTimeout(async () => awaitMovieTitles(await CB.reload(true), tries - 1), 10000);
}

async function boot() {
  Stage.fit();
  Stage.pin();
  addEventListener('resize', () => Stage.fit());
  Sound.init();
  Bg.init();
  Panels.init();
  Media.init();
  XMB.init();
  Digivice.init();
  Status.init();
  initKeyboard();
  const t0 = Date.now();
  Sound.play('boot');
  try { WALLS = await Api.get('wallpapers/index.json'); } catch (e) { WALLS = {}; }
  let H = null;
  for (let i = 0; i < 30 && !H; i++) {
    try { H = await Api.get('/api/home'); } catch (e) { await sleep(400); }
  }
  if (!H) {
    $('#boot .bs').textContent = 'COULD NOT START - PRESS A TO RETRY';
    CB.ready = true;
    CB.key = k => { if (k === 'ok') location.reload(); };
    return;
  }
  Model.setHome(H);
  CB.settingsKey = JSON.stringify(H.settings);
  applySettings(H.settings);
  XMB.setCategories(Model.categories());
  CB.ready = true;
  Companion.init();
  Companion.sync(true);
  pollStatus();
  startPolling();
  loadSocial(true);
  setTimeout(() => loadSocial(false), 6000);
  awaitMovieTitles(H, 4);
  setInterval(() => loadSocial(false), 60000);
  setTimeout(async () => {
    const logo = $('#boot');
    logo.classList.add('out');
    // The widgets lie over the page, so they wait until the logo has faded.
    await Promise.allSettled(logo.getAnimations().map(a => a.finished));
    Native.logoGone();
  }, Math.max(0, 2400 - (Date.now() - t0)));
}

boot();
