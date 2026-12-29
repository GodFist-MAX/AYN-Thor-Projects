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
  bound: false,

  init() {
    if (this.bound) return;
    this.bound = true;
    const box = $('#digivice');
    const stage = $('#stage');
    let y0 = 0, stepped = 0, active = false, moved = false;
    box.addEventListener('pointerdown', e => {
      if (!this.on) return;
      active = true;
      moved = false;
      y0 = e.clientY;
      stepped = 0;
      box.setPointerCapture(e.pointerId);
    });
    box.addEventListener('pointermove', e => {
      if (!active) return;
      const scale = (typeof Stage !== 'undefined' && Stage.scale) || 1;
      const dy = (e.clientY - y0) / scale;
      if (Math.abs(dy) > 12) moved = true;
      const want = Math.trunc(dy / 78);
      while (stepped < want) { stepped++; this.step(1); }
      while (stepped > want) { stepped--; this.step(-1); }
    });
    const end = e => {
      if (!active) return;
      active = false;
      if (moved) return;
      const orb = e.target.closest && e.target.closest('.dv-orb');
      if (!orb) return;
      this.stepTo(+orb.dataset.i);
    };
    box.addEventListener('pointerup', end);
    box.addEventListener('pointercancel', () => { active = false; });
    box.addEventListener('wheel', e => {
      if (!this.on) return;
      e.preventDefault();
      this.step(e.deltaY > 0 ? 1 : -1);
    }, { passive: false });
    stage.addEventListener('wheel', e => {
      if (!this.on || (e.target.closest && e.target.closest('#digivice'))) return;
      e.preventDefault();
      this.step(e.deltaY > 0 ? 1 : -1);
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
    if (this.on) this.draw();
    if (typeof Native.widgetFrame === 'function') Native.widgetFrame(this.dock, this.size, this.on);
  },

  /* Keep the wheel on the category XMB is showing. */
  follow() {
    if (!this.on || !XMB.cats.length) return;
    const id = (XMB.category() || {}).id;
    const i = XMB.cats.findIndex(c => c.id === id);
    if (i >= 0) this.index = i;
    this.draw();
  },

  view() {
    if (!this.on || !XMB.cats.length) return null;
    const cat = XMB.cats[this.index] || XMB.category() || {};
    return { skin: this.skin, id: cat.id || '', label: cat.label || '', note: DIGIVICE_NOTES[cat.id] || '' };
  },

  /* D-pad and stick, while a folder is not open. True when the wheel took the key. */
  key(k) {
    if (!this.on || !XMB.cats.length || XMB.stack.length) return false;
    if (k === 'up' || k === 'left') { this.step(-1); return true; }
    if (k === 'down' || k === 'right') { this.step(1); return true; }
    return false;
  },

  step(d) {
    if (!XMB.cats.length) return;
    const n = XMB.cats.length;
    const i = ((this.index + (d > 0 ? 1 : -1)) % n + n) % n;
    this.stepTo(i);
  },

  stepTo(i) {
    const cat = XMB.cats[i];
    if (!cat) return;
    this.index = i;
    this.draw();
    XMB.showCategory(cat.id);
  },

  /* A point on the disc. Angle 0 is screen-right before the tilt; π/2 is the near lip. */
  project(angle, radius) {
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
    const frac = this.size === 'compact' ? 0.32 : 0.45;
    const w = box.clientWidth || Math.round(1920 * frac);
    this.cx = w * 0.5;
    this.cy = this.size === 'compact' ? 250 : 300;
    this.R = w * (this.size === 'compact' ? 0.40 : 0.36);
    const svg = $('.dv-ring', box);
    svg.setAttribute('viewBox', `0 0 ${w} 1080`);
    svg.style.width = w + 'px';
    svg.style.height = '1080px';
    svg.innerHTML = this.ringMarkup();
    const orbs = $('.dv-orbs', box);
    const key = cats.map(c => c.id).join('|');
    if (orbs.dataset.key !== key) {
      orbs.dataset.key = key;
      orbs.innerHTML = cats.map((c, i) => `<div class="dv-orb" data-i="${i}">${glyph(c.glyph)}</div>`).join('');
    }
    const n = cats.length;
    const step = Math.PI * 2 / n;
    const near = this.nearAngle();
    let low = 0;
    [...orbs.children].forEach((e, i) => {
      const ang = near - (i - this.index) * step;
      const p = this.project(ang, this.R);
      const depth = Math.max(0, Math.min(1, (p.z + this.R) / (this.R * 2)));
      const nearness = 1 - depth;
      const sel = i === this.index;
      const persp = Math.max(0.78, Math.min(1.18, p.s));
      const scale = (sel ? 1.28 : 0.86) * (0.62 + nearness * 0.5) * persp;
      e.style.left = p.x + 'px';
      e.style.top = p.y + 'px';
      e.style.transform = `translate(-50%, -50%) scale(${scale.toFixed(3)})`;
      e.style.opacity = String(sel ? 1 : 0.42 + nearness * 0.5);
      e.style.zIndex = String(Math.round(200 - p.z));
      e.classList.toggle('sel', sel);
      e.dataset.z = String(Math.round(p.z));
      const foot = p.y + 54 * scale;
      if (foot > low) low = foot;
    });
    const cat = cats[this.index] || cats[0];
    const title = cat.label || '';
    $('.dv-a', box).textContent = title.slice(0, 1);
    $('.dv-b', box).textContent = title.slice(1);
    const it = XMB.current();
    $('.dv-item', box).textContent = it ? it.label : '';
    $('.dv-note', box).textContent = DIGIVICE_NOTES[cat.id] || '';
    $('.dv-readout', box).style.top = Math.min(860, Math.round(low + 16)) + 'px';
    box.dataset.cat = cat.id || '';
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

  ringMarkup() {
    const amber = this.skin !== 'sleuth';
    const hot = amber ? 'rgba(255,176,32,0.96)' : 'rgba(70,200,255,0.96)';
    const hotSoft = amber ? 'rgba(255,150,20,0.55)' : 'rgba(40,160,255,0.5)';
    const line = amber ? 'rgba(255,196,70,0.9)' : 'rgba(150,225,255,0.9)';
    const lineDim = amber ? 'rgba(255,196,70,0.45)' : 'rgba(150,225,255,0.4)';
    const R = this.R;
    const loop = this.arc(R, 0, Math.PI * 2, 72) + 'Z';
    const outer = this.arc(R * 1.16, 0, Math.PI * 2, 72) + 'Z';
    const near = this.nearAngle();
    const swoosh = this.arc(R, near + 0.15, near + 2.15, 28);
    const hub = [0.16, 0.28, 0.40].map(k => this.arc(R * k, 0, Math.PI * 2, 40) + 'Z');
    const node = this.project(near + 1.15, R * 1.16);
    const hubDot = this.project(0, 0);
    return ''
      + `<path d="${outer}" fill="none" stroke="${lineDim}" stroke-width="2"/>`
      + `<circle cx="${node.x.toFixed(1)}" cy="${node.y.toFixed(1)}" r="6" fill="${hot}"/>`
      + `<path d="${swoosh}" fill="none" stroke="${hotSoft}" stroke-width="34" stroke-linecap="round"/>`
      + `<path d="${swoosh}" fill="none" stroke="${hot}" stroke-width="14" stroke-linecap="round"/>`
      + `<path d="${loop}" fill="none" stroke="${line}" stroke-width="3"/>`
      + `<path d="${hub[2]}" fill="none" stroke="${hot}" stroke-width="5"/>`
      + `<path d="${hub[1]}" fill="none" stroke="rgba(255,255,255,0.92)" stroke-width="2.5"/>`
      + `<path d="${hub[0]}" fill="none" stroke="rgba(255,255,255,0.9)" stroke-width="2"/>`
      + `<circle cx="${hubDot.x.toFixed(1)}" cy="${hubDot.y.toFixed(1)}" r="4" fill="rgba(255,255,255,0.9)"/>`;
  },
};
