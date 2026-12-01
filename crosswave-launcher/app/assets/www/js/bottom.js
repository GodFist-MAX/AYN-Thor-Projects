'use strict';
/* The bottom screen: the top screen's selection as Cocoon's Crosswave hero (theme art, the app's icon or the
   game's art), the status pill and the quick panel. Touch here works like the controller up there: swipe to
   move the selection, tap the card or A to open it, Y for its options. */

const Bottom = {
  vm: null, front: 0, settings: {}, top: true, awayPkg: '', awaySince: 0,

  async init() {
    Sound.init();
    await this.theme();
    try { this.settings = await Api.get('/api/settings'); } catch (_) {}
    Clock.h24 = !!this.settings.clock24;
    Sound.on = this.settings.sounds !== false;
    Sound.userVol = this.settings.soundVol || 1;
    const s = NativeB.state();
    if (s) { try { this.update(JSON.parse(s)); } catch (_) {} }
    else NativeB.toTop(JSON.stringify({ cmd: 'need' }));
    this.setTopVisible(NativeB.topVisible() !== false, NativeB.lastOpened());
    this.status();
    setInterval(() => this.status(), 5000);
    setInterval(() => this.awayTick(), 1000);
    this.bind();
  },

  async theme() {
    try {
      const t = await Api.get('/api/theme');
      Theme.apply(t);
      Theme.wall($('#bg'), t.wall.external || t.wall.main, t.wall.external ? t.wall.externalType : t.wall.mainType);
    } catch (_) {}
  },

  /* A message from the top screen that isn't a selection. */
  async event(e) {
    if (!e) return;
    switch (e.type) {
      case 'theme':
        if (e.stamp !== Theme.stamp) await this.theme();
        try { this.settings = await Api.get('/api/settings'); } catch (_) {}
        Clock.h24 = !!this.settings.clock24;
        Sound.on = this.settings.sounds !== false;
        this.status();
        if (this.vm) this.render(this.vm, true);
        break;
      case 'quick':
        if (e.open) this.openQuick(); else QuickPanel.hide(true);
        break;
      case 'key':
        if (QuickPanel.open) QuickPanel.key(e.k);
        else NativeB.toTop(JSON.stringify({ cmd: 'quickClosed' }));
        break;
      default:
    }
  },

  update(vm) {
    if (!vm) return;
    if (vm.type && vm.type !== 'vm') { this.event(vm); return; }
    if (vm.theme && vm.theme !== Theme.stamp) this.theme().then(() => this.render(vm, true));
    else this.render(vm);
  },

  /* What the hero and center show; only the card's text changes when it's the same (a menu's highlighted line). */
  sig(v) { return v ? [v.kind, v.id, v.title, v.hero, v.heroOrb, v.icon, v.logo, v.boxart, v.desc].join('|') : ''; },
  render(v, force) {
    const prev = this.vm;
    this.vm = v;
    const same = !force && prev && this.sig(prev) === this.sig(v);
    $('#card b').textContent = v.title || '';
    $('#card span').textContent = v.menu ? (v.menuItem || v.sub || '') : (v.sub || '');
    $('#card').classList.toggle('hide', v.kind === 'none' || !v.title);
    $('.ab.main .lbl').textContent = v.openLabel || 'Open';
    $('#actions').classList.toggle('hide', v.kind === 'none' || v.kind === 'menu');
    $('#chips').innerHTML = (v.chips || []).map(c => `<span class="chip">${glyph(c.glyph)}${esc(c.text)}</span>`).join('');
    if (same && !v.feed && !v.notifs) return;
    this.hero(v);
    this.center(v);
    this.extras(v);
  },

  /* Two hero layers crossfade, so quick moves don't flash black. */
  hero(v) {
    const layers = [$('#heroA'), $('#heroB')];
    const next = layers[this.front ^ 1], cur = layers[this.front];
    let html = '';
    const t = Theme.t || { wall: {} };
    if (v.kind === 'game' && v.hero) html = `<img src="${esc(v.hero)}">`;
    else if (v.kind === 'theme' && v.hero) html = `<img class="soft" src="${esc(v.hero)}">`;
    else if (v.hero) html = `<img src="${esc(v.hero)}">`;
    else if (v.heroOrb) {
      // Crosswave's heroes are the top wallpaper with the folder's orb in the middle; drawn here for the rest.
      const w = t.wall.main;
      html = (w ? (t.wall.mainType === 'video' ? `<video src="${esc(w)}" muted autoplay loop playsinline></video>` : `<img src="${esc(w)}">`) : '')
        + `<img class="orb" src="${esc(v.heroOrb)}">`;
    }
    const key = html;
    if (cur.dataset.key === key) return;
    next.innerHTML = html;
    next.dataset.key = key;
    next.classList.add('on');
    cur.classList.remove('on');
    this.front ^= 1;
    $('#shade').classList.toggle('on', v.kind === 'game' && !!v.hero);
  },

  center(v) {
    const c = $('#center');
    if (v.kind === 'app') c.innerHTML = `<img class="${v.orb ? 'orb' : 'app'}" src="${esc(v.icon)}">`;
    else if (v.kind === 'game') c.innerHTML = v.logo ? `<img class="logo" src="${esc(v.logo)}">` : v.boxart ? `<img class="box" src="${esc(v.boxart)}">` : v.icon ? `<img class="${v.orb ? 'orb' : 'app'}" src="${esc(v.icon)}">` : '';
    else if (v.kind === 'stats') c.innerHTML = `<img class="${v.orb ? 'orb' : 'app'}" src="${esc(v.icon)}">`;
    else if (v.kind === 'theme' && v.hero) c.innerHTML = `<img class="preview" src="${esc(v.hero)}">`;
    else c.innerHTML = '';
  },

  async extras(v) {
    const f = $('#feed');
    f.innerHTML = '';
    f.classList.remove('top');
    $$('.stats, .desc', $('#stage')).forEach(e => e.remove());
    if (v.kind === 'stats') {
      const s = el('div', 'stats', (v.stats || []).map(([k, val]) => `<div class="stat"><em>${esc(k)}</em><b>${esc(val)}</b></div>`).join(''));
      $('#stage').insertBefore(s, $('#card'));
    }
    if (v.desc) $('#stage').insertBefore(el('div', 'desc', esc(v.desc)), $('#card'));
    if (!v.feed && !(v.notifs && v.pkg)) return;
    let d;
    try { d = await Api.get('/api/notifs'); } catch (_) { return; }
    if (this.vm !== v) return;
    let list = v.feed ? (d.feed || []) : (d.list || []).filter(n => n.pkg === v.pkg);
    list = list.slice(0, 2);
    if (!list.length) return;
    f.innerHTML = list.map(n => `<div class="fi${n.active === false ? ' old' : ''}" data-key="${esc(n.key)}"><img src="/img/app?pkg=${enc(n.pkg)}"><div><em><span>${esc(n.app)}</span><span>${esc(Fmt.ago(n.time))}</span></em><b>${esc(n.title)}</b><span>${esc(n.text)}</span></div></div>`).join('');
  },

  async status() {
    try {
      const s = await Api.get('/api/status');
      $('#pill').innerHTML = `<span class="hint">R1</span>${s.notifs ? `<span class="bell">${glyph('bell')}<em>${s.notifs}</em></span>` : ''}`
        + `${STATUS.wifi(s.wifiLevel, s.wifiMax, s.wifi && s.wifiConnected)}${STATUS.battery(s.battery || 0, s.charging)}<span class="time">${Clock.text()}</span>`;
    } catch (_) {}
  },

  openQuick() {
    if (QuickPanel.open) return;
    document.documentElement.classList.add('quick');
    QuickPanel.show($('#quick'), NativeB, () => {
      document.documentElement.classList.remove('quick');
      NativeB.toTop(JSON.stringify({ cmd: 'quickClosed' }));
    });
  },

  /* The top screen is covered by a game or app (or back): show what's running and a way home. */
  setTopVisible(on, pkg) {
    this.top = on;
    const a = $('#away');
    document.documentElement.classList.toggle('away', !on);
    if (on) { a.classList.remove('on'); return; }
    if (QuickPanel.open) QuickPanel.hide(true);
    if (pkg !== this.awayPkg || !this.awaySince) this.awaySince = Date.now();
    this.awayPkg = pkg || '';
    a.innerHTML = (pkg ? `<img src="/img/app?pkg=${enc(pkg)}">` : '') + `<div class="np">Now Playing</div><b class="nm"></b><div class="t"></div>`
      + `<div class="btns"><span class="btn main" data-a="home">Return to Crosswave</span><span class="btn" data-a="quick">Quick Menu</span></div>`;
    a.classList.add('on');
    Api.get('/api/home').then(d => {
      const app = (d.apps || []).find(x => x.pkg === pkg);
      const nm = $('.nm', a);
      if (nm) nm.textContent = app ? ((d.settings.labels || {})[pkg] || app.label) : '';
    }).catch(() => {});
    this.awayTick();
  },
  awayTick() {
    if (this.top) return;
    const t = $('#away .t');
    if (!t) return;
    const s = Math.floor((Date.now() - this.awaySince) / 1000);
    t.textContent = s < 60 ? 'Just started' : `${Math.floor(s / 3600) ? Math.floor(s / 3600) + ' hr ' : ''}${Math.floor(s % 3600 / 60)} min`;
  },

  onHome() {
    if (QuickPanel.open) QuickPanel.hide(true);
  },

  onNotif(n) {
    this.status();
    if (this.vm && (this.vm.feed || this.vm.notifs)) this.extras(this.vm);
    if (QuickPanel.open) QuickPanel.refresh(true);
    if (!n || !n.fresh || this.settings.banners === false) return;
    const b = $('#banner');
    b.innerHTML = `<img src="/img/notif?key=${enc(n.key)}" onerror="this.onerror=null;this.src='/img/app?pkg=${enc(n.pkg)}'"><div><em>${esc(n.app)}</em><b>${esc(n.title)}</b><span>${esc(n.text)}</span></div>`;
    b.dataset.key = n.key;
    b.classList.add('on');
    Sound.play('notify');
    clearTimeout(this.bannerTimer);
    this.bannerTimer = setTimeout(() => b.classList.remove('on'), 5200);
  },

  bind() {
    const stage = $('#stage');
    gesture(stage, {
      tap: e => {
        const t = e.target;
        if (QuickPanel.open && t.closest('#quick')) return;
        if (QuickPanel.open) { QuickPanel.hide(); return; }
        if (t.closest('#pill')) { Sound.play('pop'); this.openQuick(); return; }
        const ban = t.closest('#banner');
        if (ban) { ban.classList.remove('on'); NativeB.openNotification(ban.dataset.key || ''); return; }
        const aw = t.closest('#away .btn');
        if (aw) {
          Sound.play('ok');
          if (aw.dataset.a === 'home') NativeB.showTop(); else this.openQuick();
          return;
        }
        if (!this.top) return;
        const ab = t.closest('.ab');
        if (ab) { Sound.play(ab.dataset.a === 'ok' ? 'launch' : 'pop'); NativeB.haptic(12); NativeB.toTop(JSON.stringify({ cmd: ab.dataset.a })); return; }
        const fi = t.closest('.fi');
        if (fi) { Sound.play('launch'); NativeB.openNotification(fi.dataset.key); return; }
        if (t.closest('#card') || t.closest('#center') || t.closest('.hero')) {
          if (this.vm && this.vm.kind !== 'none' && this.vm.kind !== 'menu') { Sound.play('launch'); NativeB.toTop(JSON.stringify({ cmd: 'ok' })); }
        }
      },
      long: e => {
        if (!this.top || QuickPanel.open) return;
        Sound.play('pop');
        NativeB.toTop(JSON.stringify({ cmd: 'options' }));
      },
      /* A swipe across the bottom screen steps the selection, one icon per 140 px. */
      start: (e, s) => { s.stepped = 0; s.inQuick = QuickPanel.open; s.edge = s.x > 1140; },
      drag: (e, s) => {
        if (s.inQuick || s.edge || !this.top || s.axis !== 'x') return;
        const steps = Math.trunc(-s.dx / 140);
        while (s.stepped !== steps) {
          const d = steps > s.stepped ? 1 : -1;
          s.stepped += d;
          NativeB.toTop(JSON.stringify({ cmd: 'move', dir: d > 0 ? 'right' : 'left' }));
        }
      },
      end: (e, s) => {
        if (s.inQuick) return;
        if (s.edge && s.axis === 'x' && s.dx < -100) this.openQuick();
        else if (this.top && s.axis === 'y' && Math.abs(s.dy) > 90) NativeB.toTop(JSON.stringify({ cmd: 'move', dir: s.dy < 0 ? 'down' : 'up' }));
      },
    });
  },
};

window.Bottom = Bottom;
window.addEventListener('DOMContentLoaded', () => Bottom.init());
