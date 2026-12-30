'use strict';
/* The lyrics of the song that Crosswave plays. It's the same view in every place that shows them: on the bottom screen,
   with one screen beside the player (MusicOv), and beside YouTube's player (lyrics.html). Lyrics.java says which place
   that is at the moment, and answers under /api/lyrics. */

const Lyrics = window.Lyrics = {
  /* After a scroll by hand, the lines wait this long before they follow the song again. */
  FREE_MS: 6000,
  /* A place that has moved less than this is the same place: the answer was only on its way for a moment. */
  SAME_MS: 250,
  MAX_SHIFT: 600000,

  o: null, shown: false, below: false,
  /* Whether they are on this page, and whether the controller is in them. */
  on: false, entered: false,
  s: {}, stamp: '', playing: false, base: null,
  els: [], cur: -1, at: -1, free: false, pages: [], timing: null, moved: null, said: '',

  /* o: host (the element to fill), here(below) (whether this page is the place), and what the page does for the view:
     left() gives the controller back, ask(label, text) asks for a line of text or resolves to nothing, told(), changed(on),
     awake() (false when a touch only woke the screen), tap(), keepOn(on). */
  init(o) {
    this.o = o;
    const e = this.el = o.host;
    e.classList.add('lyr');
    e.innerHTML = `<div class="lhead">
        <button class="lbtn lround lback" data-l="back" aria-label="Back">‹</button>
        <div class="lnames"><b class="lname"></b><span class="lfrom"></span></div>
        <button class="lbtn lgo" data-l="translate" role="switch">Translate with Google</button>
        <button class="lbtn lround lmenu" data-l="menu" aria-label="Options">${miniGlyph('log')}</button>
        <button class="lbtn lround lx-close" data-l="hide" aria-label="Hide the lyrics">✕</button>
      </div>
      <div class="lbody">
        <div class="llines"></div><div class="lstate"></div><div class="lpage"></div>
        <button class="lbtn lfollow" data-l="follow">Follow the Song</button>
      </div>
      <div class="ltime"><b></b>${[[-1000, '−1 s'], [-100, '−0.1 s'], [100, '+0.1 s'], [1000, '+1 s']].map(([ms, t]) => `<button class="lbtn" data-l="nudge:${ms}">${t}</button>`).join('')}
        <button class="lbtn" data-l="nudge:0">Reset</button><button class="lbtn lgo" data-l="timed">Done</button></div>
      <div class="lfoot"><img class="lbadge" alt=""><button class="lnote" data-l="note"></button><span class="lkeys"></span></div>`;
    this.r = {};
    for (const c of ['lname', 'lfrom', 'lgo', 'llines', 'lstate', 'lpage', 'ltime', 'lbadge', 'lnote', 'lkeys']) this.r[c] = $('.' + c, e);
    e.addEventListener('click', ev => this.click(ev));
    const box = this.r.llines;
    // The browser takes over a touch that scrolls, which cancels the pointer.
    box.addEventListener('pointercancel', () => this.byHand());
    box.addEventListener('wheel', () => this.byHand(), { passive: true });
    box.addEventListener('scroll', () => { if (this.free) this.byHand(); }, { passive: true });
    for (const [t, down] of [['touchstart', true], ['touchend', false], ['touchcancel', false]]) box.addEventListener(t, () => { this.finger = down; }, { passive: true });
    new ResizeObserver(() => { this.measure(); if (!this.free) this.center(this.cur); }).observe(box);
    this.get('/where').then(w => this.told(!!w.shown, !!w.below));
  },

  // ---------- where they are ----------

  /* From Lyrics.java, whenever something about the song or the screens has changed. */
  told(shown, below) {
    this.shown = shown;
    this.below = below;
    if (!this.o) return;
    if (this.o.told) this.o.told();
    this.place();
    if (this.on) this.poll();
  },
  /* Shows or hides them on this page. */
  place() {
    const on = this.shown && this.o.here(this.below);
    if (on === this.on) return;
    this.on = on;
    for (const t of ['pollT', 'lineT', 'freeT', 'saidT']) clearTimeout(this[t]);
    this.free = this.entered = false;
    Object.assign(this, { s: {}, stamp: '', base: null, linesKey: null, pages: [], timing: null, moved: null, said: '', at: -1 });
    this.el.classList.toggle('on', on);
    this.el.classList.remove('ready', 'entered');
    if (this.o.changed) this.o.changed(on);
    this.keepOn();
    if (on) {
      this.measure();
      this.poll();
    }
  },
  show(on) { return this.post('/show', { on }); },
  /* Nobody touches the screens while reading along, and they shouldn't go dark for that. */
  keepOn() {
    const on = this.on && this.playing;
    if (this.o.keepOn && on !== this.keeps) this.o.keepOn(this.keeps = on);
  },
  /* Google's badge has a fixed size on the screen, so the page has to know how large one dp is in its own pixels. */
  measure() {
    const w = this.el.offsetWidth;
    if (w) this.el.style.setProperty('--dp', w / this.el.getBoundingClientRect().width / (visualViewport ? visualViewport.scale : 1) + 'px');
  },

  // ---------- the server ----------

  async get(path) {
    try { return await Api.get('/api/lyrics' + path); } catch (e) { return { error: { message: "Crosswave didn't answer." } }; }
  },
  async send(path, body) {
    try { return await Api.post('/api/lyrics' + path, body || {}); } catch (e) { return { error: { message: "That didn't work." } }; }
  },
  /* The answer, or null once the user has read why there is none. */
  async post(path, body) {
    const a = await this.send(path, body);
    if (!a.error) return a;
    this.say(a.error.message);
    return null;
  },
  async poll() {
    clearTimeout(this.pollT);
    const turn = this.turn = (this.turn || 0) + 1;
    const n = await this.get('?have=' + this.stamp);
    if (turn !== this.turn || !this.on) return;
    if (!n.error) this.take(n);
    this.pollT = setTimeout(() => this.poll(), !this.playing ? 10000 : Perf.battery ? 5000 : 2000);
  },
  take(n) {
    const now = performance.now();
    if (!this.base || n.playing !== this.playing || now > (this.hold || 0) && Math.abs(n.position - this.position()) > this.SAME_MS) this.base = { pos: n.position, at: now };
    this.playing = n.playing;
    this.stamp = n.stamp;
    this.keepOn();
    if (n.full) {
      const before = this.s.track, t = n.track;
      this.s = n;
      if (before && (!t || t.id !== before.id || t.source !== before.source)) this.nextSong();
      if (n.lyrics && this.moved === n.lyrics.shiftMs) this.moved = null;
      const p = this.page();
      if (p && p.load) p.load();
      this.draw();
    }
    this.follow();
  },
  /* What was open for the song before closes, except a search, which knows its song. */
  nextSong() {
    this.pages = this.pages.filter(p => p.keep);
    this.timing = this.moved = null;
    this.free = false;
    this.at = -1;
  },
  position() {
    const b = this.base;
    return b ? b.pos + (this.playing ? performance.now() - b.at : 0) : 0;
  },

  // ---------- the lines ----------

  lines() { return (this.s.lyrics || {}).lines || []; },
  synced() { return (this.s.lyrics || {}).state === 'synced'; },
  shift() { return this.moved != null ? this.moved : (this.s.lyrics || {}).shiftMs || 0; },

  drawLines() {
    const s = this.s, l = s.lyrics || {}, lines = this.lines(), synced = this.synced(), box = this.r.llines;
    const extras = (s.translate && s.extras) || [];
    const key = JSON.stringify([synced, lines, extras, l.language, s.target]);
    if (key === this.linesKey) return;
    this.linesKey = key;
    // What the user is reading stays where it is when the translation comes in between.
    const top = this.free ? this.els.findIndex(e => e.offsetTop + e.offsetHeight > box.scrollTop) : -1;
    const off = top >= 0 ? this.els[top].offsetTop - box.scrollTop : 0;
    const lang = (code, end = '') => code ? ` lang="${esc(code + end)}"` : '';
    box.classList.toggle('synced', synced);
    box.innerHTML = lines.map((x, i) => {
      if (!x.text) return `<div class="ln gap" data-i="${i}">${synced ? miniGlyph('music') : ''}</div>`;
      const e = extras[i] || {};
      return `<div class="ln" data-i="${i}"><p class="lo"${lang(l.language)} dir="auto">${esc(x.text)}</p>`
        + (e.romanization ? `<p class="lr"${lang(l.language, '-Latn')} dir="auto">${esc(e.romanization)}</p>` : '')
        + (e.translation ? `<p class="lx"${lang(s.target)} dir="auto">${esc(e.translation)}</p>` : '') + '</div>';
    }).join('');
    this.els = [...box.children];
    this.cur = null;
    if (this.els[top]) box.scrollTop = this.els[top].offsetTop - off;
    if (!synced && top < 0) box.scrollTop = 0;
    this.put(this.els[this.at] ? this.at : -1);
  },
  /* Marks the line that's sung now, and waits for the next one. */
  follow() {
    clearTimeout(this.lineT);
    if (!this.on || !this.synced()) return;
    const lines = this.lines(), pos = this.position() - this.shift();
    let next = 0;
    while (next < lines.length && lines[next].startMs <= pos) next++;
    let i = next - 1;
    while (i > 0 && lines[i - 1].startMs === lines[i].startMs) i--;
    if (i !== this.cur) {
      const first = this.cur == null, old = this.els[this.cur], e = this.els[i];
      if (old) old.classList.remove('cur');
      if (e) e.classList.add('cur');
      this.cur = i;
      if (!this.free) this.center(i, !first);
    }
    if (this.playing && next < lines.length) this.lineT = setTimeout(() => this.follow(), clamp(lines[next].startMs - pos, 20, 5000));
  },
  /* Scrolls a line a little above the middle. One that's taller than that starts at the top. */
  center(i, smooth) {
    const box = this.r.llines, e = this.els[Math.max(0, i)], h = box.clientHeight;
    if (!e || !h || !this.synced()) return;
    box.scrollTo({ top: e.offsetTop + Math.min(e.offsetHeight, h * .76) / 2 - h * .38, behavior: smooth && !Perf.battery ? 'smooth' : 'auto' });
  },
  byHand() {
    if (!this.synced()) return;
    clearTimeout(this.freeT);
    this.freeT = setTimeout(() => this.finger ? this.byHand() : this.resume(), this.FREE_MS);
    if (this.free) return;
    this.free = true;
    this.drawFree();
  },
  resume() {
    clearTimeout(this.freeT);
    this.free = false;
    this.put(-1);
    this.drawFree();
    this.center(this.cur, true);
  },
  drawFree() {
    this.el.classList.toggle('free', this.free);
    this.drawKeys();
  },
  /* The controller's line, or -1. */
  put(i) {
    if (this.els[this.at]) this.els[this.at].classList.remove('at');
    this.at = i;
    if (this.els[i]) this.els[i].classList.add('at');
    this.drawKeys();
  },
  step(by) {
    const box = this.r.llines;
    if (!this.synced()) return box.scrollBy({ top: by * box.clientHeight * .4, behavior: Perf.battery ? 'auto' : 'smooth' });
    let i = this.at >= 0 ? this.at : this.cur;
    do i += by; while (this.els[i] && this.els[i].classList.contains('gap'));
    if (!this.els[i]) return Sound.play('bump');
    Sound.play('move');
    this.byHand();
    this.put(i);
    this.center(i, true);
  },
  /* Plays from a line on. */
  jump(i) {
    const pos = Math.max(0, this.lines()[i].startMs + this.shift());
    this.base = { pos, at: performance.now() };
    // The player tells the old place until it has got there.
    this.hold = this.base.at + 700;
    this.music('seek', String(pos));
    if (!this.playing) this.music('resume');
    this.follow();
    this.resume();
  },
  music(cmd, arg = '') { this.send('/music', { cmd, arg }); },

  // ---------- around the lines ----------

  draw() {
    const s = this.s, t = s.track, l = s.lyrics || {};
    this.el.classList.add('ready');
    this.r.lgo.hidden = !s.useful;
    this.r.lgo.setAttribute('aria-checked', !!s.translate);
    this.from = [t && t.artist, l.sourceName, l.state === 'plain' && 'no times'].filter(Boolean).join(' · ');
    this.drawLines();
    this.drawState();
    this.drawPage();
    this.drawTiming();
    this.drawFree();
    this.drawFoot();
  },
  /* What's there to say when there are no lines. */
  state() {
    const s = this.s, l = s.lyrics;
    const find = ['Find Lyrics', () => this.find()], again = ['Try Again', () => this.again()], undo = ['Undo', () => this.undo()];
    if (!s.track) return { glyph: 'music', title: 'Nothing is playing' };
    if (s.searching || !l) return { title: 'Looking for lyrics…', text: s.track.title };
    if (l.state === 'instrumental') return { glyph: 'music', title: 'Instrumental', text: 'This song has no words.', buttons: l.chosen ? [undo, find] : [find] };
    if (l.chosen) return { glyph: 'lyrics', title: 'No lyrics', text: 'You said that this song has none.', buttons: [undo, find] };
    if (!s.online) return { glyph: 'lyrics', title: "No lyrics in the song's file", text: "The online search is off. It would send LRCLIB the song's title, artist, and length.", buttons: [['Look Online', () => this.online(true)]] };
    if (l.problem) return { glyph: 'warn', title: "The lyrics can't be looked up now", text: l.problem.message, buttons: [again] };
    return { glyph: 'lyrics', title: 'No lyrics found', text: 'LRCLIB may know this song by another title or artist.', buttons: [find, again] };
  },
  drawState() {
    const st = this.lines().length ? null : this.state();
    this.el.classList.toggle('wordless', !!st);
    this.buttons = (st && st.buttons) || [];
    const html = !st ? '' : (st.glyph ? miniGlyph(st.glyph) : '<i class="lspin"></i>') + `<b>${esc(st.title)}</b>${st.text ? `<p>${esc(st.text)}</p>` : ''}`
      + `<div>${this.buttons.map(([t], i) => `<button class="lbtn" data-l="state:${i}">${t}</button>`).join('')}</div>`;
    if (html !== this.stateHtml) this.r.lstate.innerHTML = this.stateHtml = html;
  },
  /* A line at the bottom: what's going on, or what the user could do about it. */
  note() {
    const s = this.s, l = s.lyrics || {}, missing = s.missing || [], n = this.lines().length;
    if (this.said) return [this.said];
    if (this.page()) return [''];
    if (n && s.translate && s.useful) {
      const now = missing.find(m => m.state === 'downloading'), names = missing.map(m => m.name).join(' and '), failed = missing.find(m => m.problem);
      if (now) return [now.problem ? now.problem.message : `Downloading ${now.name}${now.doneBytes > 0 ? ` · ${this.percent(now)}` : '…'}`, () => this.models()];
      if (failed) return [this.retry(failed.problem.message), () => this.offer(missing)];
      if (missing.length) return [`Download ${names} to translate`, () => this.offer(missing)];
      if (s.translating) return ['Translating…'];
      if (s.untranslated) return [this.retry(s.untranslated), () => this.post('/translate', { on: true })];
    }
    if (n && s.searching) return ['Looking for lyrics with times…'];
    if (n && l.problem) return [this.retry(l.problem.message), () => this.again()];
    return [''];
  },
  /* Some of the core's messages say it themselves. */
  retry(message) { return /try again/i.test(message) ? message : message + ' Try again'; },
  drawFoot() {
    const s = this.s, translated = !!s.translate && (s.extras || []).some(e => e.translation), badge = this.r.lbadge;
    if (translated && !badge.src) {
      badge.src = '/api/lyrics/badge';
      badge.alt = s.credit;
    }
    this.el.classList.toggle('translated', translated && this.lines().length > 0);
    const [text, run] = this.note();
    this.noteRun = run;
    setText(this.r.lnote, text);
    this.r.lnote.disabled = !run;
    this.el.classList.toggle('bare', !text && !this.entered);
    this.drawKeys();
  },
  say(text) {
    this.said = text;
    this.drawFoot();
    clearTimeout(this.saidT);
    this.saidT = setTimeout(() => { this.said = ''; this.drawFoot(); }, 6000);
  },
  /* What the buttons do, while the controller is in here. */
  drawKeys() {
    const p = this.page(), x = this.s.useful && ['X', 'Translate'];
    const keys = !this.entered ? []
      : this.timing ? [['◀▶', '0.1 s'], ['▲▼', '1 s'], ['X', 'Reset'], ['B', 'Done']]
        : p || !this.lines().length ? [['A', 'Select'], !p && ['Y', 'Options'], ['B', 'Back']]
          : [this.at >= 0 ? ['A', 'Play Here'] : ['A', 'Play/Pause'], x, ['Y', 'Options'], ['B', this.free ? 'Follow' : 'Back']];
    const html = keys.filter(Boolean).map(([k, t]) => `<span><i>${k}</i>${t}</span>`).join('');
    if (html !== this.keysHtml) this.r.lkeys.innerHTML = this.keysHtml = html;
    this.el.classList.toggle('entered', this.entered);
    this.focus();
  },

  // ---------- what the user can do ----------

  async translate() {
    const a = await this.post('/translate', { on: !this.s.translate });
    // Android downloads nothing before the user has seen how much it is.
    if (a && this.s.translate !== undefined && a.missing.length && !a.missing.some(m => m.state === 'downloading')) {
      await this.poll();
      if (this.s.translate) this.offer(a.missing);
    }
  },
  again() { return this.post('/again', { track: this.s.track }); },
  undo() { return this.post('/undo', { track: this.s.track }); },
  online(on) { return this.post('/online', { on }); },
  hide() {
    if (this.entered) this.leave();
    this.show(false);
  },
  async none(track) {
    if (!await this.post('/none', { track })) return;
    this.close();
    this.say('Kept for this song. Undo it in the options.');
  },
  async pick(track, match) {
    if (!await this.post('/pick', { track, match })) return;
    this.close();
    this.say('Kept for this song. Undo it in the options.');
  },

  // ---------- timing ----------

  shiftText(ms) { return !ms ? 'On time' : `${(Math.abs(ms) / 1000).toFixed(1)} s ${ms > 0 ? 'later' : 'earlier'}`; },
  time() {
    this.close();
    this.timing = this.s.track;
    this.drawTiming();
    this.drawKeys();
  },
  drawTiming() {
    this.el.classList.toggle('timing', !!this.timing);
    setText($('b', this.r.ltime), this.shiftText(this.shift()));
  },
  /* Moves the lines at once, and keeps it when the user stops for a moment. */
  nudge(ms) {
    const track = this.timing;
    this.moved = ms ? clamp(this.shift() + ms, -this.MAX_SHIFT, this.MAX_SHIFT) : 0;
    this.drawTiming();
    this.follow();
    clearTimeout(this.shiftT);
    const to = this.moved;
    this.shiftT = setTimeout(async () => {
      if (await this.post('/shift', { track, ms: to })) return;
      this.moved = null;
      this.drawTiming();
      this.follow();
    }, 300);
  },
  timed() {
    this.timing = null;
    this.drawTiming();
    this.drawKeys();
  },

  // ---------- pages over the lines ----------

  page() { return this.pages[this.pages.length - 1]; },
  /* p: view() gives { title, rows }. A row has label, sub, chip, value, part, checked, and run(), or only text. load() gets
     news for the page. keep: it stays open when the next song comes. */
  open(p) {
    p.fi = 0;
    this.pages.push(p);
    if (p.load) p.load();
    this.drawPage();
    this.drawFoot();
  },
  back() {
    this.pages.pop();
    this.drawPage();
    this.drawFoot();
  },
  close() {
    this.pages = [];
    this.drawPage();
    this.drawFoot();
  },
  drawPage() {
    const p = this.page(), e = this.r.lpage;
    this.el.classList.toggle('paged', !!p);
    const v = p ? p.view() : { rows: [] };
    setText(this.r.lname, p ? v.title : this.s.track ? this.s.track.title : 'Lyrics');
    setText(this.r.lfrom, p ? v.about || '' : this.from || '');
    this.rows = v.rows;
    const html = v.rows.map((x, i) => x.text ? `<p>${esc(x.text)}</p>`
      : `<button class="lopt" data-l="row:${i}"${x.checked == null ? '' : ` role="switch" aria-checked="${!!x.checked}"`}><span><b>${esc(x.label)}</b>${x.sub ? `<small>${esc(x.sub)}</small>` : ''}</span>`
        + `${x.chip ? `<i>${esc(x.chip)}</i>` : ''}${x.value ? `<em>${esc(x.value)}</em>` : ''}${x.part >= 0 ? `<u style="width:${Math.round(x.part * 100)}%"></u>` : ''}</button>`).join('');
    if (html !== this.pageHtml) {
      if (this.drawn) this.drawn.top = e.scrollTop;
      e.innerHTML = this.pageHtml = html;
      e.scrollTop = (p && p.top) || 0;
    }
    this.drawn = p;
    this.focus();
  },

  menu() {
    this.open({ view: () => {
      const s = this.s, l = s.lyrics || {}, some = this.lines().length > 0, track = s.track;
      return { title: 'Lyrics', about: track ? track.title : '', rows: !track ? [{ label: 'Hide the Lyrics', run: () => this.hide() }] : [
        s.useful && { label: 'Translate with Google', checked: s.translate, value: s.translate ? 'On' : 'Off', run: () => this.translate() },
        some && { label: 'Translate Into', value: s.targetName, run: () => this.languages() },
        { label: 'Find Other Lyrics', sub: l.match ? `Shown now: ${[l.match.title, l.match.artist, l.match.album].filter(Boolean).join(' · ')}` : '', run: () => this.find() },
        this.synced() && { label: 'Timing', value: this.shiftText(this.shift()), run: () => this.time() },
        l.state !== 'none' && l.state !== 'instrumental' && { label: 'This Song Has No Lyrics', run: () => this.none(track) },
        (l.chosen || !!l.shiftMs) && { label: 'Undo', sub: 'Back to the lyrics that were found, and to their times', run: () => { this.close(); this.undo(); } },
        !l.chosen && !s.searching && { label: 'Look Again', run: () => { this.close(); this.again(); } },
        { label: 'Downloaded Languages', run: () => this.models() },
        { label: 'Look for Lyrics Online', sub: "LRCLIB gets the song's title, artist, and length", checked: s.online, value: s.online ? 'On' : 'Off', run: () => this.online(!s.online) },
        { label: 'Hide the Lyrics', run: () => this.hide() },
      ].filter(Boolean) };
    } });
  },

  async find() {
    const track = this.s.track;
    const p = { keep: true, title: track.title, artist: track.artist, busy: true, turn: 0 };
    const type = async (label, key) => {
      const text = await this.o.ask(label, p[key]);
      if (text == null || text === p[key]) return;
      p[key] = text;
      search();
    };
    const search = async () => {
      const turn = ++p.turn;
      Object.assign(p, { busy: true, error: '', matches: [] });
      this.drawPage();
      const a = await this.send('/search', { title: p.title, artist: p.artist });
      if (turn !== p.turn) return;
      Object.assign(p, { busy: false, error: a.error ? a.error.message : '', matches: a.matches || [] });
      this.drawPage();
    };
    p.view = () => ({ title: 'Find Lyrics', about: `For ${track.title}${track.durationMs ? ` · ${Fmt.dur(track.durationMs)}` : ''}`, rows: [
      { label: p.title || 'No title', sub: 'Title', value: 'Change', run: () => type('Title', 'title') },
      { label: p.artist || 'Any artist', sub: 'Artist', value: 'Change', run: () => type('Artist', 'artist') },
      p.busy ? { text: 'Searching LRCLIB…' } : p.error ? { text: p.error } : p.matches.length ? null : { text: 'LRCLIB found nothing. A shorter title may help, or no artist.' },
      p.error && { label: 'Try Again', run: search },
      !this.s.online && { label: 'Look for Lyrics Online', checked: false, value: 'Off', run: async () => { if (await this.online(true)) search(); } },
      ...(p.matches || []).map(m => ({
        label: m.title, sub: [m.artist, m.album].filter(Boolean).join(' · '), chip: m.instrumental ? 'Instrumental' : m.synced ? 'Synced' : 'Plain',
        value: m.durationMs ? Fmt.dur(m.durationMs) : '–:––', run: () => this.pick(track, m),
      })),
      { label: 'This Song Has No Lyrics', run: () => this.none(track) },
    ].filter(Boolean) });
    this.open(p);
    const song = await this.send('/song', { track });
    if (!song.error) Object.assign(p, { title: song.title, artist: song.artist });
    search();
  },

  languages() {
    const p = { keep: true, list: [] };
    p.view = () => ({ title: 'Translate Into', rows: p.list.map(x => ({ label: x.name, value: x.code === this.s.target ? '✓' : '', run: async () => {
      const a = await this.post('/target', { code: x.code });
      if (!a) return;
      await this.poll();
      this.back();
      if (this.s.translate && a.missing.length) this.offer(a.missing);
    } })) });
    this.open(p);
    this.get('/languages').then(a => { p.list = a.languages || []; this.drawPage(); });
  },

  percent(m) { return Math.floor(100 * m.doneBytes / m.sizeBytes) + ' %'; },
  /* In millions of bytes, as the core's messages count them. */
  size(bytes) { return Math.round(bytes / 1e6) + ' MB'; },
  /* Asks before anything is downloaded, with its size. */
  offer(list) {
    const names = list.map(m => m.name).join(' and '), size = list.reduce((n, m) => n + m.sizeBytes, 0);
    this.open({ keep: true, view: () => ({ title: `Download ${names}?`, rows: [
      { text: `Google ML Kit translates on this device. For that it needs ${list.map(m => `${m.name} (${this.size(m.sizeBytes)})`).join(' and ')}. Until then, only the pronunciation can go under the lines.` },
      { label: 'Download', value: this.size(size), run: async () => {
        this.back();
        await this.post('/download', { codes: list.map(m => m.code) });
      } },
      { label: 'Not Now', run: () => this.back() },
      { label: 'What Google Gets', run: () => this.about() },
    ] }) });
  },
  models() {
    const order = ['ready', 'downloading', 'missing'];
    const p = { keep: true, list: [] };
    p.load = async () => {
      const a = await this.get('/models');
      p.list = (a.models || []).sort((x, y) => order.indexOf(x.state) - order.indexOf(y.state));
      if (this.page() === p) this.drawPage();
    };
    const row = m => {
      const size = this.size(m.sizeBytes), sub = m.problem ? m.problem.message : '';
      if (m.state === 'downloading') return { label: m.name, sub: `${sub} Press to stop.`.trim(), value: m.doneBytes >= 0 ? `${this.percent(m)} of ${size}` : size, part: Math.max(0, m.doneBytes / m.sizeBytes), run: () => this.post('/cancel', { code: m.code }) };
      if (m.state === 'ready') return { label: m.name, sub, chip: 'Downloaded', value: size, run: () => this.remove(m) };
      return { label: m.name, sub, value: size, run: () => this.offer([m]) };
    };
    p.view = () => ({ title: 'Downloaded Languages', rows: [
      { text: `English is always here. Press a language to ${p.list.some(m => m.state === 'ready') ? 'delete or download it.' : 'download it.'}` },
      ...p.list.map(row), { label: 'What Google Gets', run: () => this.about() },
    ] });
    this.open(p);
  },
  remove(m) {
    this.open({ keep: true, view: () => ({ title: `Delete ${m.name}?`, rows: [
      { text: `That frees over ${this.size(m.sizeBytes)}. Lyrics in ${m.name} need it to be downloaded again.` },
      { label: 'Delete', run: async () => { this.back(); await this.post('/delete', { code: m.code }); } },
      { label: 'Keep It', run: () => this.back() },
    ] }) });
  },
  about() {
    const p = { keep: true, text: '…' };
    p.view = () => ({ title: 'What Google Gets', rows: [{ text: p.text }, { label: 'OK', run: () => this.back() }] });
    this.open(p);
    this.get('/notice').then(a => { p.text = a.notice || a.error.message; this.drawPage(); });
  },

  // ---------- touch and controller ----------

  click(ev) {
    ev.stopPropagation();
    if (this.o.awake && !this.o.awake()) return;
    const b = ev.target.closest('[data-l]'), line = ev.target.closest('.ln');
    if (!b && !(line && this.synced())) return;
    if (this.o.tap) this.o.tap();
    if (b) this.act(b.dataset.l);
    else this.jump(+line.dataset.i);
  },
  act(name) {
    const [what, n] = name.split(':');
    switch (what) {
      case 'back': return this.back();
      case 'translate': return this.translate();
      case 'menu': return this.menu();
      case 'hide': return this.hide();
      case 'follow': return this.resume();
      case 'nudge': return this.nudge(+n);
      case 'timed': return this.timed();
      case 'note': return this.noteRun && this.noteRun();
      case 'state': return this.buttons[n][1]();
      case 'row': return this.rows[n].run();
      default: return null;
    }
  },

  /* What ▲▼ goes through when that isn't the lines: a page's rows, or the buttons where no lines are. */
  choices() { return [...(this.page() ? this.r.lpage : this.r.lstate).querySelectorAll('button')]; },
  focus() {
    const p = this.page(), list = this.choices(), i = clamp(p ? p.fi : this.fi || 0, 0, Math.max(0, list.length - 1));
    if (p) p.fi = i;
    else this.fi = i;
    list.forEach((b, n) => b.classList.toggle('at', this.entered && n === i));
    return list[i];
  },
  move(by) {
    const p = this.page(), n = this.choices().length, from = p ? p.fi : this.fi, to = clamp(from + by, 0, n - 1);
    if (to === from || !n) return Sound.play('bump');
    if (p) p.fi = to;
    else this.fi = to;
    Sound.play('move');
    const b = this.focus(), box = this.r.lpage;
    if (p) box.scrollTop += b.getBoundingClientRect().top - box.getBoundingClientRect().top > 0 ? Math.max(0, b.offsetTop + b.offsetHeight * 2 - box.scrollTop - box.clientHeight) : 0;
    if (p && b.offsetTop - b.offsetHeight < box.scrollTop) box.scrollTop = to ? b.offsetTop - b.offsetHeight : 0;
  },
  enter(on) {
    if (this.entered === on || !this.on) return;
    this.entered = on;
    if (on) this.fi = 0;
    else this.put(-1);
    this.drawFoot();
  },
  leave() {
    this.enter(false);
    this.o.left();
  },
  /* A press on the controller, once it's in the lyrics. "enter" and "leave" say when that begins and ends. */
  key(k, repeat) {
    if (!this.on) return;
    if (k === 'leave') return this.enter(false);
    this.enter(true);
    const p = this.page(), listed = p || !this.lines().length;
    if (this.timing) {
      switch (k) {
        case 'left': return this.nudge(-100);
        case 'right': return this.nudge(100);
        case 'up': return this.nudge(-1000);
        case 'down': return this.nudge(1000);
        case 'x': return this.nudge(0);
        case 'ok': case 'back': return this.timed();
        default: return;
      }
    }
    switch (k) {
      case 'up': case 'down': return listed ? this.move(k === 'up' ? -1 : 1) : this.step(k === 'up' ? -1 : 1);
      case 'left': case 'right': return listed ? this.move((p ? 6 : 1) * (k === 'left' ? -1 : 1)) : undefined;
      default: break;
    }
    if (repeat) return;
    switch (k) {
      case 'ok': {
        Sound.play('ok');
        if (listed) {
          const b = this.focus();
          return b && this.act(b.dataset.l);
        }
        return this.at >= 0 ? this.jump(this.at) : this.music('toggle');
      }
      case 'x': return !p && this.s.useful ? this.translate() : undefined;
      case 'options': return p ? undefined : this.menu();
      case 'back':
        Sound.play('back');
        return p ? this.back() : this.free ? this.resume() : this.leave();
      default: return;
    }
  },
};

/* The panel beside YouTube's player has a page of its own. */
if (PAGE === 'lyrics') {
  Promise.all([Api.get('/api/theme'), Api.get('/api/settings')]).then(([t, s]) => {
    Theme.apply(t, s);
    Perf.set(s.perfPreset);
  });
  Lyrics.init({
    host: $('#beside'),
    here: below => !below,
    left: () => Lyrics.send('/left'),
    ask: async (label, text) => (await Lyrics.send('/ask', { label, text })).text,
  });
}
