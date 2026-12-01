'use strict';
/* Overlays on the top screen: menus (Start, Options), grids (All Apps, folders, the app picker),
   search and dialogs. Each works by controller and by touch, and tells the bottom screen what's selected. */

const Toast = {
  timer: 0,
  show(msg, ms = 2600) {
    const t = $('#toast');
    t.textContent = msg;
    t.classList.add('on');
    clearTimeout(this.timer);
    this.timer = setTimeout(() => t.classList.remove('on'), ms);
  },
};

/* ---------- menu (Cocoon's Start menu look: a glass column on the left) ---------- */
class MenuView {
  /* items: { label, glyph, sub, value() , act(), kind: 'action'|'toggle'|'choice'|'sub'|'header', choices: [[v, label]],
     get(), set(v), disabled } */
  constructor(title, items, opts = {}) {
    this.title = title;
    this.items = items;
    this.opts = opts;
    this.i = Math.max(0, items.findIndex(x => x.kind !== 'header' && !x.disabled));
    this.el = el('div', 'ov scrim');
    const panel = el('div', 'menu' + (opts.wide ? ' wide' : '') + (opts.right ? ' right' : ''));
    if (title) panel.appendChild(el('div', 'mhead', (opts.glyph ? glyph(opts.glyph) : '') + `<span>${esc(title)}</span>`));
    this.list = el('div', 'mlist');
    panel.appendChild(this.list);
    if (opts.foot !== false) panel.appendChild(el('div', 'mfoot', `<b>A</b> Select <b>B</b> Back`));
    this.el.appendChild(panel);
    this.panel = panel;
    this.render();
    gesture(this.el, {
      tap: (e, s) => {
        const row = e.target.closest('.mi');
        if (!row) { if (!panel.contains(e.target)) this.close(); return; }
        const i = +row.dataset.i;
        if (this.items[i].kind === 'header' || this.items[i].disabled) return;
        const was = this.i === i;
        this.focus(i, false);
        if (this.items[i].kind === 'choice' && was) this.cycle(1);
        else this.activate();
      },
      long: (e) => {
        const row = e.target.closest('.mi');
        if (row && this.opts.onLong) this.opts.onLong(this.items[+row.dataset.i]);
      },
    });
  }
  render() {
    this.list.innerHTML = '';
    this.items.forEach((it, i) => {
      const r = el('div', 'mi ' + (it.kind || 'action') + (it.disabled ? ' dis' : '') + (i === this.i ? ' focus' : ''));
      r.dataset.i = i;
      if (it.kind === 'header') {
        r.textContent = it.label;
      } else {
        let v = '';
        if (it.kind === 'toggle') v = `<span class="sw${it.get() ? ' on' : ''}"><i></i></span>`;
        else if (it.kind === 'choice') {
          const cur = it.get(), c = (it.choices || []).find(x => x[0] === cur);
          v = `<span class="val">‹ ${esc(c ? c[1] : cur)} ›</span>`;
        } else if (it.kind === 'sub') v = '<span class="chev">›</span>';
        else if (it.value) v = `<span class="val">${esc(it.value())}</span>`;
        const icon = it.icon ? `<img class="mic" src="${esc(it.icon)}">` : it.glyph ? glyph(it.glyph, 'mgl') : '';
        r.innerHTML = `${icon}<span class="ml"><span class="mt">${esc(it.label)}</span>${it.sub ? `<span class="ms">${esc(it.sub)}</span>` : ''}</span>${v}`;
      }
      this.list.appendChild(r);
    });
    this.scrollTo(false);
  }
  focus(i, sound = true) {
    if (i === this.i) return;
    this.i = i;
    $$('.mi.focus', this.list).forEach(e => e.classList.remove('focus'));
    const r = this.list.children[i];
    if (r) r.classList.add('focus');
    this.scrollTo(true);
    if (sound) Sound.play('move');
    App.changed();
  }
  scrollTo(smooth) {
    const r = this.list.children[this.i];
    if (!r) return;
    const top = r.offsetTop, bottom = top + r.offsetHeight, st = this.list.scrollTop, h = this.list.clientHeight;
    let to = st;
    if (top < st + 10) to = top - 10;
    else if (bottom > st + h - 10) to = bottom - h + 10;
    if (to !== st) this.list.scrollTo({ top: to, behavior: smooth ? 'smooth' : 'auto' });
  }
  /* Up from the first item goes to the last, as in Cocoon's menus; headers and disabled items are skipped. */
  move(d) {
    const n = this.items.length;
    let i = this.i;
    for (let k = 0; k < n; k++) {
      i = (i + d + n) % n;
      const it = this.items[i];
      if (it.kind !== 'header' && !it.disabled) break;
    }
    this.focus(i);
  }
  cycle(d) {
    const it = this.items[this.i];
    if (!it || it.kind !== 'choice') return false;
    const ch = it.choices, cur = ch.findIndex(x => x[0] === it.get());
    const next = ch[(cur + d + ch.length) % ch.length];
    it.set(next[0]);
    Sound.play(d > 0 ? 'up' : 'down');
    this.render();
    App.changed();
    return true;
  }
  activate() {
    const it = this.items[this.i];
    if (!it || it.disabled) return;
    if (it.kind === 'toggle') {
      it.set(!it.get());
      Sound.play('ok');
      this.render();
      App.changed();
      return;
    }
    if (it.kind === 'choice') { this.cycle(1); return; }
    Sound.play(it.kind === 'sub' ? 'open' : 'ok');
    if (this.opts.closeOnAct !== false && it.kind !== 'sub' && !it.stay) this.close(true);
    if (it.act) it.act();
  }
  key(k) {
    switch (k) {
      case 'up': this.move(-1); return true;
      case 'down': this.move(1); return true;
      case 'left': if (!this.cycle(-1) && this.opts.onLeft) this.opts.onLeft(); return true;
      case 'right': if (!this.cycle(1) && this.items[this.i] && this.items[this.i].kind === 'sub') this.activate(); return true;
      case 'ok': this.activate(); return true;
      case 'back': this.close(); return true;
      case 'start': if (this.opts.isStart) this.close(); return true;
      default: return true;
    }
  }
  show() { UI.push(this); }
  close(quiet) {
    if (!quiet) Sound.play('back');
    UI.pop(this);
    if (this.opts.onClose) this.opts.onClose();
  }
  vm() {
    const it = this.items[this.i];
    if (this.opts.about) return Object.assign({}, this.opts.about, { menu: this.title, menuItem: it ? it.label : '' });
    return { type: 'vm', kind: 'menu', title: it ? it.label : this.title, sub: it && it.desc ? it.desc : this.title,
      heroOrb: Theme.orb('glyph:' + (it && it.glyph ? it.glyph : this.opts.glyph || 'apps'), 512), theme: Theme.stamp };
  }
}

/* ---------- grid (All Apps, folders, picker, themes, screenshots) ---------- */
class GridView {
  /* o: { title, glyphKey, items: [{ id, title, sub, icon, orb, checked, wide }], cols, tw, th, labels, check,
     index, onOpen(it), onOptions(it), onDone(items), empty, actions: [{ label, glyph, key, act }] } */
  constructor(o) {
    this.o = Object.assign({ cols: 7, tw: 168, th: 168, labels: true, gapX: 74, gapY: 92 }, o);
    this.items = o.items || [];
    this.i = 0;
    this.el = el('div', 'ov grid' + (o.cls ? ' ' + o.cls : ''));
    const head = el('div', 'ghead');
    head.innerHTML = `<span class="back"><b>B</b>${glyph('back', 'arr')}</span>${o.glyphKey ? `<img class="gorb" src="${Theme.orb(o.glyphKey, 128)}">` : ''}<span class="gt">${esc(o.title)}</span><span class="gsub"></span><span class="gact"></span>`;
    this.head = head;
    this.scroll = el('div', 'gscroll');
    this.wrap = el('div', 'gwrap');
    this.ring = el('div', 'gring', '<div class="ring"></div><div class="glow"></div>');
    this.wrap.appendChild(this.ring);
    this.scroll.appendChild(this.wrap);
    this.el.append(head, this.scroll);
    if (o.index) {
      this.indexEl = el('div', 'gindex');
      this.el.appendChild(this.indexEl);
    }
    (o.actions || []).forEach(a => {
      const b = el('span', 'gbtn', `${a.key ? `<b>${esc(a.key)}</b>` : ''}${a.glyph ? glyph(a.glyph) : ''}<span>${esc(a.label)}</span>`);
      gesture(b, { tap: () => { Sound.play('ok'); a.act(); } });
      $('.gact', head).appendChild(b);
    });
    gesture($('.back', head), { tap: () => this.close() });
    gesture(this.scroll, {
      tap: (e) => {
        const t = e.target.closest('.gt-tile');
        if (!t) return;
        const i = +t.dataset.i;
        if (i === this.i || Settings.get('oneTap') || this.o.check) { this.focus(i, false); this.activate(); }
        else this.focus(i);
      },
      long: (e) => {
        const t = e.target.closest('.gt-tile');
        if (!t) return;
        this.focus(+t.dataset.i, false);
        Sound.play('pop');
        if (this.o.onOptions) this.o.onOptions(this.items[this.i], this);
      },
    });
    this.render();
  }
  get colW() { return this.o.tw + this.o.gapX; }
  get rowH() { return this.o.th + (this.o.labels ? this.o.gapY : 40); }
  setItems(items, keepId) {
    this.items = items;
    const id = keepId || (this.items[this.i] && this.items[this.i].id);
    this.render();
    const at = this.items.findIndex(x => x.id === id);
    this.i = at >= 0 ? at : clamp(this.i, 0, Math.max(0, this.items.length - 1));
    this.paint(false);
  }
  render() {
    $$('.gt-tile, .gempty', this.wrap).forEach(e => e.remove());
    const { cols, tw, th } = this.o;
    const left = Math.round((1920 - (cols * tw + (cols - 1) * this.o.gapX)) / 2);
    this.left = left;
    this.items.forEach((it, i) => {
      const t = el('div', 'gt-tile' + (it.orb ? ' orb' : '') + (it.wide ? ' wide' : '') + (this.o.check ? ' check' : '') + (it.checked ? ' on' : ''));
      t.dataset.i = i;
      t.style.left = (left + (i % cols) * this.colW) + 'px';
      t.style.top = (Math.floor(i / cols) * this.rowH + 26) + 'px';
      t.style.width = tw + 'px';
      t.innerHTML = `<div class="ic" style="height:${th}px">${it.icon ? `<img loading="lazy" decoding="async" src="${esc(it.icon)}">` : ''}${it.badge ? `<div class="badge">${it.badge}</div>` : ''}${this.o.check ? '<div class="tick"></div>' : ''}</div>`
        + (this.o.labels ? `<div class="lb">${esc(it.title)}</div>${it.sub && this.o.subs ? `<div class="lbs">${esc(it.sub)}</div>` : ''}` : '');
      const img = $('img', t);
      if (img && it.fallback) img.onerror = () => { img.onerror = null; img.src = it.fallback; };
      this.wrap.appendChild(t);
    });
    this.wrap.style.height = (Math.ceil(this.items.length / cols) * this.rowH + 120) + 'px';
    if (!this.items.length) this.wrap.appendChild(el('div', 'gempty', esc(this.o.empty || 'Nothing here yet')));
    $('.gsub', this.head).textContent = this.o.count === false ? '' : Fmt.plural(this.items.length, this.o.noun || 'item');
    if (this.indexEl) {
      const letters = [];
      this.items.forEach(it => {
        const ch = (it.title || '#').charAt(0).toUpperCase();
        const L = /[A-Z]/.test(ch) ? ch : '#';
        if (!letters.includes(L)) letters.push(L);
      });
      this.letters = letters;
      this.indexEl.innerHTML = letters.map(L => `<span data-l="${L}">${L}</span>`).join('');
      gesture(this.indexEl, {
        tap: e => { const s = e.target.closest('span'); if (s) this.jumpLetter(s.dataset.l); },
        drag: e => {
          const s = document.elementFromPoint(this.indexEl.getBoundingClientRect().left + 20, e.clientY);
          if (s && s.dataset && s.dataset.l) this.jumpLetter(s.dataset.l);
        },
      });
    }
    this.paint(false);
  }
  letterOf(it) { const ch = (it.title || '#').charAt(0).toUpperCase(); return /[A-Z]/.test(ch) ? ch : '#'; }
  jumpLetter(L) {
    const i = this.items.findIndex(it => this.letterOf(it) === L);
    if (i >= 0) this.focus(i);
  }
  paint(smooth = true) {
    $$('.gt-tile.focus', this.wrap).forEach(e => e.classList.remove('focus'));
    const t = this.wrap.querySelector(`.gt-tile[data-i="${this.i}"]`);
    this.ring.style.display = t ? '' : 'none';
    if (t) {
      t.classList.add('focus');
      const { cols, tw, th } = this.o;
      const x = this.left + (this.i % cols) * this.colW, y = Math.floor(this.i / cols) * this.rowH + 26;
      this.ring.style.transform = `translate3d(${x}px,${y}px,0)`;
      this.ring.style.width = tw + 'px';
      this.ring.style.height = th + 'px';
      this.ring.classList.toggle('sq', !!(this.items[this.i] && this.items[this.i].wide));
      const st = this.scroll.scrollTop, h = this.scroll.clientHeight;
      let to = st;
      if (y < st + 20) to = y - 20;
      else if (y + this.rowH > st + h - 10) to = y + this.rowH - h + 10;
      if (to !== st) this.scroll.scrollTo({ top: Math.max(0, to), behavior: smooth ? 'smooth' : 'auto' });
    }
    if (this.indexEl && this.items[this.i]) {
      const L = this.letterOf(this.items[this.i]);
      $$('span', this.indexEl).forEach(s => s.classList.toggle('on', s.dataset.l === L));
    }
    App.changed();
  }
  focus(i, sound = true) {
    i = clamp(i, 0, this.items.length - 1);
    if (i === this.i) return;
    this.i = i;
    if (sound) Sound.play('move');
    this.paint();
  }
  activate() {
    const it = this.items[this.i];
    if (!it) return;
    if (this.o.check) {
      it.checked = !it.checked;
      const t = this.wrap.querySelector(`.gt-tile[data-i="${this.i}"]`);
      if (t) t.classList.toggle('on', it.checked);
      Sound.play('ok');
      App.changed();
      return;
    }
    if (this.o.onOpen) this.o.onOpen(it, this);
  }
  key(k) {
    const cols = this.o.cols;
    switch (k) {
      case 'left': this.focus(this.i - 1); return true;
      case 'right': this.focus(this.i + 1); return true;
      case 'up': if (this.i >= cols) this.focus(this.i - cols); return true;
      case 'down': if (this.i + cols < this.items.length) this.focus(this.i + cols); else if (Math.floor(this.i / cols) < Math.floor((this.items.length - 1) / cols)) this.focus(this.items.length - 1); return true;
      case 'l1': case 'l2': case 'r2': {
        const back = k !== 'r2';
        if (this.letters && this.items[this.i]) {
          const at = this.letters.indexOf(this.letterOf(this.items[this.i]));
          const L = this.letters[clamp(at + (back ? -1 : 1), 0, this.letters.length - 1)];
          this.jumpLetter(L);
        } else this.focus(this.i + (back ? -cols * 3 : cols * 3));
        return true;
      }
      case 'ok': this.activate(); return true;
      case 'options': if (this.o.onOptions && this.items[this.i]) { Sound.play('pop'); this.o.onOptions(this.items[this.i], this); } return true;
      case 'start': if (this.o.onDone) { this.o.onDone(this.items, this); } else if (this.o.onStart) this.o.onStart(); return true;
      case 'x': if (this.o.onX) this.o.onX(); return true;
      case 'back': this.close(); return true;
      default: return true;
    }
  }
  show() { UI.push(this); Sound.play('open'); }
  close(quiet) {
    if (!quiet) Sound.play('close');
    UI.pop(this);
    if (this.o.onClose) this.o.onClose();
  }
  vm() {
    const it = this.items[this.i];
    if (!it) return { type: 'vm', kind: 'none', title: this.o.title, theme: Theme.stamp };
    if (this.o.vm) return this.o.vm(it);
    return it.vm || VM.item(it, null);
  }
}

/* ---------- dialogs ---------- */
const Dialog = {
  /* A question with buttons; resolves with the chosen button's value (or null on Back). */
  ask(title, msg, buttons) {
    return new Promise(resolve => {
      const v = {
        el: el('div', 'ov scrim'), i: 0,
        key(k) {
          if (k === 'left' || k === 'up') this.set(this.i - 1);
          else if (k === 'right' || k === 'down') this.set(this.i + 1);
          else if (k === 'ok') this.done(buttons[this.i].v);
          else if (k === 'back') this.done(null);
          return true;
        },
        set(i) { this.i = clamp(i, 0, buttons.length - 1); $$('.dbtn', this.el).forEach((b, j) => b.classList.toggle('focus', j === this.i)); Sound.play('move'); },
        done(val) { Sound.play(val == null ? 'back' : 'ok'); UI.pop(this); resolve(val); },
        vm() { return { type: 'vm', kind: 'menu', title, sub: msg, heroOrb: Theme.orb('glyph:bell', 512), theme: Theme.stamp }; },
      };
      const box = el('div', 'dialog');
      box.innerHTML = `<div class="dt">${esc(title)}</div>${msg ? `<div class="dm">${esc(msg)}</div>` : ''}<div class="dbtns">${buttons.map((b, j) => `<span class="dbtn${j === 0 ? ' focus' : ''}" data-j="${j}">${esc(b.label)}</span>`).join('')}</div>`;
      v.el.appendChild(box);
      gesture(v.el, { tap: e => { const b = e.target.closest('.dbtn'); if (b) v.done(buttons[+b.dataset.j].v); else if (!box.contains(e.target)) v.done(null); } });
      UI.push(v);
      Sound.play('pop');
    });
  },
  /* A line of text, typed with the on-screen keyboard (it opens on the bottom screen). */
  text(title, value, placeholder) {
    return new Promise(resolve => {
      const box = el('div', 'dialog');
      box.innerHTML = `<div class="dt">${esc(title)}</div><input class="din" maxlength="40" placeholder="${esc(placeholder || '')}"><div class="dbtns"><span class="dbtn focus" data-v="ok">Done</span><span class="dbtn" data-v="cancel">Cancel</span></div>`;
      const input = $('input', box);
      input.value = value || '';
      const v = {
        el: el('div', 'ov scrim'),
        key(k) {
          if (k === 'ok') this.done(true);
          else if (k === 'back') this.done(false);
          return true;
        },
        done(ok) {
          Native.setTextMode(false);
          input.blur();
          UI.pop(this);
          Sound.play(ok ? 'ok' : 'back');
          resolve(ok ? input.value.trim() : null);
        },
        vm() { return { type: 'vm', kind: 'menu', title, sub: 'Type on the keyboard, then press A or Done', heroOrb: Theme.orb('glyph:chat', 512), theme: Theme.stamp }; },
      };
      v.el.appendChild(box);
      input.addEventListener('keydown', e => { if (e.key === 'Enter') { e.preventDefault(); v.done(true); } });
      gesture(v.el, { tap: e => {
        const b = e.target.closest('.dbtn');
        if (b) v.done(b.dataset.v === 'ok');
        else if (e.target === input) { input.focus(); Native.setTextMode(true); }
      } });
      UI.push(v);
      Sound.play('pop');
      setTimeout(() => { input.focus(); input.select(); Native.setTextMode(true); }, 60);
    });
  },
};

/* ---------- views built on those ---------- */
const Views = {
  appItems(filter) {
    return Object.values(Data.apps).filter(a => !Data.hidden.has(a.pkg) && (!filter || filter(a)))
      .map(a => Items.get('app:' + a.pkg)).filter(Boolean)
      .sort((a, b) => a.title.localeCompare(b.title, undefined, { sensitivity: 'base' }));
  },
  drawer() {
    const g = new GridView({ title: 'All Apps', glyphKey: 'glyph:allapps', items: this.appItems(), index: true, noun: 'app',
      onOpen: it => Actions.open(it), onOptions: it => Actions.options(it, null, g),
      actions: [{ label: 'Search', glyph: 'search', key: 'X', act: () => Views.search() }],
      onX: () => Views.search() });
    g.show();
    return g;
  },
  folder(it) {
    let items = [], title = it.title, key = it.type === 'row' ? it.row.key : 'glyph:apps';
    if (it.type === 'folder' && it.folder === 'plat') {
      key = 'plat:' + it.plat;
      items = (Data.byPlat[it.plat] || []).map(g => Items.get('game:' + g.id)).filter(Boolean)
        .sort((a, b) => (b.last || 0) - (a.last || 0) || a.title.localeCompare(b.title));
    } else if (it.id === 'sys:emulators') {
      key = 'smart:emulators';
      items = Data.emulators().map(a => Items.get('app:' + a.pkg)).filter(Boolean);
    } else if (it.type === 'row') {
      items = Layout.items(it.row);
    }
    const g = new GridView({ title, glyphKey: key, items, noun: it.type === 'folder' ? 'game' : 'item', subs: false,
      onOpen: x => Actions.open(x, it.type === 'row' ? it.row : null),
      onOptions: x => Actions.options(x, it.type === 'row' ? it.row : null, g),
      actions: it.type === 'row' ? [{ label: 'Add Apps', glyph: 'plus', key: 'Start', act: () => Actions.addApps(it.row, g) }] : [],
      onStart: it.type === 'row' ? () => Actions.addApps(it.row, g) : null,
      empty: it.type === 'row' ? 'This row is empty. Press Start to add apps.' : 'No games found' });
    g.show();
    return g;
  },
  search() {
    if (UI.stack.some(v => v.isSearch)) return;
    const box = el('div', 'searchbar', `${glyph('search', 'sgl')}<input placeholder="Search apps, games and settings">`);
    const input = $('input', box);
    const g = new GridView({ title: 'Search', glyphKey: 'glyph:search', items: [], noun: 'result', cls: 'search', subs: true,
      empty: 'Type to search', onOpen: it => it.run ? it.run() : Actions.open(it), onOptions: it => it.run ? null : Actions.options(it, null, g) });
    g.isSearch = true;
    g.el.insertBefore(box, g.scroll);
    const run = () => {
      const q = input.value.trim().toLowerCase();
      if (!q) { g.setItems([]); return; }
      const has = s => (s || '').toLowerCase().includes(q);
      const apps = Object.values(Data.apps).filter(a => has(Data.label(a)) || has(a.pkg)).map(a => Items.get('app:' + a.pkg)).filter(Boolean);
      const games = Object.values(Data.games).filter(x => has(x.title)).map(x => Items.get('game:' + x.id)).filter(Boolean);
      const sys = Object.keys(SYS).filter(k => has(SYS[k].title) || has(SYS[k].sub)).map(k => Items.get(k)).filter(Boolean);
      const sets = SettingsView.search(q);
      g.setItems([...apps, ...games, ...sys, ...sets].slice(0, 70));
    };
    input.addEventListener('input', run);
    const keyBase = g.key.bind(g);
    g.key = k => {
      if (k === 'x') { input.focus(); Native.setTextMode(true); return true; }
      if (k === 'back') { Native.setTextMode(false); }
      return keyBase(k);
    };
    gesture(box, { tap: () => { input.focus(); Native.setTextMode(true); } });
    g.show();
    setTimeout(() => { input.focus(); Native.setTextMode(true); }, 80);
    input.addEventListener('keydown', e => {
      if (e.key === 'Enter' || e.key === 'ArrowDown') { e.preventDefault(); input.blur(); Native.setTextMode(false); g.paint(); }
    });
    return g;
  },
};

/* ---------- what selecting things does ---------- */
const Actions = {
  open(it, row) {
    if (!it) return;
    switch (it.type) {
      case 'app': {
        Sound.play('launch');
        const err = Native.launchApp(it.pkg);
        if (err) { Sound.play('error'); Toast.show(err); }
        return;
      }
      case 'game': {
        Sound.play('launch');
        const err = Native.launchGame(it.game.id, '');
        if (err) { Sound.play('error'); Toast.show(err); }
        return;
      }
      case 'folder':
      case 'row':
        Views.folder(it);
        return;
      case 'sys':
        switch (it.id) {
          case 'sys:allapps': Views.drawer(); return;
          case 'sys:search': Views.search(); return;
          case 'sys:settings': SettingsView.open(); return;
          case 'sys:themes': ThemesView.open(); return;
          case 'sys:log': PlayLogView.open(); return;
          case 'sys:shots': ShotsView.open(); return;
          case 'sys:quick': App.quick(); return;
          case 'sys:emulators': Views.folder(it); return;
          default: return;
        }
      case 'setting':
        if (it.run) it.run();
        return;
      default:
    }
  },

  options(it, row, from) {
    if (!it) return;
    const items = [];
    const about = VM.item(it, row);
    const inDock = Layout.L.dock.includes(it.id);
    const rowItem = row && it.type !== 'row';
    const moveRows = () => Layout.L.rows.map(r => ({ label: r.name + (Layout.rowsOf(it.id).includes(r.id) ? '  ✓' : ''), glyph: r.key.split(':')[1],
      act: () => { UI.closeAll(); Layout.moveTo(it.id, r.id); Home.build(); Toast.show(`${it.title} is in ${r.name}`); } }));
    if (it.type === 'row') {
      const r = it.row;
      items.push({ label: 'Open Row', glyph: 'apps', act: () => Views.folder(it) });
      items.push({ label: 'Add Apps…', glyph: 'plus', act: () => Actions.addApps(r) });
      items.push({ label: 'Sort', glyph: 'quick', kind: 'choice', choices: [['manual', 'My Order'], ['recent', 'Recently Used'], ['name', 'Name'], ['played', 'Most Played']],
        get: () => r.sort, set: v => { r.sort = v; Layout.save(); Home.build(); } });
      if (r.type === 'network' || r.type === 'media' || /social|network/i.test(r.name))
        items.push({ label: 'Notification Controls…', glyph: 'bell', act: () => NotifView.open(r.type === 'network' ? 'social' : 'all') });
      items.push({ label: 'Rename Row', glyph: 'chat', act: async () => { const n = await Dialog.text('Rename row', r.name); if (n) { r.name = n; Layout.save(); Home.build(); } } });
      items.push({ label: 'Row Icon', glyph: 'star', kind: 'choice', choices: ROW_GLYPHS.map(g => [g === 'web' ? 'folder:web' : ['game', 'video', 'music', 'photos', 'settings'].includes(g) ? 'folder:' + g : 'glyph:' + g, g.charAt(0).toUpperCase() + g.slice(1)]),
        get: () => r.key, set: v => { r.key = v; Layout.save(); Home.build(); } });
      items.push({ label: 'Move Row Up', glyph: 'quick', stay: true, act: () => Actions.moveRow(r, -1) });
      items.push({ label: 'Move Row Down', glyph: 'quick', stay: true, act: () => Actions.moveRow(r, 1) });
      items.push({ label: 'New Row…', glyph: 'plus', act: () => Actions.newRow() });
      items.push({ label: 'Hide Row', glyph: 'power', act: () => { r.hidden = true; Layout.save(); Home.build(); Toast.show(`${r.name} is hidden. Show it again in Settings › Home › Rows.`); } });
      if (!r.type) items.push({ label: 'Delete Row', glyph: 'power', act: async () => {
        if (await Dialog.ask('Delete ' + r.name + '?', 'Its apps stay in All Apps.', [{ label: 'Delete', v: 1 }, { label: 'Cancel', v: null }])) {
          Layout.L.rows = Layout.L.rows.filter(x => x !== r);
          Layout.save();
          Home.build();
        }
      } });
    } else if (it.type === 'app') {
      items.push({ label: 'Open', glyph: 'apps', act: () => Actions.open(it) });
      if (App.dual()) items.push({ label: 'Open on Bottom Screen', glyph: 'thor', act: () => {
        Sound.play('launch');
        const err = Native.launchAppOnBottom(it.pkg);
        if (err) Toast.show(err);
      } });
      let shortcuts = [];
      try { shortcuts = JSON.parse(Native.shortcuts(it.pkg) || '[]'); } catch (_) {}
      for (const s of shortcuts) items.push({ label: s.label, icon: `/img/shortcut?pkg=${enc(it.pkg)}&id=${enc(s.id)}`, act: () => {
        Sound.play('launch');
        const err = Native.startShortcut(it.pkg, s.id);
        if (err) Toast.show(err);
      } });
      if (rowItem && !from) items.push({ label: 'Move', glyph: 'quick', act: () => Home.startMove() });
      items.push({ label: 'Move to Row', glyph: 'apps', kind: 'sub', act: () => new MenuView('Move ' + it.title + ' to…', moveRows(), { about }).show() });
      items.push({ label: inDock ? 'Unpin from Dock' : 'Pin to Dock', glyph: 'star', act: () => Actions.pin(it.id, !inDock) });
      items.push({ label: 'Rename', glyph: 'chat', act: async () => {
        const n = await Dialog.text('Rename ' + it.app.label, Data.label(it.app));
        if (n == null) return;
        const labels = Object.assign({}, Data.labels);
        if (!n || n === it.app.label) delete labels[it.pkg]; else labels[it.pkg] = n;
        Settings.set({ labels });
        Data.labels = labels;
        Home.build();
      } });
      items.push({ label: 'Notifications', glyph: 'bell', kind: 'toggle', get: () => NotifView.allowed(it.pkg), set: v => NotifView.allow(it.pkg, v) });
      if (Layout.rowsOf(it.id).length) items.push({ label: 'Remove from Row', glyph: 'power', act: () => { Layout.removeFromRows(it.id); Home.build(); Toast.show(`${it.title} is still in All Apps`); } });
      items.push({ label: 'Hide App', glyph: 'power', act: () => Actions.hide(it.pkg, true) });
      items.push({ label: 'Close App', glyph: 'power', sub: 'Stops it if it is running in the background', act: () => { Native.closeApp(it.pkg); Toast.show(`Closed ${it.title}`); } });
      items.push({ label: 'App Info', glyph: 'settings', act: () => Native.appInfo(it.pkg) });
      if (!it.system) items.push({ label: 'Uninstall', glyph: 'power', act: () => Native.uninstall(it.pkg) });
    } else if (it.type === 'game') {
      items.push({ label: 'Play', glyph: 'game', act: () => Actions.open(it) });
      const p = Data.plats[it.game.platform];
      for (const pl of (p && p.players) || []) items.push({ label: 'Play with ' + pl.name, glyph: 'game', act: () => {
        Sound.play('launch');
        const err = Native.launchGame(it.game.id, pl.key);
        if (err) Toast.show(err);
      } });
      if (p && p.players && p.players.length > 1) items.push({ label: 'Default Emulator', glyph: 'settings', kind: 'choice',
        choices: p.players.map(pl => [pl.key, pl.name]), get: () => (Settings.get('players') || {})[p.id] || p.players[0].key,
        set: v => { const pls = Object.assign({}, Settings.get('players') || {}); pls[p.id] = v; Settings.set({ players: pls }); } });
      if (!Layout.rowsOf(it.id).length) items.push({ label: 'Add to Row', glyph: 'apps', kind: 'sub', act: () => new MenuView('Add ' + it.title + ' to…', moveRows(), { about }).show() });
      else items.push({ label: 'Remove from Row', glyph: 'power', act: () => { Layout.removeFromRows(it.id); Home.build(); } });
      if (rowItem && !from) items.push({ label: 'Move', glyph: 'quick', act: () => Home.startMove() });
    } else {
      items.push({ label: 'Open', glyph: 'apps', act: () => Actions.open(it) });
      if (it.type === 'folder') items.push({ label: 'Rescan Games', glyph: 'search', act: () => { Native.rescan(); Toast.show('Looking for games…'); } });
      if (it.type === 'folder' && Data.plats[it.plat] && (Data.plats[it.plat].players || []).length > 1) {
        const p = Data.plats[it.plat];
        items.push({ label: 'Default Emulator', glyph: 'settings', kind: 'choice', choices: p.players.map(pl => [pl.key, pl.name]),
          get: () => (Settings.get('players') || {})[p.id] || p.players[0].key,
          set: v => { const pls = Object.assign({}, Settings.get('players') || {}); pls[p.id] = v; Settings.set({ players: pls }); } });
      }
      if (rowItem && !from) items.push({ label: 'Move', glyph: 'quick', act: () => Home.startMove() });
      if (it.id !== 'sys:settings') {
        items.push({ label: 'Move to Row', glyph: 'apps', kind: 'sub', act: () => new MenuView('Move ' + it.title + ' to…', moveRows(), { about }).show() });
        if (Layout.rowsOf(it.id).length) items.push({ label: 'Remove from Row', glyph: 'power', act: () => { Layout.removeFromRows(it.id); Home.build(); } });
      }
    }
    if (inDock && it.type !== 'app') items.push({ label: 'Unpin from Dock', glyph: 'star', act: () => Actions.pin(it.id, false) });
    new MenuView(it.title, items, { about, glyph: 'apps' }).show();
  },

  startMenu() {
    const f = Home.focused();
    const row = Home.r < Home.rows.length ? Home.rows[Home.r].row : null;
    new MenuView('', [
      { label: 'Apps', glyph: 'allapps', act: () => Views.drawer() },
      { label: 'Add Apps to ' + (row ? row.name : 'a Row'), glyph: 'plus', act: () => Actions.addApps(row || Layout.L.rows[0]) },
      { label: 'New Row', glyph: 'apps', act: () => Actions.newRow() },
      { label: 'Sort ' + (row ? row.name : 'Row'), glyph: 'quick', kind: 'choice', choices: [['manual', 'My Order'], ['recent', 'Recently Used'], ['name', 'Name'], ['played', 'Most Played']],
        get: () => (row || Layout.L.rows[0]).sort, set: v => { (row || Layout.L.rows[0]).sort = v; Layout.save(); Home.build(); } },
      { label: 'Search', glyph: 'search', sub: 'X', act: () => Views.search() },
      { label: 'Edit Rows', glyph: 'apps', act: () => RowsView.open() },
      { label: 'Themes', glyph: 'themes', act: () => ThemesView.open() },
      { label: 'Quick Menu', glyph: 'quick', sub: 'R1', act: () => App.quick() },
      { label: 'Crosswave Settings', glyph: 'settings', act: () => SettingsView.open() },
    ], { isStart: true, about: f ? VM.item(f, row) : null }).show();
  },

  addApps(row, from) {
    const inRow = new Set(row.items);
    const items = Views.appItems().map(it => Object.assign({}, it, { checked: inRow.has(it.id) }));
    const picker = new GridView({ title: 'Add Apps to ' + row.name, glyphKey: row.key, items, check: true, index: true, noun: 'app',
      actions: [{ label: 'Done', key: 'Start', act: () => done() }],
      onDone: () => done() });
    const done = () => {
      const want = new Set(picker.items.filter(x => x.checked).map(x => x.id));
      // Apps checked here move into this row; unchecked ones leave it (they stay in All Apps).
      for (const id of want) if (!inRow.has(id)) Layout.moveTo(id, row.id);
      for (const id of inRow) if (id.startsWith('app:') && !want.has(id)) row.items = row.items.filter(x => x !== id);
      Layout.save();
      picker.close(true);
      Sound.play('place');
      Home.build();
      if (from && from.setItems) from.setItems(Layout.items(row));
      Toast.show(`${row.name}: ${Fmt.plural(Layout.items(row).length, 'item')}`);
    };
    picker.show();
  },

  async newRow() {
    const name = await Dialog.text('New row', '', 'Row name');
    if (!name) return;
    const id = Layout.addRow(name, 'glyph:star');
    Home.build();
    const k = Home.rows.findIndex(R => R.row.id === id);
    if (k >= 0) Home.setFocus(k, 0);
    Actions.addApps(Layout.row(id));
  },

  moveRow(r, d) {
    const rows = Layout.L.rows, i = rows.indexOf(r), j = i + d;
    if (j < 0 || j >= rows.length) return;
    rows.splice(i, 1);
    rows.splice(j, 0, r);
    Layout.save();
    Home.build();
    const k = Home.rows.findIndex(R => R.row === r);
    if (k >= 0) Home.setFocus(k, 0, false);
  },

  pin(id, on) {
    const dock = Layout.L.dock.filter(x => x !== id);
    if (on) {
      if (dock.length >= 7) { Toast.show('The dock holds 7 apps. Unpin one first.'); return; }
      dock.push(id);
    }
    Layout.L.dock = dock;
    Layout.save();
    Home.build();
  },

  hide(pkg, on) {
    const hidden = new Set(Data.hidden);
    if (on) hidden.add(pkg); else hidden.delete(pkg);
    Data.hidden = hidden;
    Settings.set({ hidden: [...hidden] });
    Home.build();
    if (on) Toast.show('Hidden. Show it again in Settings › Home › Hidden Apps.');
    UI.refreshGrids();
  },
};
