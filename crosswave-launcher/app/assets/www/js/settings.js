'use strict';
/* Crosswave Settings, the theme picker, notification controls, the row editor, Play Log and Screenshots. */

const pct = [[0.25, '25%'], [0.5, '50%'], [0.75, '75%'], [1, '100%']];

const SettingsView = {
  items() {
    const s = k => Settings.get(k), set = (k, v) => Settings.set({ [k]: v });
    const perms = (Data.d && Data.d.perms) || {};
    const dev = (Data.d && Data.d.device) || {};
    const list = [
      { kind: 'header', label: 'Theme' },
      { label: 'Theme', glyph: 'themes', kind: 'sub', value: () => Theme.t ? Theme.t.name : '', act: () => ThemesView.open(),
        desc: 'Wallpapers, colors, icons, sounds and music' },
      { label: 'Themed App Icons', glyph: 'apps', kind: 'toggle', get: () => s('themedIcons'), set: v => { set('themedIcons', v); App.reload(true); },
        desc: "Apps with a monochrome icon, and Crosswave's supported apps, get the theme's glass orbs" },
      { label: 'Stick Lights', glyph: 'stick', kind: 'choice', choices: [['theme', 'Theme Colors'], ['media', 'Match Media'], ['off', 'My Thor Colors']],
        get: () => s('stickLights'), set: v => { set('stickLights', v); }, disabled: !dev.joystickLights,
        desc: "Theme Colors lights the sticks in the theme's colors. Match Media follows what's playing." },
      { label: 'Background Music', glyph: 'music', kind: 'toggle', get: () => s('music'), set: v => set('music', v), desc: "The theme's music while the home is open" },
      { label: 'Music Volume', glyph: 'music', kind: 'choice', choices: pct, get: () => s('musicVol'), set: v => set('musicVol', v) },
      { label: 'Sound Effects', glyph: 'volume', kind: 'toggle', get: () => s('sounds'), set: v => { set('sounds', v); Sound.on = v; } },
      { label: 'Sound Volume', glyph: 'volume', kind: 'choice', choices: pct, get: () => s('soundVol'),
        set: v => { set('soundVol', v); Sound.userVol = v; Sound.setVol(Sound.themeVol * v); } },
      { kind: 'header', label: 'Home' },
      { label: 'Rows', glyph: 'apps', kind: 'sub', act: () => RowsView.open(), desc: 'Show, hide, rename and reorder rows, or add your own' },
      { label: 'Row Names', glyph: 'chat', kind: 'toggle', get: () => s('rowLabels'), set: v => { set('rowLabels', v); Home.build(); } },
      { label: 'Open With One Tap', glyph: 'apps', kind: 'toggle', get: () => s('oneTap'), set: v => set('oneTap', v),
        desc: 'Off: the first tap selects an icon (like the d-pad) and a second tap opens it' },
      { label: 'Badges on Icons', glyph: 'bell', kind: 'toggle', get: () => s('badges'), set: v => { set('badges', v); Home.build(); } },
      { label: 'Hidden Apps', glyph: 'power', kind: 'sub', value: () => String(Data.hidden.size), act: () => SettingsView.hidden() },
      { label: 'Reset Home Layout', glyph: 'power', act: async () => {
        if (await Dialog.ask('Reset the home layout?', 'Rows go back to Game, Apps, Network and Media with every app in its usual row.', [{ label: 'Reset', v: 1 }, { label: 'Cancel', v: null }])) {
          Layout.L = Layout.fresh();
          Layout.place();
          Layout.save();
          Home.build();
        }
      } },
      { kind: 'header', label: 'Screens' },
      { label: 'Screens', glyph: 'thor', kind: 'choice', choices: [['dual', 'Dual Screen'], ['single', 'Single Screen']], disabled: !dev.dualScreen,
        get: () => s('screenMode'), set: v => App.setMode(v),
        desc: 'Single Screen puts the details and the quick menu on the top screen and gives the bottom screen back to Android' },
      { label: 'Frame Rate', glyph: 'tv', kind: 'choice', choices: [['smooth60', '60 FPS'], ['battery60', '60 FPS · Battery Saver'], ['smooth30', '30 FPS'], ['battery30', '30 FPS · Battery Saver']],
        get: () => s('perfPreset'), set: v => { set('perfPreset', v); App.perf(); } },
      { label: 'Clock', glyph: 'clock', kind: 'choice', choices: [[false, '12-Hour'], [true, '24-Hour']], get: () => !!s('clock24'), set: v => { set('clock24', v); Clock.h24 = v; } },
      { kind: 'header', label: 'Notifications' },
      { label: 'Notification Access', glyph: 'bell', value: () => perms.listener ? 'On' : 'Off', act: () => Native.openSettings('notifications'),
        desc: 'Lets Crosswave show notifications, badges and what is playing' },
      { label: 'Pop-up Banners', glyph: 'bell', kind: 'toggle', get: () => s('banners'), set: v => set('banners', v), desc: 'New notifications slide in on the bottom screen' },
      { label: 'Social Apps', glyph: 'social', kind: 'sub', act: () => NotifView.open('social'), desc: 'Choose which social apps (X, YouTube, Discord…) can notify you' },
      { label: 'All Apps', glyph: 'apps', kind: 'sub', act: () => NotifView.open('all') },
      { kind: 'header', label: 'Games' },
      { label: 'Rescan Games', glyph: 'search', act: () => { Native.rescan(); Toast.show('Looking for games in ' + s('romRoot')); }, value: () => Fmt.plural(Object.keys(Data.games).length, 'game') },
      { label: 'Game Art Downloads', glyph: 'download', kind: 'toggle', get: () => s('downloadArt'), set: v => set('downloadArt', v) },
      { label: 'Game Descriptions Online', glyph: 'web', kind: 'toggle', get: () => s('onlineGameInfo'), set: v => set('onlineGameInfo', v),
        desc: 'Looks up descriptions on Wikipedia when Cocoon has none (only the title is sent)' },
      { label: 'Play Log', glyph: 'log', kind: 'sub', act: () => PlayLogView.open() },
      { label: 'Screenshots', glyph: 'shots', kind: 'sub', act: () => ShotsView.open() },
      { kind: 'header', label: 'System' },
      { label: 'Default Home', glyph: 'allapps', value: () => perms.home ? 'Crosswave' : 'Not set', act: () => Native.requestDefaultHome(),
        desc: 'Make Crosswave the home screen on both screens' },
      { label: 'Usage Access', glyph: 'log', value: () => perms.usage ? 'On' : 'Off', act: () => Native.openSettings('usage'), desc: 'For playtime and recently used apps' },
      { label: 'Modify System Settings', glyph: 'settings', value: () => perms.write ? 'On' : 'Off', act: () => Native.openSettings('write'), desc: 'For the brightness slider' },
      { label: 'All Files Access', glyph: 'files', value: () => perms.allFiles ? 'On' : 'Off', act: () => Native.openSettings('allfiles'),
        desc: "To read Cocoon's themes and your ROM folders" },
      { label: 'Shizuku', glyph: 'terminal', value: () => ({ granted: 'Allowed', running: 'Not allowed yet', stopped: 'Not running', missing: 'Not installed' })[perms.shizuku] || '',
        act: () => { Native.quick('shizuku', ''); Toast.show('Say yes in Shizuku so the quick menu can switch Wi-Fi and Bluetooth'); },
        desc: 'Lets the quick menu switch Wi-Fi and Bluetooth by itself' },
      { label: 'Android Settings', glyph: 'settings', act: () => Native.openSettings('android') },
    ];
    if (dev.thorSettings) list.push({ label: 'Thor Settings', glyph: 'thor', act: () => Native.openSettings('thor') });
    list.push({ kind: 'header', label: 'About' });
    list.push({ label: 'Crosswave', glyph: 'flame', value: () => dev.version || '', act: () => Native.openSettings('app') });
    return list;
  },
  open(focusLabel) {
    const m = new MenuView('Crosswave Settings', this.items(), { wide: true, glyph: 'settings', closeOnAct: false });
    if (focusLabel) {
      const i = m.items.findIndex(x => x.label === focusLabel);
      if (i >= 0) { m.i = i; m.render(); }
    }
    m.show();
    Sound.play('open');
    return m;
  },
  search(q) {
    return this.items().filter(x => x.kind !== 'header' && x.label.toLowerCase().includes(q)).map(x => ({
      id: 'set:' + x.label, type: 'setting', title: x.label, sub: 'Setting', icon: Theme.orb('glyph:' + (x.glyph || 'settings')), orb: true,
      run: () => SettingsView.open(x.label),
      vm: { type: 'vm', kind: 'menu', title: x.label, sub: x.desc || 'Crosswave Settings', heroOrb: Theme.orb('glyph:' + (x.glyph || 'settings'), 512), theme: Theme.stamp },
    }));
  },
  hidden() {
    const items = [...Data.hidden].map(p => Data.apps[p]).filter(Boolean).map(a => ({
      label: a.label, icon: `/img/app?pkg=${enc(a.pkg)}&cls=${enc(a.cls || '')}&v=${a.updated || 0}`, sub: 'Press A to show it again',
      act: () => Actions.hide(a.pkg, false) }));
    if (!items.length) items.push({ label: 'No hidden apps', kind: 'header' });
    new MenuView('Hidden Apps', items, { glyph: 'power' }).show();
  },
};

const ThemesView = {
  async open() {
    let list = [];
    try { list = await Api.get('/api/themes'); } catch (e) { Toast.show('Could not read the themes'); return; }
    const cur = Settings.get('theme');
    const items = list.map(t => ({ id: t.id, title: t.name, sub: (t.author ? t.author + ' · ' : '') + t.source, icon: t.previewType === 'video' ? null : t.preview,
      wide: true, theme: t, checked: t.id === cur }));
    const g = new GridView({ title: 'Themes', glyphKey: 'glyph:themes', items, cols: 4, tw: 380, th: 214, gapX: 46, gapY: 96, noun: 'theme', cls: 'themes',
      onOpen: it => ThemesView.apply(it.theme, g),
      vm: it => ({ type: 'vm', kind: 'theme', title: it.title, sub: it.sub, hero: it.theme.preview, heroType: it.theme.previewType,
        desc: it.theme.description, current: it.id === Settings.get('theme'), openLabel: 'Apply', theme: Theme.stamp }) });
    const at = items.findIndex(x => x.id === cur);
    if (at >= 0) g.i = at;
    g.show();
    g.paint(false);
    $$('.gt-tile', g.wrap).forEach((t, i) => { if (items[i].checked) t.classList.add('current'); });
  },
  async apply(t, g) {
    Sound.play('ok');
    await Settings.set({ theme: t.id });
    await App.reload(true);
    Toast.show(t.name + ' applied');
    if (g) $$('.gt-tile', g.wrap).forEach((e, i) => e.classList.toggle('current', g.items[i].id === t.id));
  },
};

const NotifView = {
  allowed(pkg) { const n = Settings.get('notifApps') || {}; return n[pkg] !== false; },
  allow(pkg, on) {
    const n = Object.assign({}, Settings.get('notifApps') || {});
    if (on) delete n[pkg]; else n[pkg] = false;
    Settings.set({ notifApps: n });
    App.notifs();
  },
  async open(mode) {
    let apps = [];
    try { apps = await Api.get('/api/notifapps'); } catch (_) {}
    if (mode === 'social') apps = apps.filter(a => a.social || /youtube|twitch|tiktok/i.test(a.pkg));
    apps.sort((a, b) => (b.social - a.social) || a.label.localeCompare(b.label));
    const perms = (Data.d && Data.d.perms) || {};
    const items = [];
    if (!perms.listener) items.push({ label: 'Turn On Notification Access', glyph: 'bell', sub: 'Needed to see other apps\u2019 notifications', act: () => Native.openSettings('notifications') });
    items.push({ label: 'Pop-up Banners', glyph: 'bell', kind: 'toggle', get: () => Settings.get('banners'), set: v => Settings.set({ banners: v }) });
    items.push({ label: 'Badges on Icons', glyph: 'bell', kind: 'toggle', get: () => Settings.get('badges'), set: v => { Settings.set({ badges: v }); Home.build(); } });
    items.push({ kind: 'header', label: mode === 'social' ? 'Allow notifications from' : 'Apps' });
    for (const a of apps) items.push({ label: a.label, icon: `/img/app?pkg=${enc(a.pkg)}&v=${a.updated || 0}`, kind: 'toggle',
      get: () => NotifView.allowed(a.pkg), set: v => NotifView.allow(a.pkg, v), sub: a.social ? 'Social' : '' });
    if (!apps.length) items.push({ kind: 'header', label: 'No apps have notified yet' });
    new MenuView(mode === 'social' ? 'Social Notifications' : 'App Notifications', items, { wide: true, glyph: 'bell', closeOnAct: false }).show();
    Sound.play('open');
  },
};

const RowsView = {
  open() {
    const build = () => Layout.L.rows.map(r => ({
      label: r.name, glyph: r.key.split(':')[1], kind: 'sub', value: () => (r.hidden ? 'Hidden · ' : '') + Fmt.plural(r.items.length, 'item'),
      act: () => RowsView.row(r, m) }))
      .concat([{ label: 'New Row', glyph: 'plus', act: () => Actions.newRow() }]);
    const m = new MenuView('Rows', build(), { wide: true, glyph: 'apps', closeOnAct: false });
    m.rebuild = () => { m.items = build(); m.render(); Home.build(); };
    m.show();
    Sound.play('open');
  },
  row(r, parent) {
    const items = [
      { label: 'Show Row', glyph: 'apps', kind: 'toggle', get: () => !r.hidden, set: v => { r.hidden = !v; Layout.save(); parent.rebuild(); } },
      { label: 'Add Apps…', glyph: 'plus', act: () => Actions.addApps(r) },
      { label: 'Rename', glyph: 'chat', act: async () => { const n = await Dialog.text('Rename row', r.name); if (n) { r.name = n; Layout.save(); parent.rebuild(); } } },
      { label: 'Move Up', glyph: 'quick', stay: true, act: () => { Actions.moveRow(r, -1); parent.rebuild(); } },
      { label: 'Move Down', glyph: 'quick', stay: true, act: () => { Actions.moveRow(r, 1); parent.rebuild(); } },
    ];
    if (!r.type) items.push({ label: 'Delete Row', glyph: 'power', act: () => { Layout.L.rows = Layout.L.rows.filter(x => x !== r); Layout.save(); parent.rebuild(); } });
    new MenuView(r.name, items, { glyph: r.key.split(':')[1], closeOnAct: false }).show();
  },
};

const PlayLogView = {
  async open() {
    let list = [];
    try { list = await Api.get('/api/playlog'); } catch (_) {}
    const top = list.length ? list[0].time || 1 : 1;
    const items = list.slice(0, 80).map((x, i) => {
      const a = x.pkg ? Data.apps[x.pkg] : null;
      const icon = x.pkg ? `/img/app?pkg=${enc(x.pkg)}&cls=${enc(x.cls || '')}&v=${x.updated || 0}` : Theme.orb('plat:' + x.platform, 128);
      return { label: `${i + 1}. ${a ? Data.label(a) : x.label}`, icon, value: () => Fmt.played(x.time) || '—',
        sub: [x.count ? Fmt.plural(x.count, 'launch', 'launches') : '', x.last ? 'last ' + Fmt.agoLong(x.last) : ''].filter(Boolean).join(' · '),
        bar: x.time / top, entry: x,
        act: () => Actions.open(x.pkg ? Items.get('app:' + x.pkg) : Items.get('game:' + x.game)) };
    });
    if (!items.length) items.push({ kind: 'header', label: 'Nothing played yet. Turn on Usage Access in Settings › System.' });
    const m = new MenuView('Play Log', items, { wide: true, glyph: 'log' });
    m.vm = () => {
      const it = m.items[m.i];
      if (!it || !it.entry) return { type: 'vm', kind: 'menu', title: 'Play Log', theme: Theme.stamp, heroOrb: Theme.orb('glyph:log', 512) };
      const x = it.entry;
      return { type: 'vm', kind: 'stats', title: it.label.replace(/^\d+\. /, ''), sub: 'Play Log', icon: it.icon, orb: !x.pkg, theme: Theme.stamp,
        stats: [['Played', Fmt.playedLong(x.time)], ['Launches', String(x.count || 0)], ['Last played', x.last ? Fmt.agoLong(x.last) : '—']] };
    };
    m.show();
    $$('.mi', m.list).forEach((r, i) => {
      const it = items[i];
      if (it && it.bar != null) r.appendChild(Object.assign(el('div', 'bar'), { style: `--w:${Math.max(2, it.bar * 100)}%` }));
    });
    Sound.play('open');
  },
};

const ShotsView = {
  async open() {
    let groups = [];
    try { groups = await Api.get('/api/shots'); } catch (_) {}
    const items = groups.map((g, i) => ({ id: 'grp' + i, title: g.app, sub: Fmt.plural(g.count, 'screenshot'), wide: true,
      icon: `/img/shot?id=${g.items[0].id}&s=480`, group: g }));
    const gv = new GridView({ title: 'Screenshots', glyphKey: 'glyph:shots', items, cols: 4, tw: 380, th: 214, gapX: 46, gapY: 96, noun: 'game',
      cls: 'themes', subs: true, empty: 'No screenshots yet. Take one with Power + Volume Down.',
      onOpen: it => ShotsView.group(it.group),
      vm: it => ({ type: 'vm', kind: 'theme', title: it.title, sub: it.sub, hero: `/img/shot?id=${it.group.items[0].id}&s=1280`, theme: Theme.stamp, openLabel: 'Open' }) });
    gv.show();
  },
  group(g) {
    const items = g.items.map(s => ({ id: 'shot' + s.id, title: new Date(s.time).toLocaleString(), wide: true, icon: `/img/shot?id=${s.id}&s=480`, shot: s }));
    const gv = new GridView({ title: g.app, glyphKey: 'glyph:shots', items, cols: 4, tw: 380, th: 214, gapX: 46, gapY: 96, noun: 'screenshot', cls: 'themes',
      onOpen: it => ShotsView.view(items, items.indexOf(it)),
      onOptions: it => new MenuView('Screenshot', [{ label: 'Open in Gallery', glyph: 'photos', act: () => Native.openShot(String(it.shot.id)) }]).show(),
      vm: it => ({ type: 'vm', kind: 'theme', title: g.app, sub: it.title, hero: `/img/shot?id=${it.shot.id}&s=1280`, theme: Theme.stamp, openLabel: 'View' }) });
    gv.show();
  },
  view(items, i) {
    const v = {
      el: el('div', 'ov viewer'), i,
      show() { this.img = el('img'); this.el.appendChild(this.img); this.cap = el('div', 'vcap'); this.el.appendChild(this.cap); this.paint(); },
      paint() {
        const it = items[this.i];
        this.img.src = `/img/shot?id=${it.shot.id}`;
        this.cap.textContent = `${it.title}  ·  ${this.i + 1} / ${items.length}`;
        App.changed();
      },
      key(k) {
        if (k === 'left' || k === 'right') { const j = clamp(this.i + (k === 'left' ? -1 : 1), 0, items.length - 1); if (j !== this.i) { this.i = j; Sound.play('move'); this.paint(); } }
        else if (k === 'back' || k === 'ok') { Sound.play('back'); UI.pop(this); }
        else if (k === 'options') Native.openShot(String(items[this.i].shot.id));
        return true;
      },
      vm() { const it = items[this.i]; return { type: 'vm', kind: 'theme', title: it.title, sub: 'Screenshot', hero: `/img/shot?id=${it.shot.id}&s=1280`, theme: Theme.stamp }; },
    };
    gesture(v.el, {
      end: (e, s) => { if (s.axis === 'x' && Math.abs(s.dx) > 60) v.key(s.dx < 0 ? 'right' : 'left'); },
      tap: () => v.key('back'),
    });
    UI.push(v);
    v.show();
  },
};
