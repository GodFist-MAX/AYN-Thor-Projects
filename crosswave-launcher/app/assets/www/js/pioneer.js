'use strict';
/* An .lkd live background. On the Thor a GL surface behind the WebView draws it, so the XMB,
   the Digivice wheel (when that layout is in the page), widgets, scrolling and touch never
   reach it. This canvas is the same picture, without the glow on small clips, for the desktop
   preview, where there is no GL surface: it sits under the menu and ignores the pointer. */

const Pioneer = {
  on: false,
  frames: [],
  w: 0,
  h: 0,
  index: -1,
  playing: false,
  started: 0,
  elapsed: 0,
  raf: 0,
  lastDraw: 0,
  speed: 1,
  dim: 1,
  crop: false,

  async apply(s) {
    const id = s && s.pioneerAnim && s.pioneerAnim !== 'off' ? s.pioneerAnim : '';
    this.speed = Number(s && s.pioneerSpeed) || 1;
    this.dim = s && s.pioneerDim != null && s.pioneerDim !== '' ? Number(s.pioneerDim) : 1;
    this.crop = !!s && s.pioneerScale === 'crop';
    this.on = !!id;
    const html = document.documentElement, was = html.classList.contains('pioneer');
    html.classList.toggle('pioneer', this.on);
    // Icons are drawn when items are made, and the ones over a live background are others (Theme.orb).
    if (was !== this.on && XMB.cats.length) XMB.setCategories(Model.build());
    let native = false;
    const bridge = window.Native;
    if (bridge && bridge.lkd) {
      try { native = bridge.lkd(id) === true; } catch (e) { native = false; }
    }
    if (this.on) {
      try { NativeWall.set(''); } catch (e) { /* preview has no wall bridge */ }
      if (typeof Bg !== 'undefined' && Bg.suppressForLive) Bg.suppressForLive();
    }
    if (!this.on || native) {
      this.stop();
      return;
    }
    const hold = document.getElementById('pioneer-cv');
    if (hold) {
      const ctx = hold.getContext('2d');
      ctx.fillStyle = '#06242c';
      ctx.fillRect(0, 0, hold.width, hold.height);
    }
    const token = ++this.token;
    try {
      const url = id === 'preview' ? '/lkd/preview.lkd' : '/lkd/file?name=' + encodeURIComponent(id);
      const res = await fetch(url, { cache: 'no-store' });
      if (!res.ok) throw new Error('missing ' + id);
      const decoded = await decodeLkd(new Uint8Array(await res.arrayBuffer()));
      if (token !== this.token || !this.on) return;
      this.frames = decoded.frames;
      this.w = decoded.width;
      this.h = decoded.height;
      this.index = -1;
      this.elapsed = 0;
      this.started = performance.now();
      this.playing = !(window.CB && CB.paused) && !document.hidden;
      this.loop();
    } catch (e) {
      Api.log('lkd: ' + (e && e.message ? e.message : e));
    }
  },

  pause() {
    if (!this.playing) return;
    this.playing = false;
    this.elapsed += performance.now() - this.started;
    clearTimeout(this.timer);
  },

  resume() {
    if (!this.on || !this.frames.length || this.playing) return;
    this.started = performance.now();
    this.playing = true;
    this.loop();
  },

  stop() {
    this.playing = false;
    this.frames = [];
    this.token = (this.token || 0) + 1;
    clearTimeout(this.timer);
  },

  loop() {
    clearTimeout(this.timer);
    if (this.frames.length <= 1) {
      if (this.frames.length === 1) {
        this.index = 0;
        this.paint(0);
      }
      this.playing = false;
      return;
    }
    const speed = this.speed < 0.25 ? 0.25 : Math.min(4, this.speed);
    const step = 60 / speed;
    const cap = 1000 / (Perf.fps === 30 ? 30 : 60);
    const delay = Math.max(step, cap);
    const tick = () => {
      if (!this.playing || !this.on) return;
      const ms = this.elapsed + (performance.now() - this.started);
      const i = Math.floor(ms / step) % this.frames.length;
      if (i !== this.index) {
        this.index = i;
        this.paint(i);
      }
      this.timer = setTimeout(tick, delay);
    };
    this.timer = setTimeout(tick, delay);
  },

  paint(i) {
    const cv = document.getElementById('pioneer-cv');
    const img = this.frames[i];
    if (!cv || !img) return;
    const ctx = cv.getContext('2d');
    // Always edge to edge: all of the clip, or with Crop/zoom the middle of it that has the screen's shape.
    const wider = (this.w / this.h) / (cv.width / cv.height);
    const sw = this.crop && wider > 1 ? this.w / wider : this.w;
    const sh = this.crop && wider < 1 ? this.h * wider : this.h;
    ctx.clearRect(0, 0, cv.width, cv.height);
    ctx.save();
    ctx.globalAlpha = this.dim < 0.15 ? 0.15 : Math.min(1, this.dim);
    ctx.drawImage(img, (this.w - sw) / 2, (this.h - sh) / 2, sw, sh, 0, 0, cv.width, cv.height);
    ctx.restore();
  },
};
Pioneer.token = 0;

async function decodeLkd(bytes) {
  if (bytes.length < 20 || bytes[0] !== 0x7a || bytes[1] !== 0x4c || bytes[2] !== 0x4b || bytes[3] !== 0x44) {
    throw new Error('not an .lkd file');
  }
  const count = bytes[16] | (bytes[17] << 8) | (bytes[18] << 16) | (bytes[19] << 24);
  if (count < 1) throw new Error('no frames');
  const ds = new DecompressionStream('gzip');
  const tar = new Uint8Array(await new Response(new Blob([bytes.subarray(20)]).stream().pipeThrough(ds)).arrayBuffer());
  let field = '';
  for (let i = 124; i < 136 && tar[i] > 32; i++) field += String.fromCharCode(tar[i]);
  const size = parseInt(field, 8);
  const bmp = tar.subarray(512, 512 + size);
  if (bmp[0] !== 0x42 || bmp[1] !== 0x4d) throw new Error('not a BMP');
  const view = new DataView(bmp.buffer, bmp.byteOffset, bmp.byteLength);
  const pixOff = view.getUint32(10, true);
  const width = view.getInt32(18, true);
  const heightSigned = view.getInt32(22, true);
  const bottomUp = heightSigned > 0;
  const height = Math.abs(heightSigned);
  const bpp = view.getUint16(28, true);
  if (bpp !== 24 || width < 1 || height < 1 || height % count !== 0) throw new Error('bad picture');
  const frameH = height / count;
  const stride = (width * 3 + 3) & ~3;
  const frames = [];
  const scratch = document.createElement('canvas');
  scratch.width = width;
  scratch.height = frameH;
  const sctx = scratch.getContext('2d');
  for (let f = 0; f < count; f++) {
    const image = sctx.createImageData(width, frameH);
    const px = image.data;
    for (let y = 0; y < frameH; y++) {
      const fileRow = bottomUp ? height - 1 - (f * frameH + y) : f * frameH + y;
      let src = pixOff + fileRow * stride;
      let dst = y * width * 4;
      for (let x = 0; x < width; x++) {
        px[dst] = bmp[src + 2];
        px[dst + 1] = bmp[src + 1];
        px[dst + 2] = bmp[src];
        px[dst + 3] = 255;
        src += 3;
        dst += 4;
      }
    }
    sctx.putImageData(image, 0, 0);
    const snap = document.createElement('canvas');
    snap.width = width;
    snap.height = frameH;
    snap.getContext('2d').drawImage(scratch, 0, 0);
    frames.push(snap);
  }
  return { width, height: frameH, frames };
}

document.addEventListener('visibilitychange', () => {
  if (document.hidden) Pioneer.pause();
  else Pioneer.resume();
});
