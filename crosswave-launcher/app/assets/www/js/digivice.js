'use strict';
/* Digivice layout: a circular category wheel on one side of the top screen.
   The other side is left open for Android widgets (WidgetBoard). Choosing a
   category still goes through XMB, so the bottom screen follows it. */

const DIGIVICE_NOTES = {
  game: 'Games on the Thor, and the emulators that run them.',
  videotv: 'TV apps and the videos on this device, together.',
  apps: 'Every app, with the ones you pin at the top.',
  settings: 'Theme, screens, sound and the system.',
  music: 'Songs, albums and what is playing.',
  photo: 'Photos, albums and screenshots.',
};

const Digivice = {
  on: false,
  skin: 'stranger',
  dock: 'left',
  size: 'standard',
  index: 0,
  /* Continuous position on the ring, in category steps. goal is where it is easing. */
  spin: 0,
  goal: 0,
  shown: -1,
  placed: false,
  dragging: false,
  /* The ring is on its way to a category that the menu already shows, so what passes the front isn't chosen. */
  led: false,
  trail: 0,
  raf: 0,
  bound: false,
  /* Down or A opens the category's items beside the ring. Up or B leaves them. */
  browsing: false,

  init() {
    if (this.bound) return;
    this.bound = true;
    const box = $('#digivice');
    const stage = $('#stage');
    let x0 = 0, y0 = 0, spin0 = 0, moved = false, active = false;
    const samples = [];
    const turn = dir => {
      if (!this.on || !XMB.cats.length || this.browsing || XMB.stack.length) return;
      this.nudge(dir);
    };
    const widget = $('#dv-widget'), pin = $('#dv-pin');
    if (widget) widget.addEventListener('click', () => Native.pickWidget());
    if (pin) pin.addEventListener('click', () => Native.pinApp());
    // The widgets move over by the width the list really has, which a theme's font can still change once it has loaded.
    const list = $('#dv-list');
    if (list && typeof Native.widgetList === 'function') new ResizeObserver(() => Native.widgetList(list.offsetWidth)).observe(list);
    // XMB.initTouch leaves every touch to the wheel, so the rows take their own taps. A drag scrolls the list instead.
    if (list) list.addEventListener('click', e => {
      const row = e.target.closest('.dv-row');
      if (!row || Overlay.top()) return;
      Bg.poke();
      XMB.tap([...list.querySelectorAll('.dv-row')].indexOf(row));
    });
    box.addEventListener('pointerdown', e => {
      if (!this.on || this.browsing || XMB.stack.length) return;
      active = true;
      moved = false;
      x0 = e.clientX;
      y0 = e.clientY;
      spin0 = this.spin;
      samples.length = 0;
      samples.push({ t: performance.now(), s: this.spin });
      this.dragging = true;
      box.setPointerCapture(e.pointerId);
    });
    box.addEventListener('pointermove', e => {
      if (!active) return;
      const scale = (typeof Stage !== 'undefined' && Stage.scale) || 1;
      const dx = (e.clientX - x0) / scale;
      const dy = (e.clientY - y0) / scale;
      if (Math.hypot(dx, dy) > 8) moved = true;
      const along = this.along(dx, dy);
      this.spin = spin0 + along / this.stepPixels();
      this.goal = this.spin;
      this.led = false;
      this.trail = 0;
      samples.push({ t: performance.now(), s: this.spin });
      if (samples.length > 8) samples.shift();
      this.publish();
      this.draw();
    });
    const end = e => {
      if (!active) return;
      active = false;
      this.dragging = false;
      if (!moved) {
        const orb = e.target.closest && e.target.closest('.dv-orb');
        if (orb) this.seek(+orb.dataset.i);
        else this.settle(0);
        return;
      }
      const now = performance.now();
      const recent = samples.filter(s => now - s.t < 100);
      const a = recent[0], b = recent[recent.length - 1];
      let v = 0;
      if (a && b && b.t - a.t > 16) v = (b.s - a.s) / ((b.t - a.t) / 1000);
      const flick = Math.abs(v) > 1.2 ? Math.max(-3, Math.min(3, v * 0.18)) : 0;
      this.settle(flick);
    };
    box.addEventListener('pointerup', end);
    box.addEventListener('pointercancel', () => {
      if (!active) return;
      active = false;
      this.dragging = false;
      this.settle(0);
    });
    box.addEventListener('wheel', e => {
      e.preventDefault();
      turn(e.deltaY > 0 ? 1 : -1);
    }, { passive: false });
    stage.addEventListener('wheel', e => {
      if (!this.on || (e.target.closest && e.target.closest('#digivice'))) return;
      e.preventDefault();
      turn(e.deltaY > 0 ? 1 : -1);
    }, { passive: false });
  },

  apply(s) {
    s = s || {};
    this.on = s.topLayout === 'digivice';
    this.skin = s.digiviceSkin === 'sleuth' ? 'sleuth' : 'stranger';
    this.dock = s.digiviceDock === 'right' ? 'right' : 'left';
    this.size = s.digiviceSize === 'compact' ? 'compact' : 'standard';
    const st = $('#stage');
    st.classList.toggle('digivice', this.on);
    st.classList.toggle('skin-stranger', this.on && this.skin === 'stranger');
    st.classList.toggle('skin-sleuth', this.on && this.skin === 'sleuth');
    st.classList.toggle('dock-left', this.dock !== 'right');
    st.classList.toggle('dock-right', this.dock === 'right');
    st.classList.toggle('size-compact', this.size === 'compact');
    st.classList.toggle('size-standard', this.size !== 'compact');
    if (!this.on) this.leave();
    if (this.on) this.draw();
    if (typeof Native.widgetFrame === 'function') Native.widgetFrame(this.dock, this.size, this.on, this.skin);
  },

  /* Keep the wheel on the category XMB is showing, without snapping a turn already in motion. A turn that a push started
     carries on, unless the menu was sent to a category after it (sent). */
  follow(sent) {
    if (!this.on || !XMB.cats.length) return;
    const id = (XMB.category() || {}).id;
    const i = XMB.cats.findIndex(c => c.id === id);
    if (i < 0 || this.publishing) return;
    if (!this.placed) {
      this.spin = this.goal = i;
      this.shown = i;
      this.index = i;
      this.placed = true;
      this.draw();
      return;
    }
    if (!sent && !this.led && this.mod(Math.round(this.spin)) === i) {
      this.draw();
      return;
    }
    if (this.mod(Math.round(this.goal)) === i) this.draw();
    else this.seek(i);
    this.led = true;
  },

  view() {
    if (!this.on || !XMB.cats.length) return null;
    const cat = XMB.category() || {};
    return { skin: this.skin, id: cat.id || '', label: cat.label || '', note: DIGIVICE_NOTES[cat.id] || '' };
  },

  /* Left and right rotate the ring. Down and A open its items. Up and B leave them.
     Stick Y never arrives here: the native side only turns stick X into left or right. */
  key(k) {
    if (!this.on || !XMB.cats.length) return false;
    if (this.browsing) {
      if (k === 'up') {
        if (XMB.index() <= 0) this.backOut();
        else XMB.key('up');
        return true;
      }
      if (k === 'down') { XMB.key('down'); return true; }
      if (k === 'ok') { XMB.key('ok'); return true; }
      if (k === 'back') { this.backOut(); return true; }
      if (k === 'left' || k === 'right') return true;
      return false;
    }
    if (k === 'right') { this.nudge(1); return true; }
    if (k === 'left') { this.nudge(-1); return true; }
    if (k === 'down' || k === 'ok') { this.enter(); return true; }
    if (k === 'up' || k === 'back') return true;
    return false;
  },

  enter() {
    if (!this.on || this.browsing) return;
    this.browsing = true;
    this.renderList();
  },

  leave() {
    if (!this.browsing) return;
    this.browsing = false;
    this.renderList();
  },

  backOut() {
    XMB.giveUp();
    if (XMB.stack.length) {
      XMB.back();
      return;
    }
    this.leave();
  },

  renderList() {
    const box = $('#dv-list');
    const stage = $('#stage');
    const on = this.on && this.browsing;
    if (stage) stage.classList.toggle('browsing', on);
    if (!box) return;
    if (!on) {
      if (this.near) this.near.disconnect();
      box.innerHTML = this.listed = '';
      return;
    }
    // One whole column of widgets always keeps its place beside the list. A name longer than that leaves room for wraps.
    const room = typeof Native.listRoom === 'function' && Native.listRoom();
    box.style.maxWidth = room ? room + 'px' : '';
    const items = XMB.list();
    const si = XMB.index();
    const title = XMB.stack.length
      ? (XMB.stack[XMB.stack.length - 1].folder.label || '')
      : ((XMB.category() || {}).label || '');
    // Moving the selection only marks another row, so the pictures aren't loaded and drawn again on every press.
    const listed = JSON.stringify([title, Theme.stamp, Theme.orbs, Theme.flat, items.map(it => [it.label, it.icon])]);
    if (listed !== this.listed) {
      this.listed = listed;
      this.fillList(box, title, items);
    }
    const rows = box.querySelectorAll('.dv-row');
    // The value of a setting, which can change while its row stays.
    items.forEach((it, i) => {
      const v = rows[i].querySelector('.dv-row-v'), now = it.sub || '';
      if (v && v.textContent !== now) v.textContent = now;
    });
    const was = box.querySelector('.dv-row.sel'), sel = rows[si];
    if (was && was !== sel) was.classList.remove('sel');
    if (!sel) return;
    sel.classList.add('sel');
    // Clear of the plate's edge, and back to the list's name on the first row.
    const edge = 14;
    const top = si ? sel.offsetTop - edge : 0, bottom = sel.offsetTop + sel.offsetHeight + edge;
    if (top < box.scrollTop) box.scrollTop = top;
    else if (bottom > box.scrollTop + box.clientHeight) box.scrollTop = bottom - box.clientHeight;
  },

  /* A row gets the picture the XMB shows for its item, but only once it is near the part on screen: a list can hold
     every song on the device. */
  fillList(box, title, items) {
    if (this.near) this.near.disconnect();
    box.classList.toggle('wide', items.some(it => it.icon && !it.icon.glyph && it.icon.shape === 'wide'));
    box.innerHTML = `<div class="dv-list-title">${esc(title)}</div>` + items.map(it =>
      `<div class="dv-row"><span class="dv-row-ic"><span class="ic"></span></span>` +
      `<span class="dv-row-b"><span class="dv-row-t">${esc(it.label || '')}</span>${it.kind === 'setting' || it.value ? '<span class="dv-row-v"></span>' : ''}</span></div>`).join('');
    const icons = new Map([...box.querySelectorAll('.ic')].map((ic, i) => [ic, items[i].icon]));
    this.near = new IntersectionObserver((seen, near) => {
      for (const { target, isIntersecting } of seen) {
        if (!isIntersecting) continue;
        near.unobserve(target);
        XMB.fillIcon(target, icons.get(target));
      }
    }, { root: box, rootMargin: '400px 0px' });
    for (const ic of icons.keys()) this.near.observe(ic);
  },

  /* +1 moves the orbs toward the right of the screen. */
  nudge(dir) {
    if (!XMB.cats.length) return;
    this.goal += dir * this.inputSign();
    this.led = false;
    this.ensureLoop();
  },

  step(d) { this.nudge(d > 0 ? 1 : -1); },

  /* Ease the chosen category into the front slot, the short way, without a jump. */
  stepTo(i) { this.seek(i); },

  seek(i) {
    const n = XMB.cats.length;
    if (!n) return;
    const base = Math.round(this.spin);
    let delta = this.mod(i - this.mod(base));
    if (delta > n / 2) delta -= n;
    this.goal = base + delta;
    this.led = false;
    this.ensureLoop();
  },

  settle(extra) {
    this.goal = Math.round(this.spin + extra);
    this.led = false;
    this.ensureLoop();
  },

  mod(i) {
    const n = XMB.cats.length || 1;
    return ((i % n) + n) % n;
  },

  /* Screen direction the front orb moves when spin increases. */
  tangent() {
    const a = this.nearAngle();
    const r = this.R || 200;
    const p0 = this.project(a, r);
    const p1 = this.project(a + 0.12, r);
    return { x: p1.x - p0.x, y: p1.y - p0.y };
  },

  inputSign() {
    const t = this.tangent();
    return (Math.abs(t.x) >= Math.abs(t.y) ? t.x : t.y) >= 0 ? 1 : -1;
  },

  along(dx, dy) {
    const t = this.tangent();
    const len = Math.hypot(t.x, t.y) || 1;
    return (dx * t.x + dy * t.y) / len;
  },

  stepPixels() {
    const n = XMB.cats.length || 6;
    const step = Math.PI * 2 / n;
    const a = this.nearAngle();
    const r = this.R || 200;
    const p0 = this.project(a, r);
    const p1 = this.project(a + step, r);
    return Math.max(56, Math.hypot(p1.x - p0.x, p1.y - p0.y));
  },

  ensureLoop() {
    if (this.raf) return;
    this.raf = requestAnimationFrame(ts => this.tick(ts));
  },

  tick(ts) {
    this.raf = 0;
    if (!this.lastTick) this.lastTick = ts;
    const dt = Math.min(0.05, (ts - this.lastTick) / 1000);
    this.lastTick = ts;
    if (!this.dragging) {
      const diff = this.goal - this.spin;
      const k = 1 - Math.exp(-dt * 11);
      this.spin += diff * k;
      this.trail = diff;
      if (Math.abs(diff) < 0.003) {
        this.spin = this.goal;
        this.trail = 0;
        this.lastTick = 0;
      }
    }
    this.publish();
    this.draw();
    if (this.dragging || Math.abs(this.goal - this.spin) > 0.003) this.ensureLoop();
    else this.lastTick = 0;
  },

  /* Tell the menu, and the bottom screen, once a new orb owns the front slot. */
  publish() {
    const n = XMB.cats.length;
    if (!n) return;
    const i = this.mod(Math.round(this.spin)), moved = i !== this.shown;
    this.shown = i;
    this.index = i;
    const id = XMB.cats[i].id;
    if ((XMB.category() || {}).id === id) return;
    if (this.led) {
      if (moved) Sound.play('cat');
      return;
    }
    // At rest too: a push right after a tab was tapped can stop the ring before it got to that tab's category.
    if (!moved && this.spin !== this.goal) return;
    this.publishing = true;
    XMB.showCategory(id);
    this.publishing = false;
  },

  /* A point on the disc. Angle 0 is screen-right before the tilt; π/2 is the near lip. */
  project(angle, radius) {
    if (this.cx == null) { this.cx = 400; this.cy = 300; }
    const tilt = 62 * Math.PI / 180;
    const roll = (this.dock === 'right' ? -13 : 13) * Math.PI / 180;
    const x = Math.cos(angle) * radius;
    const y = Math.sin(angle) * radius;
    const yT = y * Math.cos(tilt);
    const z = -y * Math.sin(tilt);
    const xr = x * Math.cos(roll) - yT * Math.sin(roll);
    const yr = x * Math.sin(roll) + yT * Math.cos(roll);
    const focal = 760;
    const s = focal / (focal + z);
    return { x: this.cx + xr * s, y: this.cy + yr * s, z, s };
  },

  /* The front of the disc, lower on the screen and toward the outer side. */
  nearAngle() { return Math.PI / 2; },

  draw() {
    if (!this.on || !XMB.cats.length) return;
    const box = $('#digivice');
    const cats = XMB.cats;
    const compact = this.size === 'compact';
    const w = box.clientWidth || Math.round(1920 * (compact ? 0.32 : 0.45));
    // The disc leans outward, so it sits inward of the middle: that leaves 28 px between its rim and the screen's edge.
    this.cx = w * 0.5 + (compact ? 22 : 24) * (this.dock === 'right' ? -1 : 1);
    this.cy = compact ? 250 : 300;
    this.R = w * (compact ? 0.38 : 0.36);
    this.dial(box, w);
    this.comet(box, w);
    const orbs = $('.dv-orbs', box);
    const key = [Theme.flat, ...cats.map(c => c.id)].join('|');
    if (orbs.dataset.key !== key) {
      orbs.dataset.key = key;
      orbs.innerHTML = cats.map((c, i) => `<div class="dv-orb" data-i="${i}">${glyph(c.glyph)}</div>`).join('');
    }
    const n = cats.length;
    const step = Math.PI * 2 / n;
    const near = this.nearAngle();
    [...orbs.children].forEach((e, i) => {
      const ang = near - (i - this.spin) * step;
      const p = this.project(ang, this.R);
      const depth = Math.max(0, Math.min(1, (p.z + this.R) / (this.R * 2)));
      const nearness = 1 - depth;
      const sel = i === this.mod(Math.round(this.spin));
      const persp = Math.max(0.78, Math.min(1.18, p.s));
      // Perspective alone sizes the others: shrinking or fading the far ones as well made them too small to read.
      const scale = (sel ? 1.28 * (0.62 + nearness * 0.5) : 0.86) * persp;
      e.style.left = p.x + 'px';
      e.style.top = p.y + 'px';
      e.style.transform = `translate(-50%, -50%) scale(${scale.toFixed(3)})`;
      // Always above the ring's lines, which would otherwise run across the far icons.
      e.style.zIndex = String(Math.round(500 - p.z));
      e.classList.toggle('sel', sel);
      e.dataset.z = String(Math.round(p.z));
    });
    const cat = cats[this.index] || cats[0];
    this.label(box, cat);
    box.dataset.cat = cat.id || '';
  },

  /* The words under the ring. Written only when they change, so a turn doesn't lay them out again each frame. */
  label(box, cat) {
    const it = cat === XMB.category() ? XMB.current() : cat.items[XMB.sel[cat.id] || 0];
    const title = cat.label || '', item = it ? it.label : '', note = DIGIVICE_NOTES[cat.id] || '';
    const said = [title, item, note].join('\n');
    if (said === this.said) return;
    this.said = said;
    $('.dv-a', box).textContent = title.slice(0, 1);
    $('.dv-b', box).textContent = title.slice(1);
    $('.dv-item', box).textContent = item;
    $('.dv-note', box).textContent = note;
  },

  /* Polyline of the tilted disc between two angles. */
  arc(radius, a0, a1, steps) {
    let d = '';
    for (let i = 0; i <= steps; i++) {
      const p = this.project(a0 + (a1 - a0) * (i / steps), radius);
      d += (i ? 'L' : 'M') + p.x.toFixed(1) + ' ' + p.y.toFixed(1);
    }
    return d;
  },

  tint() {
    const amber = this.skin !== 'sleuth';
    return {
      hot: amber ? 'rgba(255,176,32,0.96)' : 'rgba(70,200,255,0.96)',
      hotSoft: amber ? 'rgba(255,150,20,0.55)' : 'rgba(40,160,255,0.5)',
      line: amber ? 'rgba(255,196,70,0.9)' : 'rgba(150,225,255,0.9)',
      lineDim: amber ? 'rgba(255,196,70,0.62)' : 'rgba(150,225,255,0.58)',
    };
  },

  /* The dark glass the ring lies on, with the lines that never move. It has a layer of its own and is drawn once for
     each dock, size and look: while the ring turns, only the comet and the orbs are painted. */
  dial(box, w) {
    const svg = $('.dv-dial', box);
    const key = [w, this.dock, this.skin].join();
    if (svg.dataset.key === key) return;
    svg.dataset.key = key;
    svg.setAttribute('viewBox', `0 0 ${w} 1080`);
    const c = this.tint();
    const R = this.R;
    const full = (k, steps) => this.arc(R * k, 0, Math.PI * 2, steps) + 'Z';
    const node = this.project(this.nearAngle() + 1.15, R * 1.16);
    const hub = this.project(0, 0);
    svg.innerHTML = ''
      + `<path class="glass" d="${full(1.2, 96)}"/>`
      + `<path d="${full(1.16, 72)}" fill="none" stroke="${c.lineDim}" stroke-width="2"/>`
      + `<circle cx="${node.x.toFixed(1)}" cy="${node.y.toFixed(1)}" r="6" fill="${c.hot}"/>`
      + `<path d="${full(1, 72)}" fill="none" stroke="${c.line}" stroke-width="3"/>`
      + `<path d="${full(0.40, 40)}" fill="none" stroke="${c.hot}" stroke-width="5"/>`
      + `<path d="${full(0.28, 40)}" fill="none" stroke="rgba(255,255,255,0.92)" stroke-width="2.5"/>`
      + `<path d="${full(0.16, 40)}" fill="none" stroke="rgba(255,255,255,0.9)" stroke-width="2"/>`
      + `<circle cx="${hub.x.toFixed(1)}" cy="${hub.y.toFixed(1)}" r="4" fill="rgba(255,255,255,0.9)"/>`;
  },

  /* The bright sweep behind the front orb. It leans with the turn, so this is the part of the ring drawn each frame. */
  comet(box, w) {
    const svg = $('.dv-ring', box);
    const key = w + this.skin;
    if (svg.dataset.key !== key) {
      svg.dataset.key = key;
      svg.setAttribute('viewBox', `0 0 ${w} 1080`);
      const c = this.tint();
      svg.innerHTML = [[c.hotSoft, 34], [c.hot, 14], [c.line, 3]].map(([color, width]) =>
        `<path fill="none" stroke="${color}" stroke-width="${width}" stroke-linecap="round"/>`).join('');
    }
    const near = this.nearAngle();
    const lead = Math.max(-0.85, Math.min(0.85, this.trail || 0));
    const d = this.arc(this.R, near + 0.12 - lead * 0.45, near + 2.05 - lead * 0.2, 28);
    for (const path of svg.children) path.setAttribute('d', d);
  },
};
