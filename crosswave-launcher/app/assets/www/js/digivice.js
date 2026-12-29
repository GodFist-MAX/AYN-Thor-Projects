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

  draw() {
    if (!this.on || !XMB.cats.length) return;
    const box = $('#digivice');
    const cats = XMB.cats;
    const frac = this.size === 'compact' ? 0.32 : 0.45;
    const w = box.clientWidth || Math.round(1920 * frac);
    const h = 1080;
    const cx = w / 2;
    const cy = 455;
    const R = this.size === 'compact' ? 176 : 248;
    const focus = this.dock === 'right' ? Math.PI : 0;
    this.ring(box, w, h, cx, cy, R, focus);
    const orbs = $('.dv-orbs', box);
    const key = cats.map(c => c.id).join('|');
    if (orbs.dataset.key !== key) {
      orbs.dataset.key = key;
      orbs.innerHTML = cats.map((c, i) => `<div class="dv-orb" data-i="${i}">${glyph(c.glyph)}</div>`).join('');
    }
    const n = cats.length;
    [...orbs.children].forEach((e, i) => {
      const ang = focus + (i - this.index) * (Math.PI * 2 / n);
      e.style.left = (cx + Math.cos(ang) * R) + 'px';
      e.style.top = (cy + Math.sin(ang) * R) + 'px';
      e.classList.toggle('sel', i === this.index);
    });
    const cat = cats[this.index] || cats[0];
    const title = cat.label || '';
    $('.dv-a', box).textContent = title.slice(0, 1);
    $('.dv-b', box).textContent = title.slice(1);
    const it = XMB.current();
    $('.dv-item', box).textContent = it ? it.label : '';
    $('.dv-note', box).textContent = DIGIVICE_NOTES[cat.id] || '';
    box.dataset.cat = cat.id || '';
  },

  ring(box, w, h, cx, cy, R, focus) {
    const svg = $('.dv-ring', box);
    svg.setAttribute('viewBox', `0 0 ${w} ${h}`);
    svg.style.width = w + 'px';
    svg.style.height = h + 'px';
    const pt = (r, a) => [cx + Math.cos(a) * r, cy + Math.sin(a) * r];
    const arc = (r, a0, a1, sw, color, large) => {
      const s = pt(r, a0), e = pt(r, a1);
      return `<path d="M ${s[0].toFixed(1)} ${s[1].toFixed(1)} A ${r} ${r} 0 ${large} 1 ${e[0].toFixed(1)} ${e[1].toFixed(1)}" fill="none" stroke="${color}" stroke-width="${sw}" stroke-linecap="round"/>`;
    };
    if (this.skin === 'sleuth') {
      let ticks = '';
      for (let i = 0; i < 48; i++) {
        const a = (i / 48) * Math.PI * 2;
        const inner = R + (i % 4 === 0 ? -16 : -7);
        const outer = R + 8;
        const p0 = pt(inner, a), p1 = pt(outer, a);
        ticks += `<line x1="${p0[0].toFixed(1)}" y1="${p0[1].toFixed(1)}" x2="${p1[0].toFixed(1)}" y2="${p1[1].toFixed(1)}" stroke="rgba(170,230,255,${i % 4 === 0 ? 0.7 : 0.35})" stroke-width="${i % 4 === 0 ? 2 : 1}"/>`;
      }
      svg.innerHTML =
        `<circle cx="${cx}" cy="${cy}" r="${(R * 0.58).toFixed(1)}" fill="rgba(6,20,44,0.5)" stroke="rgba(140,220,255,0.9)" stroke-width="3"/>` +
        `<circle cx="${cx}" cy="${cy}" r="${R}" fill="none" stroke="rgba(60,185,255,0.95)" stroke-width="11"/>` +
        `<circle cx="${cx}" cy="${cy}" r="${R + 20}" fill="none" stroke="rgba(190,245,255,0.38)" stroke-width="2"/>` +
        ticks +
        arc(R, focus - 0.42, focus + 0.42, 16, 'rgba(230,250,255,0.95)', 0);
    } else {
      const a0 = focus + 0.78;
      const a1 = focus + Math.PI * 2 - 0.78;
      svg.innerHTML = arc(R, a0, a1, 30, 'rgba(255,160,30,0.28)', 1) + arc(R, a0, a1, 11, 'rgba(255,196,70,0.96)', 1) + arc(R - 18, a0, a1, 2, 'rgba(255,236,190,0.75)', 1);
    }
  },
};
