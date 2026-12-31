'use strict';
/* The quick menu, in the theme's colors. It shows one of two parts: the quick settings (Select, or a tap on the bottom
   screen's time) with switches, brightness, volume and what's playing, or the notifications (Alerts on the bottom
   screen). X changes to the other one. The bottom screen shows it with two screens, the top screen with one; the
   controller drives it either way. Loaded by both pages. */

const $$ = (s, root = document) => [...root.querySelectorAll(s)];

const QuickPanel = {
  el: null, nat: null, open: false, part: 'settings', known: false, html: '', state: {}, notifs: [], granted: true, np: null, fr: 0, fc: 0, grid: [], onClose: null, poll: 0,
  TOGGLES: [
    { id: 'wifi', glyph: 'wifi', label: 'Wi-Fi' },
    { id: 'bt', glyph: 'bluetooth', label: 'Bluetooth' },
    { id: 'dnd', glyph: 'moon', label: 'Quiet' },
    { id: 'lights', glyph: 'stick', label: 'Lights' },
    { id: 'music', glyph: 'music', label: 'Music' },
    { id: 'screens', glyph: 'nds', label: 'Screens' },
    { id: 'settings', glyph: 'settings', label: 'Settings' },
  ],

  /* host: the element to fill; nat: Native (top) or NativeB (bottom); part: 'settings' or 'notifs', in place of the
     other one when that is open; onClose: called after it closes. */
  show(host, nat, part, onClose) {
    this.el = host;
    this.nat = nat;
    this.part = part;
    this.onClose = onClose;
    this.open = true;
    document.documentElement.dataset.quick = part;
    this.fr = 0;
    this.fc = 0;
    this.html = '';
    const list = $('.qlist', host);
    if (list) list.scrollTop = 0;
    if (this.known) this.render();
    host.classList.add('on');
    Sound.play('open');
    clearInterval(this.poll);
    this.poll = setInterval(() => this.refresh(true), 4000);
    this.refresh();
  },
  turn() { this.show(this.el, this.nat, this.part === 'notifs' ? 'settings' : 'notifs', this.onClose); },
  hide(quiet) {
    if (!this.open) return;
    this.open = false;
    delete document.documentElement.dataset.quick;
    clearInterval(this.poll);
    if (this.el) this.el.classList.remove('on');
    if (!quiet) Sound.play('back');
    if (this.onClose) this.onClose();
  },
  async refresh(soft) {
    try {
      const [q, n, st] = await Promise.all([Api.get('/api/quick'), Api.get('/api/notifs'), Api.get('/api/status')]);
      this.state = Object.assign(q, { battery: st.battery, charging: st.charging });
      // Messages from social apps can still be read after they're dismissed. Android has nothing left of them.
      const list = n.list || [], keys = new Set(list.map(x => x.key));
      this.notifs = list.concat((n.feed || []).filter(x => !keys.has(x.key)).map(x => Object.assign(x, { gone: true, clearable: false, actions: [] })));
      this.granted = n.granted;
      const np = st.np || {}, local = np.local && np.local.active ? Object.assign({ src: 'local' }, np.local) : null;
      const ext = np.external && np.external.active ? np.external : null;
      this.np = local && (local.playing || !ext) ? local : ext;
      this.known = true;
    } catch (_) { /* server restarting */ }
    if (!this.open || (soft && this.dragging)) return;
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
        case 'screens': on = s.screenMode === 'dual'; sub = s.screenMode === 'dual' ? 'Two' : 'One'; break;
        default: sub = '';
      }
      if (t.id === 'lights' && !s.lightsSupported) return '';
      return `<div class="qt${on ? ' on' : ''}" data-act="${t.id}"><span class="gl">${miniGlyph(t.glyph)}</span><b>${esc(t.label)}</b><em>${esc(sub)}</em></div>`;
    };
    const bri = typeof s.brightness === 'number' ? s.brightness : 0.5, vol = typeof s.volume === 'number' ? s.volume : 0.5;
    const slider = (id, v, gl, label) => `<div class="qs" data-act="${id}"><span class="gl">${miniGlyph(gl)}</span><div class="track"><div class="fill" style="width:${Math.round(v * 100)}%"></div><div class="knob" style="left:${Math.round(v * 100)}%"></div></div><span class="qv">${Math.round(v * 100)}%</span><span class="ql">${label}</span></div>`;
    const np = this.np;
    const nps = np ? `<div class="qnp"><img class="art" src="/img/np?t=${Date.now() >> 12}" onerror="this.style.visibility='hidden'"><div class="nt"><b>${esc(np.title || 'Playing')}</b><span>${esc(np.artist || np.app || '')}</span></div>`
      + `<div class="qb" data-act="np-prev">${miniGlyph('prev')}</div><div class="qb" data-act="np-toggle">${miniGlyph(np.playing ? 'pause' : 'play')}</div><div class="qb" data-act="np-next">${miniGlyph('next')}</div></div>` : '';
    const row = (n, i) => {
      const acts = (n.actions || []).map(a => `<span class="na" data-act="na" data-i="${i}" data-a="${a.i}">${esc(a.title)}</span>`).join('');
      return `<div class="qn" data-i="${i}"><img class="ni" src="${n.gone ? pkgIcon(n.pkg) : '/img/notif?key=' + enc(n.key)}" onerror="this.onerror=null;this.src='${pkgIcon(n.pkg)}'">`
        + `<div class="nb"><div class="nh"><span>${esc(n.app)}</span><em>${esc(Fmt.ago(n.time))}</em></div><b>${esc(n.title)}</b><p>${esc(n.text)}</p>${acts ? `<div class="nacts">${acts}</div>` : ''}</div>`
        + `${n.clearable ? `<span class="nx" data-act="nx" data-i="${i}">${closeMark()}</span>` : ''}</div>`;
    };
    const rows = this.notifs.map(row), here = this.notifs.filter(n => !n.gone).length;
    const empty = !this.granted ? `<div class="qempty" data-act="grant">Turn on notification access to see notifications here</div>`
      : here ? '' : `<div class="qempty">No notifications</div>`;
    const notifs = this.part === 'notifs', foot = (act, label) => `<span class="qf" data-act="${act}">${label}</span>`;
    // On the bottom screen, the header right above shows these.
    const status = PAGE === 'bottom' ? '' : `<span class="sti">${wifiSvg(s.wifi && s.wifiConnected, s.wifiLevel || 0, s.wifiMax || 4)}</span>`
      + `<span class="sti">${batterySvg(s.battery || 0, s.charging)}</span><span class="pct">${s.battery != null ? s.battery + '%' : ''}</span><span class="time">${esc(Fmt.clock(new Date(), !!Theme.s.clock24))}</span>`;
    const html = `<div class="qhead"><span class="qtitle">${notifs ? 'Notifications' : 'Quick Settings'}</span>${status}</div>`
      + (notifs ? `<div class="qlist">${empty}${rows.slice(0, here).join('')}${rows[here] ? `<div class="qsec">Dismissed Messages</div>${rows.slice(here).join('')}` : ''}</div>`
        : `<div class="qtoggles">${this.TOGGLES.map(tog).join('')}</div>`
          + slider('brightness', bri, 'display', s.autoBrightness ? 'Brightness · Auto' : 'Brightness') + slider('volume', vol, 'sound', 'Volume') + nps)
      + `<div class="qfoot">${foot('turn', `<span class="k">X</span>${notifs ? 'Quick Settings' : 'Notifications'}`)}`
      + (notifs ? (here ? foot('clear', 'Clear All') : '') : foot('android', 'Android Settings') + (s.thor ? foot('thor', 'Thor Settings') : '')) + '</div>';
    // This runs every few seconds. A list that hasn't changed stays as it is, also under a finger that moves it.
    if (notifs && html === this.html) return;
    this.html = html;
    const was = $('.qlist', this.el), at = was ? was.scrollTop : 0;
    this.panel = $('.qpanel', this.el) || this.el.appendChild(el('div'));
    this.panel.className = 'qpanel' + (notifs ? ' notifs' : '');
    this.panel.innerHTML = html;
    // A long song gets smaller until the sheet holds all of it.
    const song = $('.qnp .nt', this.panel), end = this.panel.lastElementChild;
    for (let px = 23; song && px > 14 && end.offsetTop + end.offsetHeight > this.panel.clientHeight - 20; px--) song.style.fontSize = px + 'px';
    if (notifs) $('.qlist', this.el).scrollTop = at;
    this.buildGrid();
    this.paint();
    if (!this.bound) this.bind();
  },
  /* Focus rows in screen order: [cells], so the d-pad moves the way the eye does. */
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
      case 'x': this.turn(); return true;
      // Like a tap on the time: the quick settings come back, or close.
      case 'select': if (this.part === 'notifs') this.turn(); else this.hide(); return true;
      case 'back': this.hide(); return true;
      default: return true;
    }
  },
  value(id) { return typeof this.state[id] === 'number' ? this.state[id] : 0.5; },
  slide(id, d) {
    this.setSlider(id, clamp(this.value(id) + d, 0, 1));
    Sound.play('move');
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
      if (st.pending) return;
      if (st.opened === 'asked') {
        Object.assign(this.state, st);
        this.render();
        this.say('Allow Crosswave in Shizuku, then press it again');
        return;
      }
      if (st.opened) { this.hide(true); return; }
      // A drag still owns the slider node. Rebuilding the panel here detaches it, and the next
      // move reads a 0-wide track and snaps to 0% or 100%.
      if (this.dragging) {
        const b = this.state.brightness, v = this.state.volume;
        Object.assign(this.state, st);
        this.state.brightness = b;
        this.state.volume = v;
        return;
      }
      Object.assign(this.state, st);
    } catch (_) { /* nothing new */ }
    this.render();
  },
  /* A short line under the panel's heading. */
  say(msg) {
    let n = $('.qsay', this.el);
    if (!n) { n = el('div', 'qsay'); this.panel.insertBefore(n, this.panel.children[1] || null); }
    n.textContent = msg;
    clearTimeout(this.sayTimer);
    this.sayTimer = setTimeout(() => n.remove(), 4000);
  },
  /* What the top screen should do for a switch pressed here (the bottom page tells the top). */
  top(cmd) {
    if (PAGE === 'top') CB.fromQuick(cmd);
    else this.nat.toTop(JSON.stringify(Object.assign({ t: 'quick' }, cmd)));
  },
  act(cell) {
    const a = cell.dataset.act || (cell.classList.contains('qn') ? 'open' : '');
    switch (a) {
      case 'wifi': case 'bt': case 'dnd': case 'lights': case 'music':
        Sound.play('ok');
        this.apply(this.nat.quick(a, ''));
        if (a === 'lights' || a === 'music') this.top({ cmd: 'settingsChanged' });
        return;
      case 'screens':
        Sound.play('ok');
        this.hide(true);
        this.top({ cmd: 'screens', on: this.state.screenMode !== 'dual' });
        return;
      case 'settings':
        Sound.play('ok');
        this.hide(true);
        this.top({ cmd: 'goto', cat: 'settings' });
        return;
      case 'android': this.hide(true); this.apply(this.nat.quick('android', '')); return;
      case 'thor': this.hide(true); this.apply(this.nat.quick('thor', '')); return;
      case 'grant': this.hide(true); this.apply(this.nat.quick('listener', '')); return;
      case 'np-prev': this.media('prev'); return;
      case 'np-next': this.media('next'); return;
      case 'np-toggle': this.media('toggle'); return;
      case 'turn': this.turn(); return;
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
        this.nat.notificationAction(n.key, +cell.dataset.a);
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
  /* Crosswave's own music, or the app that's playing. */
  media(cmd) {
    Sound.play('ok');
    const np = this.np;
    if (np && np.src === 'local') this.top({ cmd: 'music', what: cmd });
    else if (PAGE === 'top') Native.mediaControl(np ? np.pkg || '' : '', cmd);
    else this.nat.mediaControl(np ? np.pkg || '' : '', cmd);
    setTimeout(() => this.refresh(), 500);
  },
  dismiss(i) {
    const n = this.notifs[i];
    if (!n || !n.clearable) return;
    Sound.play('back');
    this.nat.dismissNotification(n.key);
    this.notifs.splice(i, 1);
    this.render();
  },
  /* Taps select and press, a drag moves a slider, a sideways swipe dismisses a notification, a tap outside closes. */
  bind() {
    this.bound = true;
    let st = null, used = false;
    // A tap in here counts when the finger lifts. The browser's click follows, and once this has closed it would press
    // what lies behind.
    window.addEventListener('pointerdown', () => { used = false; }, true);
    window.addEventListener('click', e => { if (used) e.stopPropagation(); used = false; }, true);
    this.el.addEventListener('pointerdown', e => {
      e.stopPropagation();
      st = { x: e.clientX, y: e.clientY, target: e.target, inside: e.target.closest('.qpanel'), slider: e.target.closest('.qs'), moved: false };
      if (st.slider) { this.dragging = true; this.slideTo(st.slider, e.clientX); }
      try { this.el.setPointerCapture(e.pointerId); } catch (_) { /* gone */ }
    });
    this.el.addEventListener('pointermove', e => {
      if (!st) return;
      if (Math.abs(e.clientX - st.x) > 14 || Math.abs(e.clientY - st.y) > 14) st.moved = true;
      if (st.slider) this.slideTo(st.slider, e.clientX);
    });
    const up = e => {
      if (!st) return;
      e.stopPropagation();
      used = true;
      const s = st;
      st = null;
      this.dragging = false;
      if (s.slider || e.type === 'pointercancel') return;
      const dx = e.clientX - s.x, dy = e.clientY - s.y;
      const n = s.target.closest && s.target.closest('.qn');
      if (n && Math.abs(dx) > 120 && Math.abs(dx) > Math.abs(dy) * 1.5) { this.dismiss(+n.dataset.i); return; }
      if (s.moved) return;
      if (!s.inside) { this.hide(); return; }
      const t = s.target.closest('[data-act], .qn');
      if (!t) return;
      const r = this.grid.findIndex(row => row.includes(t));
      if (r >= 0) { this.fr = r; this.fc = this.grid[r].indexOf(t); this.paint(); }
      this.act(t);
    };
    this.el.addEventListener('pointerup', up);
    this.el.addEventListener('pointercancel', up);
  },
  slideTo(slider, x) {
    const tr = $('.track', slider).getBoundingClientRect();
    const v = clamp((x - tr.left) / tr.width, 0, 1);
    this.setSlider(slider.dataset.act, Math.round(v * 100) / 100);
  },
};
