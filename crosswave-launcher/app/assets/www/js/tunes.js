'use strict';
/* The Music section besides the songs on the device: likes from TikTok, the radio made of them, YouTube, and music
   extensions. Tunes.java does the work and answers under /api/tunes; this makes the menu's rows from it. The settings
   for lyrics are made here too. */

const TUNE_CATEGORY = { song: 'Song', dance: 'Dance', ai_dance: 'AI Dance', other: 'Other' };
const TUNE_SECTIONS = [['playlists', 'Playlists', 'album'], ['liked', 'Liked', 'star'], ['saved', 'Saved', 'check'], ['uploads', 'Uploads', 'storage']];
const EXTENSION_STATE = {
  available: 'Not paired', waiting: 'Waits for your approval in its own app', paired: 'Paired',
  changed: 'Not the app you paired', missing: 'No longer installed',
};

const Tunes = window.Tunes = {
  YTM: 'com.google.android.apps.youtube.music',
  TIKTOK: ['com.zhiliaoapp.musically', 'com.ss.android.ugc.trill', 'com.tiktok.lite.go', 'com.zhiliaoapp.musically.go'],
  STEP: 500,       // a long list shows this many at first
  s: null,         // the last answer from /api/tunes
  tops: [],        // the rows in the Music column; every other list here is made anew with the one it's in
  updating: Promise.resolve(),
  changed: false,  // the lists differ even if the counts and states don't
  job: null,       // the import or lookup that's being followed
  limits: {},
  offers: {},      // what each paired extension has, by package
  opened: '',      // the extension the user went to, maybe to approve Crosswave there
  found: null,     // the last YouTube search

  /* For the Music column. It's made anew whenever Crosswave comes back, so this asks what has changed since. */
  rows() {
    for (const o of Object.values(this.offers)) o.asked = false;
    setTimeout(() => this.update());
    return this.tops = [this.radio(), this.tiktok(), this.youtube(), this.extensions()];
  },

  /* A note from Java: the settings were read, an account signed in, or something didn't work. */
  say(text) {
    Panels.toast(text, 'music');
    this.update();
  },

  // ---------- questions and answers ----------
  async get(path, params) {
    return this.checked(await Api.get('/api/tunes' + path + (params ? '?' + new URLSearchParams(params) : '')));
  },
  async post(path, body = {}) { return this.checked(await Api.post('/api/tunes' + path, body)); },
  checked(r) {
    if (r.error) throw Object.assign(new Error(r.error.message), { code: r.error.code });
    return r;
  },

  /* Changes something. The rows follow even when it failed: part of it can be done. */
  async act(path, body, done) {
    try {
      await this.post(path, body);
      if (done) Panels.toast(done, 'check');
    } catch (e) {
      Panels.error(e.message);
    }
    await this.update(true);
  },

  /* Opens another screen over the menu. */
  leave(path, body) {
    Sound.play('ok');
    this.covered();
    return this.post(path, body).catch(e => Panels.error(e.message));
  },
  link(url, pkg) {
    openUrl(url, pkg);
    this.covered();
  },
  /* The bottom screen shows the selected row meanwhile, with its own symbol. */
  covered() {
    const it = XMB.current();
    Companion.launched(it);
    if (it.icon.glyph) Companion.launch.glyph = it.icon.glyph;
  },

  /* A note from Java: YouTube's player opens over the menu. It goes through the queue, so this doesn't name one video. */
  watching() {
    Companion.launched({ label: 'YouTube', sub: 'Videos from the music queue' });
    Companion.launch.glyph = 'youtube';
  },

  /* Plays songs, or videos in YouTube's player over the menu. */
  async play(path, body) {
    Sound.play('ok');
    try {
      const r = await this.post(path, body);
      if (!r.video) setTimeout(() => Media.openMusic(), 350);
    } catch (e) {
      Panels.error(e.message);
    }
  },

  ask(title, text, value, yes, done, secret) {
    Sound.play('open');
    Dialog.open({
      title, text, value, input: secret ? 'secret' : 'text',
      buttons: [{ label: yes, run: v => done((v || '').trim()) }, { label: 'Cancel', cancel: true }],
    });
  },

  // ---------- keeping the rows up to date ----------
  /* Asks for the counts and states behind the rows, and makes the open lists again when something is new. */
  update(changed) {
    this.changed = this.changed || !!changed;
    return this.updating = this.updating.then(() => this.renew()).catch(e => Api.log('music: ' + (e.stack || e.message)));
  },
  async renew() {
    const opened = this.opened;
    this.opened = '';
    if (opened) await this.post('/ext', { pkg: opened, do: 'check' }).catch(() => {});
    const s = await this.get('').catch(() => null);
    if (!s) return;
    const key = JSON.stringify([s.counts, s.youtube, s.extensions]), changed = this.changed || key !== this.key;
    Object.assign(this, { s, key, changed: false });
    if (changed) await this.remake();
    XMB.refresh();
    Companion.sync();
    if (s.job.kind) this.follow();
  },

  /* Makes the open lists again in place. The closed ones are made when they open. */
  async remake() {
    const open = XMB.stack.filter(l => l.folder.make);
    for (const it of this.tops) if (!open.some(l => l.folder === it)) it.children = it._preload = undefined;
    for (const l of open) {
      const rows = await this.made(l.folder);
      if (XMB.stack.includes(l)) this.swap(l, rows);
    }
    if (open.length) this.redraw();
  },
  made(folder) {
    return Promise.resolve().then(folder.make).catch(e => [this.info('failed', "Couldn't Open This", e.message, 'warn')]);
  },

  /* A row that stays is still the same object, so the menu keeps its element and what's open in it. When the selected
     row is gone, the one in its place takes over. A list that starts with something else now is seen from its start. */
  swap(l, fresh) {
    const old = new Map(l.items.map(x => [x.id, x]));
    const rows = fresh.map(now => {
      const it = old.get(now.id);
      if (!it) return now;
      const kept = { _si: it._si };
      if (XMB.stack.some(o => o.folder === it)) kept.children = it.children;
      const e = JSON.stringify(it.icon) !== JSON.stringify(now.icon) && l.col.map.get(it);
      if (e) {
        l.col.map.delete(it);
        XMB.fadeRemove(e);
      }
      for (const k of Object.keys(it)) delete it[k];
      return props(it, now, kept);
    });
    const at = rows.indexOf(l.items[l.si]), above = l.items.slice(0, l.si).reverse().find(x => rows.includes(x));
    l.si = !rows.includes(l.items[0]) && !old.has(rows[0].id) ? 0
      : at >= 0 ? at : Math.min(rows.indexOf(above) + 1, rows.length - 1);
    l.items = l.folder.children = rows;
  },

  redraw() {
    XMB.refresh();
    XMB.focusChanged(true);
  },

  /* Follows an import or a lookup to its end. */
  async follow() {
    if (this.job) return;
    let j = this.job = this.s.job;
    try {
      while (j.running) {
        XMB.refresh();
        Companion.sync();
        await sleep(400);
        j = this.job = await this.get('/job');
      }
      if (j.kind) await this.post('/job');
    } catch (e) { j = {}; }
    this.job = null;
    await this.update(true);
    if (j.result) this.told(j.kind, j.result);
  },
  running(kind) { return !!this.job && this.job.running && this.job.kind === kind; },

  told(kind, r) {
    if (r.error) return r.error.code === 'cancelled' ? Panels.toast('Stopped. Nothing was imported', 'tiktok') : Panels.error(r.error.message);
    if (kind === 'identify') {
      return Panels.toast(r.asked === 1 ? (r.found ? 'Title and artist found' : 'No title and artist found')
        : `Titles and artists for ${r.found.toLocaleString()} of ${this.num(r.asked, 'video')}`, 'search');
    }
    const news = r.added ? `${r.added.toLocaleString()} ${r.added === 1 ? 'is' : 'are'} new.` : 'None of them are new.';
    if (Overlay.top()) return Panels.toast('Import finished. ' + news, 'tiktok');
    const had = [[r.liked, 'liked video'], [r.favorites, 'favorite video'], [r.sounds, 'favorite sound']].filter(x => x[0]).map(x => this.num(...x));
    const waiting = this.s.counts.waiting;
    Sound.play('open');
    Dialog.open({
      title: 'Import Finished',
      text: `The file has ${had.length > 1 ? had.slice(0, -1).join(', ') + ' and ' : ''}${had[had.length - 1] || 'no likes'}. ${news}`
        + (r.skipped ? ` ${this.num(r.skipped, 'entry', 'entries')} couldn't be used.` : '')
        + (waiting ? "\n\nTikTok's file has no song names. Give each video a title and artist, and the radio can play its song." : ''),
      buttons: waiting ? [{ label: 'Name Songs', run: () => XMB.goto('music', ['tunes:tiktok', 'tunes:waiting']) }, { label: 'Later', cancel: true }] : [{ label: 'OK' }],
    });
  },

  // ---------- kinds of rows ----------
  num(n, one, many) { return `${n.toLocaleString()} ${n === 1 ? one : many || one + 's'}`; },
  own(id, o) { return props({ id: 'tunes:' + id, cls: 'tunes deep' }, o); },
  action(id, label, g, run, o) { return actionItem(label, g, run, this.own(id, o)); },
  info(id, label, sub, g, o) { return infoItem(label, sub, g, this.own(id, o)); },
  page(id, label, url, sub) { return this.action(id, label, 'globe', () => this.link(url), { sub }); },

  /* A list made from what's on this device. With fresh it asks for the newest state each time it opens. */
  folder(id, label, g, make, o) {
    return folderItem(label, g, this.own(id, props({
      make,
      async load() {
        if (this.fresh || !Tunes.s) await Tunes.update();
        return Tunes.s ? Tunes.made(this) : [Tunes.info('failed', "Couldn't Open This", 'Crosswave is still starting. Go back and try again.', 'warn')];
      },
    }, o)));
  },

  /* A list from the network or another app, which can take a while. It grows in place, page by page. */
  pages(id, label, g, path, params, o) {
    const rows = [], tracks = [];
    let first;
    const next = async (row, token) => {
      const wait = this.info(id + ':wait', 'Loading…', '', 'refresh');
      rows.splice(row ? rows.indexOf(row) : 0, row ? 1 : 0, wait);
      if (row) this.redraw();
      const more = [];
      try {
        const r = await this.get(path, token ? { ...params, page: token } : params);
        for (const p of r.playlists) more.push(this.playlist(id, p, path, params));
        for (const t of r.tracks) more.push(this.track(id, t, tracks, tracks.push(t) - 1));
        if (r.nextPageToken) more.push(this.action(id + ':more', 'Show More', 'plus', it => next(it, r.nextPageToken)));
        if (rows.length === 1 && !more.length) more.push(this.info(id + ':empty', 'Nothing here yet', '', 'info'));
      } catch (e) {
        more.push(this.action(id + ':again', 'Try Again', 'refresh', it => next(it, token), { detail: { title: "Couldn't Load This", desc: e.message, action: 'Try Again' } }));
        // The account may be signed out now, or the extension may have taken its approval back.
        this.update();
      }
      rows.splice(rows.indexOf(wait), 1, ...more);
      this.redraw();
    };
    return folderItem(label, g, this.own(id, props({
      load: async () => {
        first = first || next();
        await Promise.race([first, sleep(300)]);
        return rows;
      },
    }, o)));
  },
  playlist(id, p, path, params) {
    return this.pages(`${id}:${p.id}`, p.title, 'album', path.startsWith('/yt/') ? '/yt/playlist' : '/ext/playlist',
      params ? { pkg: params.pkg, id: p.id } : { id: p.id }, { sub: p.trackCount == null ? '' : this.num(p.trackCount, 'track'), icon: this.picture(p.artworkUrl, 'sq', 'album') });
  },
  /* An extension's content: address isn't for a web page. The player loads that itself (Artwork.java). */
  picture(url, shape, g) { return url && url.startsWith('https:') ? { img: url, shape, style: 'photo', fallback: g } : { glyph: g }; },

  track(id, t, list, i) {
    const video = t.source === 'youtube', watch = t.youtubeVideoId && 'https://www.youtube.com/watch?v=' + t.youtubeVideoId;
    const by = t.channel || t.artist, long = t.durationMs ? Fmt.dur(t.durationMs) : '';
    // The owner only allows it on YouTube itself.
    const there = t.embeddable === false;
    const ytm = t.youtubeVideoId ? 'https://music.youtube.com/watch?v=' + t.youtubeVideoId
      : 'https://music.youtube.com/search?q=' + encodeURIComponent(`${t.artist} ${t.title}`.trim());
    const play = shuffle => {
      if (there) return this.link(watch, YT_PKG);
      const can = list.filter(x => x.embeddable !== false);
      return this.play('/play', { tracks: can, index: can.indexOf(t), shuffle: !!shuffle });
    };
    return this.action(`${id}:${i}`, t.title, video ? 'youtube' : 'song', () => play(), {
      kind: video ? 'video' : 'action', sub: [by, long].filter(Boolean).join(' · '),
      icon: this.picture(t.artworkUrl, video ? 'wide' : 'sq', video ? 'youtube' : 'song'),
      detail: {
        title: t.title, meta: [by, t.album, long, video && 'YouTube'], desc: there ? 'Opens in YouTube, because its owner allows the video nowhere else.' : '',
        action: there ? 'Open' : video ? 'Watch' : 'Play',
      },
      options: () => [
        !there && { label: 'Play From Here', run: () => play() },
        !there && { label: 'Shuffle From Here', run: () => play(true) },
        watch && { label: 'Open in YouTube', run: () => this.link(watch, YT_PKG) },
        { label: 'Open in YouTube Music', run: () => this.link(ytm, this.YTM) },
      ].filter(Boolean),
    });
  },

  limit(name) { return this.limits[name] || this.STEP; },
  /* The last row of a list that isn't shown to its end. The first new row takes its place. */
  more(name, shown, total) {
    if (shown >= total) return [];
    return [this.action('more:' + shown, 'Show More', 'plus', () => {
      this.limits[name] = shown * 2;
      return this.update(true);
    }, { sub: `${(total - shown).toLocaleString()} more` })];
  },

  // ---------- radio ----------
  radio() {
    const t = this;
    return this.folder('radio', 'Radio', 'radio', () => this.radioRows(), {
      cls: 'tunes',
      get sub() { return !t.s ? '' : t.s.counts.songs ? `From ${t.num(t.s.counts.songs, 'video')} you named` : 'Plays the songs from your TikTok likes'; },
    });
  },
  async radioRows() {
    const r = await this.get('/radio');
    if (!r.songs.length) {
      return [this.action('radio:none', 'No Songs Yet', 'song', () => XMB.goto('music', ['tunes:tiktok']), { sub: 'Give the videos you liked on TikTok a title and artist first' })];
    }
    const can = r.songs.filter(s => s.here || r.youtube), list = can.map(s => s.track), gone = r.songs.length - can.length;
    const rows = [this.action('radio:play', 'Play the Radio', 'radio', () => this.play('/radio'), {
      sub: can.length ? `A new mix of ${this.num(can.length, 'song')}` : 'None of these songs can play yet',
      detail: { title: 'Radio', desc: 'A new order every time. The songs behind your favorite videos come more often.', action: 'Play' },
    })];
    if (gone) {
      rows.push(this.action('radio:gone', gone === 1 ? '1 Song Needs YouTube' : `${gone.toLocaleString()} Songs Need YouTube`, 'youtube', () => XMB.goto('music', ['tunes:youtube']), { sub: 'Set up YouTube to play their official videos' }));
    }
    const shown = Math.min(r.songs.length, this.limit('radio'));
    let n = 0;
    for (const s of r.songs.slice(0, shown)) rows.push(this.song(s, list, s.here || r.youtube ? n++ : -1));
    return rows.concat(this.more('radio', shown, r.songs.length));
  },
  song(s, list, i) {
    const music = () => this.link(s.musicUrl, this.YTM);
    const play = shuffle => this.play('/play', { tracks: list, index: i, shuffle: !!shuffle });
    return this.action('song:' + s.key, s.title, 'song', () => i < 0 ? music() : play(), {
      sub: [s.artist, s.likes > 1 && `in ${s.likes} of your likes`, s.here ? 'on this device' : i < 0 ? 'opens in YouTube Music' : 'YouTube'].filter(Boolean).join(' · '),
      icon: s.here ? { img: `/img/thumb?type=audio&id=${s.track.id}&s=256`, shape: 'sq', style: 'photo', fallback: 'song' } : { glyph: 'song' },
      options: () => [
        i >= 0 && { label: 'Play From Here', run: () => play() },
        i >= 0 && { label: 'Shuffle From Here', run: () => play(true) },
        { label: 'Open in YouTube Music', run: music },
      ].filter(Boolean),
    });
  },

  // ---------- TikTok ----------
  tiktok() {
    const t = this;
    return this.folder('tiktok', 'TikTok', 'tiktok', () => this.tiktokRows(), {
      cls: 'tunes',
      get sub() {
        const c = t.s && t.s.counts;
        if (t.running('import')) return t.progress();
        return !c ? '' : !c.all ? 'Import the videos you liked' : c.waiting ? `${c.waiting.toLocaleString()} waiting for a title and artist` : 'Every video has a title and artist';
      },
    });
  },
  progress() { return `Importing… ${this.num(this.job.found, 'video')} so far`; },
  tiktokRows() {
    const t = this, c = this.s.counts, rows = [];
    const list = (name, label, g, sub) => rows.push(this.folder(name, label, g, () => this.items(name), { sub }));
    if (c.all) {
      list('waiting', 'Waiting for a Title and Artist', 'clock', c.waiting ? `${c.waiting.toLocaleString()} to name` : 'Nothing is waiting');
      if (c.waiting) for (const x of this.askable()) rows.push(this.askAll(x, c.waiting));
      if (c.songs) list('songs', 'Named Songs', 'song', this.num(c.songs, 'video'));
      if (c.dance) list('dance', 'Dance', 'user', this.num(c.dance, 'video'));
      if (c.ai_dance) list('ai_dance', 'AI Dance', 'user', this.num(c.ai_dance, 'video'));
      if (c.sounds) list('sounds', 'Favorite Sounds', 'sound', this.num(c.sounds, 'sound'));
    }
    rows.push(
      this.action('import', 'Import From TikTok', 'tiktok', () => this.running('import')
        ? Panels.confirm('Stop the Import?', 'Nothing from this file is kept.', () => this.act('/job'), 'Stop')
        : this.leave('/import'), { get sub() { return t.running('import') ? t.progress() : 'Choose the file with your data, as JSON or ZIP'; } }),
      this.action('how', 'How to Get the File', 'info', () => Panels.alert('Your Likes From TikTok',
        '1. In TikTok, go to Settings and privacy › Account › Download your data.\n'
        + '2. Choose JSON, and request the data. TikTok needs up to a few days for it.\n'
        + '3. Download the file on this device or copy it here. A ZIP can stay a ZIP.\n'
        + '4. Choose Import From TikTok, and pick the file.\n\n'
        + 'The file lists links and dates, but no song names. Crosswave takes only your likes and favorites from it. They stay on this device, and TikTok gets nothing.\n\n'
        + 'For a single video, choose Crosswave in TikTok\'s share menu.'), { sub: 'TikTok calls it Download your data' }));
    if (c.all) {
      rows.push(this.action('forget', 'Forget Everything From TikTok', 'trash', () => Panels.confirm('Forget Everything From TikTok?',
        `${this.num(c.all, 'video')} and every title and artist you gave them are deleted from this device. Your TikTok account stays as it is.`,
        () => this.act('/forget', {}, 'Everything from TikTok is gone'), 'Forget'), { sub: this.num(c.all, 'video') }));
    }
    return rows;
  },
  async items(name) {
    const { total, items } = await this.get('/items', { list: name, limit: this.limit(name) });
    const rows = items.map(i => this.item(i)).concat(this.more(name, items.length, total));
    return rows.length ? rows : [this.info(name + ':none', name === 'waiting' ? 'Every video has a title and artist' : 'Nothing here any more', '', 'check')];
  },

  item(i) {
    // What happened to it last, because the lists are in that order. 1 means that the file doesn't say when.
    const [did, at] = [['Liked', i.likedAt], ['Favorite', i.favoritedAt], ['Shared', i.sharedAt]].reduce((a, b) => b[1] > a[1] ? b : a);
    const what = `${did} ${i.kind === 'short' ? 'link' : i.kind}`;
    const when = at > 1 ? new Date(at).toLocaleString(undefined, { month: 'short', day: 'numeric', year: 'numeric', hour: 'numeric', minute: '2-digit', hour12: !Status.h24 }) : '';
    const caption = i.caption.length > 160 ? i.caption.slice(0, 159) + '…' : i.caption;
    const label = i.title || caption || when || `${what} …${i.key.slice(-4)}`;
    return this.action(i.key, label, i.kind === 'sound' ? 'sound' : 'tiktok', () => this.name(i, what, when), {
      sub: i.title ? [i.artist, TUNE_CATEGORY[i.category] || what].filter(Boolean).join(' · ') : `${what} · needs a title and artist`,
      detail: {
        title: label, meta: [i.title && i.artist, what, when !== label && when, i.identifiedBy === 'extension' && 'Named by an extension'],
        desc: i.title ? caption : 'Open it in TikTok to hear which song it is. Then give it a title and artist.',
        action: i.title ? 'Correct' : 'Name It',
      },
      options: () => [
        { label: 'Open in TikTok', run: () => this.link(i.url, this.TIKTOK.find(p => Model.app(p))) },
        i.title && { label: 'Open in YouTube Music', run: () => this.link(i.musicUrl, this.YTM) },
        { label: i.title ? 'Correct Title and Artist' : 'Add Title and Artist', run: () => this.name(i, what, when) },
        ...(i.identifiedBy === 'user' ? [] : this.askable()).map(x => ({ label: 'Ask ' + x.label, run: () => this.act('/identify', { pkg: x.packageName, key: i.key }) })),
        { label: 'Category: ' + (TUNE_CATEGORY[i.category] || 'Unknown'), run: () => this.category(i) },
        i.title && { label: 'Forget Title and Artist', run: () => this.act('/item', { key: i.key, title: '' }) },
        { label: 'Remove From List', run: () => Panels.confirm('Remove This One?', 'It stays away even when you import the file again.', () => this.act('/item', { key: i.key, remove: true }), 'Remove') },
      ].filter(Boolean),
    });
  },
  name(i, what, when) {
    const about = [what, when].filter(Boolean).join(', ') + (i.caption ? `\n“${i.caption.slice(0, 300)}”` : '');
    this.ask('Song Title', about, i.title, 'Next', title => {
      if (!title) return Panels.toast('A song needs a title', 'song');
      this.ask('Artist', title, i.artist, 'Save', artist => this.act('/item', { key: i.key, title, artist }));
    });
  },
  category(i) {
    const now = i.categoryChosen ? i.category : null;
    Panels.choose('Category', [...Object.entries(TUNE_CATEGORY), [null, 'Automatic']].map(([value, label]) => ({ value, label, checked: value === now })),
      category => this.act('/item', { key: i.key, category }));
  },

  // ---------- YouTube ----------
  youtube() {
    const t = this;
    return this.folder('youtube', 'YouTube', 'youtube', () => this.youtubeRows(), {
      cls: 'tunes', fresh: true,
      get sub() {
        const state = t.s && t.s.youtube.state;
        return !state ? '' : { not_configured: 'Not set up', signed_out: 'Search · not signed in', sign_in_again: 'Sign in again to see your playlists' }[state] || 'Search, playlists, and liked videos';
      },
    });
  },
  youtubeRows() {
    const y = this.s.youtube, rows = [];
    if (y.state === 'not_configured') {
      rows.push(this.info('yt:none', "YouTube Isn't Set Up", 'Search and playlists need your own Google API key', 'warn'), ...this.settingRows());
    } else {
      rows.push(this.action('yt:search', 'Search YouTube', 'search', it => this.search(it), {
        sub: y.searchesLeft ? `${y.searchesLeft} of ${y.searchesLeft + y.searchesUsed} searches left today` : `No searches left until ${Fmt.clock(new Date(y.searchesResetAt), Status.h24)}`,
      }));
      const f = this.found;
      if (f) {
        const tracks = f.videos;
        rows.push(folderItem(`Results for “${f.q}”`, 'youtube', this.own('yt:results', {
          sub: tracks.length ? `${this.num(tracks.length, 'video')} on YouTube` : 'No videos found',
          children: tracks.length ? tracks.map((v, n) => this.track('yt:results', v, tracks, n)) : [this.info('yt:results:none', 'No Videos Found', `YouTube has nothing for “${f.q}”`, 'youtube')],
        })));
      }
      if (y.state === 'ready') {
        rows.push(this.pages('yt:playlists', 'Playlists', 'album', '/yt/playlists', null, { sub: 'From your YouTube account' }),
          this.pages('yt:liked', 'Liked Videos', 'star', '/yt/liked', null, { sub: 'From your YouTube account' }));
      } else {
        rows.push(this.action('yt:signin', y.state === 'signed_out' ? 'Sign In With Google' : 'Sign In Again', 'user', () => this.leave('/yt/signin'), {
          sub: y.state === 'signed_out' ? 'Shows your playlists and liked videos' : 'Google no longer accepts the last sign-in',
        }));
      }
      rows.push(this.folder('yt:settings', 'YouTube Settings', 'settings', () => this.settingRows(), { fresh: true, sub: y.account || 'API key and account' }));
    }
    rows.push(this.page('yt:terms', 'YouTube Terms of Service', y.terms, 'Crosswave uses the YouTube API Services'),
      this.page('yt:privacy', 'Google Privacy Policy', y.privacy, 'Applies to what Crosswave asks YouTube for'),
      this.page('yt:access', 'Google Account Permissions', y.permissions, "Take back Crosswave's access to your account"));
    return rows;
  },
  settingRows() {
    const y = this.s.youtube, set = y.state !== 'not_configured';
    const copy = (id, label, g, value) => this.action(id, label, g, () => this.act('/copy', { text: value }, label + ' copied'), { sub: value });
    const rows = [
      this.action('yt:how', 'How to Set It Up', 'info', () => Panels.alert('Set Up YouTube',
        '1. On a computer, open console.cloud.google.com/auth/overview/personal and create a new project with an Android client. Enter the package name and the SHA-1 fingerprint shown here.\n'
        + '2. In that project, turn on the YouTube Data API v3 in the API Library.\n'
        + '3. Under Credentials, create an API key. Restrict it to that API and to this package name and fingerprint.\n'
        + '4. Enter the key here. Search works now.\n'
        + '5. For your playlists and liked videos, sign in with the account that owns the project.\n\n'
        + 'Google can need a few hours to accept a new key. The key stays on this device, encrypted.'), { sub: "Takes a few minutes on a computer, and it's free" }),
      this.action('yt:key', 'API Key', 'key', () => this.ask('API Key',
        y.keyHint ? `The saved key ends in ${y.keyHint}. Leave this empty to keep it.` : 'From your own project in the Google Cloud console.', '', 'Save',
        apiKey => apiKey && this.act('/yt', { apiKey }, 'API key saved'), true), { sub: y.keyHint ? `Saved, ends in ${y.keyHint}` : 'Not entered yet' }),
      this.action('yt:file', 'Read Settings From a File', 'folder', () => this.leave('/yt/file'), { sub: 'A JSON file with the API key and client ID' }),
      copy('yt:package', 'Package Name', 'apps', y.packageName), copy('yt:sha1', 'SHA-1 Fingerprint', 'check', y.sha1),
      this.action('yt:client', 'Client ID', 'user', () => this.ask('Client ID', 'Only a note for you: Google knows Crosswave by its package name and SHA-1 fingerprint.', y.clientId, 'Save',
        clientId => this.act('/yt', { clientId }, clientId ? 'Client ID saved' : 'Client ID removed')), { sub: y.clientId || 'Optional' }),
    ];
    if (y.account) rows.push(this.action('yt:signout', 'Sign Out', 'power', () => Panels.confirm('Sign Out of YouTube?', `Crosswave forgets ${y.account} and gives its access back to Google.`, () => this.act('/yt/signout', {}, 'Signed out'), 'Sign Out'), { sub: y.account }));
    if (set) {
      rows.push(this.action('yt:clear', 'Delete YouTube Settings', 'trash', () => Panels.confirm('Delete YouTube Settings?', 'The API key, the client ID, the sign-in, and saved searches are deleted from this device.', () => {
        this.found = null;
        this.act('/yt', { clear: true }, 'YouTube settings deleted');
      }, 'Delete'), { sub: 'The key, the sign-in, and saved searches' }));
    }
    return rows;
  },
  search(it) {
    this.ask('Search YouTube', 'A song, an artist, or a video', this.found ? this.found.q : '', 'Search', async q => {
      const e = XMB.visibleEl(it);
      if (!q || this.searching) return;
      this.searching = true;
      if (e) e.classList.add('loading');
      try {
        const r = await this.get('/yt/search', { q });
        this.found = { q, videos: r.videos };
        await this.update(true);
        const l = XMB.stack[XMB.stack.length - 1];
        if (l && l.folder.id === 'tunes:youtube' && !Overlay.top()) XMB.selectId('tunes:yt:results', true);
      } catch (x) {
        Panels.error(x.message);
        this.update();
      }
      this.searching = false;
      if (e) e.classList.remove('loading');
    });
  },

  // ---------- extensions ----------
  extensions() {
    const t = this;
    return this.folder('ext', 'Music Extensions', 'link', () => this.extensionRows(), {
      cls: 'tunes',
      get sub() {
        const x = t.s && t.s.extensions;
        return !x ? '' : !x.length ? 'None installed' : x.length === 1 ? `${x[0].label} · ${EXTENSION_STATE[x[0].state]}` : t.num(x.length, 'extension');
      },
    });
  },
  extensionRows() {
    const all = this.s.extensions;
    const rows = all.map(x => this.folder('ext:' + x.packageName, x.label, 'link', () => this.extension(x.packageName), { sub: EXTENSION_STATE[x.state] }));
    if (!all.length) rows.push(this.info('ext:none', 'No Music Extensions', 'Everything else in Music works without one', 'link'));
    rows.push(this.action('ext:about', 'About Extensions', 'info', () => Panels.alert('Music Extensions',
      'An extension is a separate app that gives Crosswave more music: playlists, liked songs, or the title and artist of a video.\n\n'
      + 'Crosswave lists the ones that are installed, and asks one for something only after you have paired it. You also approve Crosswave in the extension. Either approval can be taken back at any time.'), { sub: 'Separate apps with more music' }));
    return rows;
  },
  /* What a paired extension has. It answers in its own time, and the rows follow then. */
  offer(x) {
    const pkg = x.packageName, o = this.offers[pkg] = this.offers[pkg] || {};
    if (!o.asked) {
      o.asked = true;
      this.get('/ext/info', { pkg }).then(r => Object.assign(o, { has: r.capabilities, error: '' }), e => { o.error = e.message; }).then(() => this.update(true));
    }
    return o;
  },
  /* An extension that doesn't say what it has is worth asking for anything. */
  has(o, what) { return !!o.has && (!o.has.length || o.has.includes(what)); },
  askable() { return this.s.extensions.filter(x => x.state === 'paired' && this.has(this.offer(x), 'identify')); },
  askAll(x, waiting) {
    const t = this;
    return this.action('ask:' + x.packageName, `Ask ${x.label} About All`, 'search', () => this.running('identify')
      ? Panels.confirm(`Stop Asking ${x.label}?`, 'What it has named so far stays.', () => this.act('/job'), 'Stop')
      : Panels.confirm(`Ask ${x.label}?`, `It gets the links of ${this.num(waiting, 'video')}, and Crosswave keeps the titles and artists it knows.`, () => this.act('/identify', { pkg: x.packageName, key: '' }), 'Ask'), {
      get sub() { return t.running('identify') ? `Asking… ${t.job.at.toLocaleString()} of ${t.job.of.toLocaleString()}` : 'It may know their titles and artists'; },
    });
  },
  extension(pkg) {
    const x = this.s.extensions.find(e => e.packageName === pkg);
    if (!x) return [this.info('ext:gone', 'No longer installed', '', 'link')];
    const id = 'ext:' + pkg;
    const act = (what, done) => this.act('/ext', { pkg, do: what }, done);
    const go = () => { this.opened = pkg; this.leave('/ext', { pkg, do: 'open' }); };
    const open = this.action(id + ':open', `Open ${x.label}`, 'apps', go);
    const unpair = this.action(id + ':unpair', 'Unpair', 'trash', () => Panels.confirm(`Unpair ${x.label}?`, 'Crosswave asks it for nothing more. Your titles and artists stay.', () => act('revoke', 'Unpaired'), 'Unpair'), { sub: 'Crosswave asks it for nothing more' });
    switch (x.state) {
      case 'available': return [this.action(id + ':pair', 'Pair With Crosswave', 'link', () => this.pair(x), { sub: pkg }), open];
      case 'waiting': return [this.action(id + ':approve', `Approve Crosswave in ${x.label}`, 'clock', go, { sub: 'Opens it' }),
        this.action(id + ':check', 'Check Again', 'refresh', () => act('check')), unpair];
      case 'paired': {
        const o = this.offer(x), rows = [];
        if (!o.has && !o.error) rows.push(this.info(id + ':wait', 'Loading…', '', 'refresh'));
        if (o.error) rows.push(this.action(id + ':again', 'Try Again', 'refresh', () => { this.offers = {}; act('check'); }, { detail: { title: `${x.label} Didn't Answer`, desc: o.error, action: 'Try Again' } }));
        if (this.has(o, 'library')) {
          for (const [section, label, g] of TUNE_SECTIONS) {
            if (section !== 'playlists' || this.has(o, 'playlist')) rows.push(this.pages(`${id}:${section}`, label, g, '/ext/library', { pkg, section }, { sub: 'From ' + x.label }));
          }
        }
        return [...rows, open, unpair];
      }
      case 'changed': return [this.info(id + ':changed', 'Not the App You Paired', 'Its signature is another one, so Crosswave asks it for nothing', 'warn'), unpair];
      default: return [this.info(id + ':missing', 'No Longer Installed', pkg, 'warn'), unpair];
    }
  },
  pair(x) {
    // 16 bytes to a line
    const print = x.fingerprint.replace(/((?:[0-9A-F]{2}:){15}[0-9A-F]{2})[:,]?/g, '$1\n').trim();
    Panels.confirm(`Pair ${x.label}?`, `Package name:\n${x.packageName}\n\nSHA-256 fingerprint:\n${print}\n\nAny app can use any name. Pair it only if you know where it's from.`,
      () => this.act('/ext', { pkg: x.packageName, do: 'pair', fingerprint: x.fingerprint }), 'Pair');
  },

  // ---------- settings for lyrics (Lyrics.java) ----------
  lyrics() {
    return this.folder('lyrics', 'Lyrics', 'lyrics', () => this.lyricsRows(), { fresh: true, sub: 'Online search and translation' });
  },
  async lyricsRows() {
    const s = await this.lyric('/settings');
    const pick = async () => {
      const { languages } = await this.lyric('/languages');
      Panels.choose('Translate Lyrics Into', languages.map(l => ({ value: l.code, label: l.name, checked: l.code === s.target })), code => this.setLyrics('/target', { code }));
    };
    return [
      this.action('lyrics:online', 'Look for Lyrics Online', 'search', () => this.setLyrics('/online', { on: !s.online }), { kind: 'setting', sub: s.online ? 'On' : 'Off' }),
      this.action('lyrics:target', 'Translate Lyrics Into', 'globe', pick, { kind: 'setting', sub: s.targetName }),
      this.folder('lyrics:models', 'Downloaded Languages', 'download', () => this.modelRows(), { fresh: true, sub: 'What Google ML Kit needs on this device' }),
      this.action('lyrics:notice', 'What Google Gets', 'info', async () => Panels.alert('What Google Gets', (await this.lyric('/notice')).notice), { sub: 'About the translation' }),
    ];
  },
  async modelRows() {
    const { models } = await this.lyric('/models'), order = ['ready', 'downloading', 'missing'];
    clearTimeout(this.modelT);
    if (models.some(m => m.state === 'downloading')) this.modelT = setTimeout(() => XMB.stack.some(l => l.folder.id === 'tunes:lyrics:models') && this.update(true), 1000);
    return models.sort((a, b) => order.indexOf(a.state) - order.indexOf(b.state)).map(m => {
      const size = Lyrics.size(m.sizeBytes), code = { code: m.code }, problem = m.problem && m.problem.message;
      const row = (sub, g, title, text, path, body, yes) => this.action('lyrics:model:' + m.code, m.name, g, () => Panels.confirm(title, text, () => this.setLyrics(path, body), yes), { sub });
      if (m.state === 'ready') return row(problem || `Downloaded · ${size}`, 'check', `Delete ${m.name}?`, `That frees over ${size}. Lyrics in ${m.name} need it to be downloaded again.`, '/delete', code, 'Delete');
      if (m.state === 'downloading') return row(problem || `Downloading… ${m.doneBytes >= 0 ? Lyrics.percent(m) + ' of ' : ''}${size}`, 'download', `Stop Downloading ${m.name}?`, '', '/cancel', code, 'Stop');
      return row(problem || size, 'globe', `Download ${m.name}?`, `Google ML Kit needs it to translate lyrics in ${m.name} on this device. It's ${size}.`, '/download', { codes: [m.code] }, 'Download');
    });
  },
  async lyric(path) { return this.checked(await Api.get('/api/lyrics' + path)); },
  async setLyrics(path, body) {
    try {
      this.checked(await Api.post('/api/lyrics' + path, body));
    } catch (e) {
      Panels.error(e.message);
    }
    await this.update(true);
  },
};

Object.assign(SETTING_HELP, {
  'tunes:radio': 'Plays the songs from your TikTok likes, and the ones you like most more often. Songs on this device play from here. The others play as their official video on YouTube.',
  'tunes:tiktok': 'Import the file with your likes that TikTok makes for you, or share single videos from TikTok to Crosswave. TikTok gets nothing from Crosswave.',
  'tunes:waiting': "TikTok's file has no song names. Open a video to hear its song, then give it a title and artist.",
  'tunes:youtube': "Search, your playlists, and your liked videos, with your own Google API key. Videos play in YouTube's own player on the top screen.",
  'tunes:ext': 'Separate apps that give Crosswave more music. Everything else works without one.',
  'tunes:lyrics': 'Lyrics come from the song itself or from LRCLIB, a free online library. Open the player and press ▼ to see them.',
  'tunes:lyrics:online': "Asks LRCLIB for lyrics that a song doesn't have in its file. It gets the song's title, artist, and length.",
  'tunes:lyrics:target': 'The language that goes under the lines once you press Translate with Google in the lyrics.',
  'tunes:lyrics:models': 'Google ML Kit translates on this device and needs a file for each language. English is always here.',
  'tunes:yt:none': "Songs, albums, and the radio work without YouTube. With it, songs that aren't on this device play as their official video.",
});
