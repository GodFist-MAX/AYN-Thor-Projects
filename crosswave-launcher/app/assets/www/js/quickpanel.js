'use strict';
/* The quick panel (R1, or a tap on the status pill): switches, brightness and volume, what's playing and
   notifications, in the theme's glass. The bottom screen shows it in dual-screen mode, the top screen in
   single-screen mode; the controller drives it either way. */

const QuickPanel = {
  el: null, nat: null, open: false, state: {}, notifs: [], np: null, fr: 0, fc: 0, grid: [], onClose: null, poll: 0,
  TOGGLES: [
    { id: 'wifi', glyph: 'wifi', label: 'Wi-Fi' },
    { id: 'bt', glyph: 'bluetooth', label: 'Bluetooth' },
    { id: 'dnd', glyph: 'moon', label: 'Quiet' },
    { id: 'lights', glyph: 'stick', label: 'Lights' },
    { id: 'music', glyph: 'music', label: 'Music' },
    { id: 'screens', glyph: 'thor', label: 'Screens' },
    { id: 'settings', glyph: 'settings', label: 'Settings' },
  ],

  /* host: the element to fill; nat: Native or NativeB; onClose: called after it closes. */
  async show(host, nat, onClose) {
    this.el = host;
    this.nat = nat;
    this.onClose = onClose;
    this.open = true;
    this.fr = 0;
    this.fc = 0;
    host.classList.add('on');
    Sound.play('pop');
    await this.refresh();
    clearInterval(this.poll);
    this.poll = setInterval(() => this.refresh(true), 4000);
  },
  hide(quiet) {
    if (!this.open) return;
    this.open = false;
    clearInterval(this.poll);
    if (this.el) this.el.classList.remove('on');
    if (!quiet) Sound.play('back');
    if (this.onClose) this.onClose();
  },
  async refresh(soft) {
    try {
      const [st, n] = await Promise.all([Api.get('/api/status'), Api.get('/api/notifs')]);
      this.state = st;
      this.notifs = n.list || [];
      this.granted = n.granted;
      this.np = st.np && st.np.active ? st.np : null;
    } catch (_) {}
    if (soft && this.dragging) return;
    this.render();
  },
  render() {
    if (!this.el) return;
    const s = this.state;
    const tog = t => {
      let on = false, sub = '';
      switch (t.id) {
        case 'wifi': on = s.wifi; sub = s.wifi ? (s.wifiConnected ? 'Connected' : 'On') : 'Off'; break;
        case 'bt': on = s.bt; sub = s.bt ? 'On' : 'Off'; break;
        case 'dnd': on = s.dnd; sub = s.dnd ? 'On' : 'Off'; break;
        case 'lights': on = s.lights !== 'off'; sub = { theme: 'Theme', media: 'Media', off: 'Mine' }[s.lights] || 'Theme'; break;
        case 'music': on = s.music; sub = s.music ? 'On' : 'Off'; break;
        case 'screens': on = s.screenMode === 'dual'; sub = s.screenMode === 'dual' ? 'Dual' : 'Single'; break;
        default: sub = '';
      }
      return `<div class="qt${on ? ' on' : ''}" data-act="${t.id}">${glyph(t.glyph)}<span>${esc(t.label)}</span><em>${esc(sub)}</em></div>`;
    };
    const bri = typeof s.brightness === 'number' ? s.brightness : 0.5, vol = typeof s.volume === 'number' ? s.volume : 0.5;
    const slider = (id, v, gl, label) => `<div class="qs" data-act="${id}">${glyph(gl)}<div class="track"><div class="fill" style="width:${Math.round(v * 100)}%"></div><div class="knob" style="left:${Math.round(v * 100)}%"></div></div><span class="qv">${Math.round(v * 100)}%</span><span class="ql">${label}</span></div>`;
    const np = this.np;
    const nps = np ? `<div class="qnp"><img class="art" src="/img/np?t=${Date.now() >> 12}" onerror="this.style.visibility='hidden'"><div class="nt"><b>${esc(np.title)}</b><span>${esc(np.artist || np.app)}</span></div>`
      + `<div class="qb" data-act="np-prev">⏮</div><div class="qb" data-act="np-toggle">${np.playing ? '⏸' : '▶'}</div><div class="qb" data-act="np-next">⏭</div></div>` : '';
    const list = this.notifs.map((n, i) => {
      const acts = (n.actions || []).map(a => `<span class="na" data-act="na" data-i="${i}" data-a="${a.i}">${esc(a.title)}</span>`).join('');
      return `<div class="qn" data-i="${i}"><img class="ni" src="/img/notif?key=${enc(n.key)}" onerror="this.onerror=null;this.src='/img/app?pkg=${enc(n.pkg)}'">`
        + `<div class="nb"><div class="nh"><span>${esc(n.app)}</span><em>${esc(Fmt.ago(n.time))}</em></div><b>${esc(n.title)}</b><p>${esc(n.text)}</p>${acts ? `<div class="nacts">${acts}</div>` : ''}</div>`
        + `${n.clearable ? `<span class="nx" data-act="nx" data-i="${i}">✕</span>` : ''}</div>`;
    }).join('');
    const empty = !this.granted ? `<div class="qempty" data-act="grant">Turn on notification access to see notifications here</div>`
      : this.notifs.length ? '' : `<div class="qempty">No notifications</div>`;
    this.el.innerHTML = `<div class="qhead"><span class="hint">R1</span>${STATUS.wifi(s.wifiLevel, s.wifiMax, s.wifi && s.wifiConnected)}`
      + `${STATUS.battery(s.battery || 0, s.charging)}<span class="pct">${s.battery != null ? s.battery + '%' : ''}</span><span class="time">${Clock.text()}</span></div>`
      + `<div class="qtoggles">${this.TOGGLES.map(tog).join('')}</div>`
      + slider('brightness', bri, 'sun', s.autoBrightness ? 'Brightness · Auto' : 'Brightness') + slider('volume', vol, 'volume', 'Volume')
      + nps + `<div class="qlist">${list}${empty}</div>`
      + `<div class="qfoot"><span class="qf" data-act="clear">Clear All Notifications</span><span class="qf" data-act="android">Android Settings</span></div>`;
    this.buildGrid();
    this.paint();
    if (!this.bound) this.bind();
  },
  /* Focus rows in screen order: [cells], so the d-pad moves like the eye does. */
  buildGrid() {
    const g = [];
    g.push($$('.qt', this.el));
    g.push([$('.qs[data-act=brightness]', this.el)]);
    g.push([$('.qs[data-act=volume]', this.el)]);
    const npb = $$('.qnp .qb', this.el);
    if (npb.length) g.push(npb);
    $$('.qn', this.el).forEach(n => g.push([n, ...$$('.na', n), ...$$('.nx', n)]));
    const grant = $('.qempty[data-act=grant]', this.el);
    if (grant) g.push([grant]);
    g.push($$('.qf', this.el));
    this.grid = g.filter(r => r.length && r[0]);
    this.fr = clamp(this.fr, 0, this.grid.length - 1);
    this.fc = clamp(this.fc, 0, this.grid[this.fr].length - 1);
  },
  paint() {
    $$('.qfocus', this.el).forEach(e => e.classList.remove('qfocus'));
    const e = this.grid[this.fr] && this.grid[this.fr][this.fc];
    if (!e) return;
    e.classList.add('qfocus');
    const list = $('.qlist', this.el);
    if (list && list.contains(e)) {
      const t = e.closest('.qn') || e;
      const top = t.offsetTop - list.offsetTop, bottom = top + t.offsetHeight;
      if (top < list.scrollTop) list.scrollTop = top - 8;
      else if (bottom > list.scrollTop + list.clientHeight) list.scrollTop = bottom - list.clientHeight + 8;
    }
  },
  key(k) {
    if (!this.open) return false;
    const row = this.grid[this.fr] || [];
    const cell = row[this.fc];
    switch (k) {
      case 'up': if (this.fr > 0) { this.fr--; this.fc = clamp(this.fc, 0, this.grid[this.fr].length - 1); Sound.play('move'); this.paint(); } return true;
      case 'down': if (this.fr < this.grid.length - 1) { this.fr++; this.fc = clamp(this.fc, 0, this.grid[this.fr].length - 1); Sound.play('move'); this.paint(); } return true;
      case 'left':
      case 'right': {
        const d = k === 'left' ? -1 : 1;
        if (cell && cell.classList.contains('qs')) { this.slide(cell.dataset.act, d * 0.05); return true; }
        const c = clamp(this.fc + d, 0, row.length - 1);
        if (c !== this.fc) { this.fc = c; Sound.play('move'); this.paint(); }
        return true;
      }
      case 'ok': if (cell) this.act(cell); return true;
      case 'options': {
        const n = cell && cell.closest('.qn');
        if (n) this.dismiss(+n.dataset.i);
        return true;
      }
      case 'back': case 'r1': this.hide(); return true;
      default: return true;
    }
  },
  value(id) { return typeof this.state[id] === 'number' ? this.state[id] : 0.5; },
  slide(id, d) {
    const v = clamp(this.value(id) + d, 0, 1);
    this.setSlider(id, v);
    Sound.play(d > 0 ? 'up' : 'down');
  },
  setSlider(id, v) {
    this.state[id] = v;
    const s = $(`.qs[data-act=${id}]`, this.el);
    if (s) {
      $('.fill', s).style.width = Math.round(v * 100) + '%';
      $('.knob', s).style.left = Math.round(v * 100) + '%';
      $('.qv', s).textContent = Math.round(v * 100) + '%';
    }
    clearTimeout(this.slideTimer);
    this.slideTimer = setTimeout(() => this.apply(this.nat.quick(id, String(v))), 60);
  },
  apply(json) {
    try {
      const st = JSON.parse(json || '{}');
      if (st.opened === 'asked') {
        Object.assign(this.state, st);
        this.render();
        this.say('Allow Crosswave in Shizuku, then press it again');
        return;
      }
      if (st.opened) { this.hide(true); return; }
      Object.assign(this.state, st);
    } catch (_) {}
    this.render();
  },
  /* A short line at the top of the panel. */
  say(msg) {
    let n = $('.qsay', this.el);
    if (!n) { n = el('div', 'qsay'); this.el.insertBefore(n, this.el.children[1] || null); }
    n.textContent = msg;
    clearTimeout(this.sayTimer);
    this.sayTimer = setTimeout(() => n.remove(), 4000);
  },
  act(cell) {
    const a = cell.dataset.act || (cell.classList.contains('qn') ? 'open' : '');
    switch (a) {
      case 'wifi': case 'bt': case 'dnd': case 'lights': case 'music':
        Sound.play('ok');
        this.apply(this.nat.quick(a, ''));
        if (a === 'lights' || a === 'music') this.notifyTop();
        return;
      case 'screens': {
        Sound.play('swap');
        const next = this.state.screenMode === 'dual' ? 'single' : 'dual';
        this.hide(true);
        if (PAGE === 'top') App.setMode(next);
        else NativeB.toTop(JSON.stringify({ cmd: 'mode', mode: next }));
        return;
      }
      case 'settings':
        Sound.play('ok');
        this.hide(true);
        if (PAGE === 'top') SettingsView.open();
        else NativeB.toTop(JSON.stringify({ cmd: 'settings' }));
        return;
      case 'android': this.hide(true); this.apply(this.nat.quick('android', '')); return;
      case 'grant': this.hide(true); this.apply(this.nat.quick('listener', '')); return;
      case 'np-prev': this.nat.mediaControl('prev'); Sound.play('ok'); setTimeout(() => this.refresh(), 500); return;
      case 'np-next': this.nat.mediaControl('next'); Sound.play('ok'); setTimeout(() => this.refresh(), 500); return;
      case 'np-toggle': this.nat.mediaControl('toggle'); Sound.play('ok'); setTimeout(() => this.refresh(), 400); return;
      case 'clear':
        Sound.play('ok');
        this.nat.clearNotifications();
        setTimeout(() => this.refresh(), 450);
        return;
      case 'nx': this.dismiss(+cell.dataset.i); return;
      case 'na': {
        const n = this.notifs[+cell.dataset.i];
        if (!n) return;
        Sound.play('ok');
        const err = this.nat.notificationAction(n.key, +cell.dataset.a);
        if (err && window.Toast) Toast.show(err);
        setTimeout(() => this.refresh(), 500);
        return;
      }
      case 'open': {
        const n = this.notifs[+cell.dataset.i];
        if (!n) return;
        Sound.play('launch');
        this.hide(true);
        this.nat.openNotification(n.key);
        return;
      }
      default:
    }
  },
  dismiss(i) {
    const n = this.notifs[i];
    if (!n || !n.clearable) return;
    Sound.play('back');
    this.nat.dismissNotification(n.key);
    this.notifs.splice(i, 1);
    this.render();
  },
  notifyTop() {
    if (PAGE === 'bottom') NativeB.toTop(JSON.stringify({ cmd: 'settingsChanged' }));
  },
  bind() {
    this.bound = true;
    gesture(this.el, {
      tap: e => {
        const t = e.target.closest('[data-act], .qn');
        if (!t) return;
        const r = this.grid.findIndex(row => row.includes(t));
        if (r >= 0) { this.fr = r; this.fc = this.grid[r].indexOf(t); this.paint(); }
        if (t.classList.contains('qs')) { this.slideTo(t, e.clientX); return; }
        this.act(t);
      },
      start: (e, s) => { const t = s.target.closest('.qs'); s.slider = t; if (t) this.dragging = true; },
      drag: (e, s) => { if (s.slider) this.slideTo(s.slider, e.clientX); },
      end: (e, s) => {
        this.dragging = false;
        if (!s.slider) {
          const n = e.target.closest && e.target.closest('.qn');
          if (s.axis === 'x' && Math.abs(s.dx) > 120 && n) this.dismiss(+n.dataset.i);
        }
      },
    });
  },
  slideTo(slider, x) {
    const tr = $('.track', slider).getBoundingClientRect();
    const v = clamp((x - tr.left) / tr.width, 0, 1);
    this.setSlider(slider.dataset.act, Math.round(v * 100) / 100);
  },
};
